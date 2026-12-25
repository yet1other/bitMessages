package com.yet1other.bit.messaging.file

import com.yet1other.bit.common.Log
import com.yet1other.bit.common.state.RandomBytes
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.database.FileOf
import com.yet1other.bit.database.file.FileChange
import com.yet1other.bit.database.file.FileDao
import com.yet1other.bit.database.file.FileEventSource
import com.yet1other.bit.database.file.FileRowState
import com.yet1other.bit.database.file.FileSays
import com.yet1other.bit.database.file.NewFile
import com.yet1other.bit.database.file.NewOffer
import com.yet1other.bit.database.file.PeerFileEvent
import com.yet1other.bit.database.file.PeerOffer
import com.yet1other.bit.database.file.StoredAt
import com.yet1other.bit.database.message.NewIncoming
import com.yet1other.bit.database.message.NewOutgoing
import com.yet1other.bit.domain.file.FileLimits
import com.yet1other.bit.domain.file.FileName
import com.yet1other.bit.domain.outbox.OutboxTimeLimit
import com.yet1other.bit.domain.outbox.SendAgainResult
import com.yet1other.bit.domain.outbox.canSendAgain
import com.yet1other.bit.media.file.FileStore
import com.yet1other.bit.media.file.StoredFile
import com.yet1other.bit.messaging.MessageId
import com.yet1other.bit.messaging.SendFileResult
import com.yet1other.bit.messaging.delivery.DeliveryEvent
import com.yet1other.bit.messaging.inner.InnerPayload
import com.yet1other.bit.transport.PeerId
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile
import kotlin.time.Instant

/**
 * Files of private chats (ADR-049 §3): who offered, asked for, stopped or finished one. The rows decide ([FileDao], one transaction with what it
 * queues); after that this class tells delivery and the [FileTransfer] what follows, always under [outboxLock], so they hear of the changes in the
 * order of the rows.
 */
internal class FileOffers(
    private val rows: FileDao,
    private val store: FileStore,
    /** Room on this phone for so many more bytes. */
    private val hasRoom: (Long) -> Boolean,
    private val wall: WallClock,
    private val random: RandomBytes,
    private val outboxLock: Mutex,
    /** Null before the runtime runs: then the start reads the Outbox. Asked for after each write. */
    private val toDelivery: suspend (List<DeliveryEvent>) -> Unit,
) : FileProgress {

    @Volatile
    private var transfer: FileTransfer = NothingMoves

    /** The runtime runs: what was on its way here goes on. A file of this phone does when its peer asks again, which it does on a new link. */
    suspend fun attach(transfer: FileTransfer) = outboxLock.withLock {
        this.transfer = transfer
        rows.onTheirWay().filter { it.sender != null }.forEach { move(it) }
    }

    /** The run is over: every file waits for the next [attach]. */
    suspend fun detach() = outboxLock.withLock { transfer = NothingMoves }

    /** Takes the file and offers it; the caller has checked the chat. [status]: of the message, asked under [outboxLock]. */
    suspend fun send(chatId: Long, peer: PeerId, path: String, name: String, caption: String, replyTo: MessageId?, status: () -> String): SendFileResult {
        val clean = FileName.clean(name) ?: return SendFileResult.Invalid
        val text = caption.trim()
        if (text.encodeToByteArray().size > FileLimits.MAX_CAPTION_BYTES) return SendFileResult.Invalid
        val kept = store.keep(path, FileLimits.MAX_BYTES) ?: return SendFileResult.Invalid
        val id = MessageId.of(random.next(MessageId.SIZE))
        val now = wall.nowEpochMs()
        val file = NewFile(
            random.next(MessageId.SIZE), clean, kept.file.size, kept.sha256, random.next(InnerPayload.FILE_KEY_SIZE), CHUNK_BYTES, version = now, expiresAtMs = now + PERIOD_MS,
        )
        // Not cancelled between the row and delivery: the preview closes with the send.
        withContext(NonCancellable) {
            outboxLock.withLock {
                try {
                    rows.offer(
                        NewOutgoing(id.toBytes(), chatId, peer.toBytes(), text, now, now + PERIOD_MS, status(), replyTo?.toBytes()),
                        file,
                        StoredAt(kept.file.name, kept.file.key),
                    ) { seq -> encodeOffer(id, seq, now, file, text, replyTo) }
                } catch (e: Exception) {
                    store.delete(listOf(kept.file.name))
                    throw e
                }
                toDelivery(listOf(DeliveryEvent.Enqueued(MessageId.of(file.event), peer)))
            }
        }
        return SendFileResult.Committed(id)
    }

    private fun encodeOffer(id: MessageId, seq: Long, sentAtMs: Long, file: NewFile, caption: String, replyTo: MessageId?) = InnerPayload.encode(
        InnerPayload.FileOffer(
            MessageId.of(file.event), id, seq, sentAtMs, file.name, file.size, file.sha256, file.fileKey, file.chunkSize, file.version, caption.ifEmpty { null }, replyTo,
        ),
    )

    /** An offer that still waits goes now, as it is; one that is over is made anew. Null when [id] is no own file. Under [outboxLock], which the caller holds: it asks the other kinds of message next. */
    suspend fun sendAgainLocked(chatId: Long, id: MessageId, status: (ByteArray) -> String): SendAgainResult? {
        val file = rows.file(id.toBytes())?.takeIf { it.sender == null && it.chat_id == chatId } ?: return null
        rows.waitingOffer(chatId, id.toBytes())?.let { return sendNow(it, file) }
        val now = wall.nowEpochMs()
        if (!canSendAgain(Instant.fromEpochMilliseconds(file.sent_at), Instant.fromEpochMilliseconds(now))) return SendAgainResult.TooOld
        val change = rows.offerAgain(chatId, id.toBytes(), status) { row ->
            // A new key: one belongs to one offer, so no chunk of the two is sealed with the same key and nonce.
            val offer = NewFile(
                random.next(MessageId.SIZE), row.name, row.size, row.sha256, random.next(InnerPayload.FILE_KEY_SIZE), CHUNK_BYTES, maxOf(now, row.offer + 1), now + PERIOD_MS,
            )
            NewOffer(offer, encodeOffer(id, row.sender_seq, row.sent_at, offer, row.body, row.reply_to?.let(MessageId::of)))
        } ?: return SendAgainResult.NotInOutbox
        follow(change)
        return sendNow(change.file.offer_event ?: return SendAgainResult.NotInOutbox, change.file)
    }

    private suspend fun sendNow(offer: ByteArray, file: FileOf): SendAgainResult {
        val peer = PeerId.of(file.peer_id ?: return SendAgainResult.NotInOutbox)
        toDelivery(listOf(DeliveryEvent.SendNow(listOf(MessageId.of(offer)), peer)))
        return SendAgainResult.Queued
    }

    suspend fun accept(chatId: Long, id: MessageId) = changing {
        val file = rows.file(id.toBytes()) ?: return@changing null
        val stored = store.reserve(file.size)
        rows.accept(chatId, id.toBytes(), StoredAt(stored.name, stored.key), room = hasRoom(file.size), events())
    }

    suspend fun cancel(chatId: Long, id: MessageId) = changing { rows.cancel(chatId, id.toBytes(), events()) }

    /** The path of a readable copy of a file that is whole; null for any other. */
    suspend fun openable(chatId: Long, id: MessageId): String? {
        val file = rows.file(id.toBytes())?.takeIf { it.chat_id == chatId && it.state == FileRowState.COMPLETE } ?: return null
        return store.copy(storedOf(file) ?: return null, file.name)
    }

    /** A peer's offer. True for a new message. */
    suspend fun offered(message: NewIncoming, offer: InnerPayload.FileOffer, sortKey: (Long?) -> Long): Boolean = outboxLock.withLock {
        val now = wall.nowEpochMs()
        // The 72 h start here: the clock of the sender may be wrong.
        val file = NewFile(offer.eventId.toBytes(), offer.name, offer.size, offer.sha256, offer.fileKey, offer.chunkSize, offer.version, now + PERIOD_MS)
        when (val result = rows.offered(message, file, events(now), sortKey)) {
            is PeerOffer.Inserted -> true
            is PeerOffer.Again -> false.also { follow(result.change) }
            PeerOffer.Known -> false
        }
    }

    /** What a peer says about a file; its ack is owed when this returns. False when it changed nothing. */
    suspend fun apply(from: PeerId, event: InnerPayload.FileEvent): Boolean = changing {
        val (says, nextChunk) = when (val action = event.action) {
            is InnerPayload.FileAction.Accept -> FileSays.ACCEPT to action.nextChunk
            InnerPayload.FileAction.Decline -> FileSays.DECLINE to 0L
            InnerPayload.FileAction.Complete -> FileSays.COMPLETE to 0L
            is InnerPayload.FileAction.Cancel -> (if (action.over) FileSays.OVER else FileSays.CANCEL) to 0L
        }
        val said = PeerFileEvent(event.eventId.toBytes(), event.messageId.toBytes(), from.toBytes(), event.offer, event.version, says, nextChunk)
        rows.apply(said, events())
    }

    override suspend fun arrived(job: FileJob, nextChunk: Long) = rows.arrived(job.id.toBytes(), job.offer, job.stored.name, nextChunk)

    override suspend fun allArrived(job: FileJob) {
        val file = rows.file(job.id.toBytes()) ?: return
        // Read from the disk, not hashed on the way: what counts is what was kept.
        val matches = store.sha256(job.stored)?.contentEquals(file.sha256) == true
        if (!matches) Log.w(TAG, "a file did not match its offer: dropped")
        changing { rows.came(job.id.toBytes(), job.offer, job.stored.name, matches, events()) }
    }

    override suspend fun askForTheRest(job: FileJob) {
        changing { rows.ask(job.id.toBytes(), events()) }
    }

    override suspend fun cannotRead(job: FileJob) {
        changing {
            // Of this very offer: the row may be gone, or say something else by now.
            val file = rows.file(job.id.toBytes())?.takeIf { it.offer == job.offer && it.state == FileRowState.WANTED } ?: return@changing null
            Log.w(TAG, "a file to send cannot be read: its offer ends")
            rows.cancel(file.chat_id, file.message_id, events())
        }
    }

    /** From time to time and at the start: the offers that are over, and the files that waited for room. */
    suspend fun check(nowMs: Long) = outboxLock.withLock {
        val over = rows.end(nowMs)
        if (over.isNotEmpty()) Log.i(TAG, "${over.size} offers of files are over")
        over.forEach { follow(it) }
        for (file in rows.onTheirWay()) {
            if (file.sender != null && file.event_id == null && hasRoom(file.size)) rows.ask(file.message_id, events())?.let { follow(it) }
        }
    }

    /** Their rows are gone. Under [outboxLock], which the caller holds. */
    fun deletedLocked(ids: List<MessageId>) = ids.forEach { transfer.stop(it) }

    /** The peer deleted them. */
    suspend fun deleted(ids: List<MessageId>) = outboxLock.withLock { deletedLocked(ids) }

    fun events(nowMs: Long = wall.nowEpochMs()) = FileEventSource(nowMs, nowMs + PERIOD_MS, { random.next(MessageId.SIZE) }) { event, file, version, says ->
        val action = when (says) {
            FileSays.ACCEPT -> InnerPayload.FileAction.Accept(file.next_chunk)
            FileSays.DECLINE -> InnerPayload.FileAction.Decline
            FileSays.COMPLETE -> InnerPayload.FileAction.Complete
            FileSays.CANCEL -> InnerPayload.FileAction.Cancel(over = false)
            FileSays.OVER -> InnerPayload.FileAction.Cancel(over = true)
        }
        InnerPayload.encode(InnerPayload.FileEvent(MessageId.of(event), MessageId.of(file.message_id), file.offer, version, action))
    }

    /** False when nothing changed. Not cancelled between the row and those who hear of it: the screen may close with the tap. */
    private suspend fun changing(change: suspend () -> FileChange?): Boolean = withContext(NonCancellable) {
        outboxLock.withLock { change()?.also { follow(it) } != null }
    }

    private suspend fun follow(change: FileChange) {
        val events = mutableListOf<DeliveryEvent>()
        if (change.closed.isNotEmpty()) events += DeliveryEvent.Cancelled(change.closed.map(MessageId::of))
        change.event?.let { events += DeliveryEvent.Enqueued(MessageId.of(it.event.eventId), PeerId.of(it.event.recipient)) }
        if (events.isNotEmpty()) toDelivery(events)
        move(change.file)
    }

    private fun move(file: FileOf) {
        val id = MessageId.of(file.message_id)
        // Without an event of its own the peer was not asked: there is no room.
        val asked = file.sender == null || file.event_id != null
        val job = if (file.state == FileRowState.WANTED && asked) jobOf(id, file) else null
        when {
            job == null -> transfer.stop(id)
            file.sender == null -> transfer.send(job)
            else -> transfer.receive(job)
        }
    }

    private fun jobOf(id: MessageId, file: FileOf): FileJob? = FileJob(
        id, PeerId.of(file.peer_id ?: return null), file.offer, file.file_key, file.chunk_size.toInt(), storedOf(file) ?: return null, file.next_chunk,
    )

    private fun storedOf(file: FileOf): StoredFile? = file.stored_name?.let { StoredFile(it, file.stored_key ?: return null, file.size) }

    internal companion object {
        /** Each phone counts them on its own clock. */
        val PERIOD_MS = OutboxTimeLimit.inWholeMilliseconds

        /** One frame on the link holds one. A power of two, so that a block of the store ends at a chunk. */
        const val CHUNK_BYTES = FileChunk.MAX_BYTES
        private const val TAG = "Files"
    }
}
