package com.yet1other.bit.messaging.delivery

import com.yet1other.bit.common.Log
import com.yet1other.bit.common.state.ActorStateOwner
import com.yet1other.bit.common.state.MonotonicClock
import com.yet1other.bit.common.state.StateOwner
import com.yet1other.bit.common.state.Timers
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.database.OutgoingForSend
import com.yet1other.bit.database.failure.UntilStored
import com.yet1other.bit.database.failure.databaseCall
import com.yet1other.bit.database.message.EventEntry
import com.yet1other.bit.database.message.KIND_PHOTO_PART
import com.yet1other.bit.database.message.MessageDao
import com.yet1other.bit.database.message.MessageStatus
import com.yet1other.bit.messaging.MessageId
import com.yet1other.bit.messaging.inner.InnerPayload
import com.yet1other.bit.protocol.PeerCapabilities
import com.yet1other.bit.protocol.SessionLayer
import com.yet1other.bit.protocol.SessionSendResult
import com.yet1other.bit.transport.PeerId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The single owner of delivery state (architecture §2.5): [DeliveryReducer] in an [ActorStateOwner].
 * Transmits run one at a time on a worker (load the row, encode, hand to the session layer); persists run
 * one at a time on another, so the status writes of one message keep their order (Sent before Delivered).
 */
class DeliveryEngine(
    private val scope: CoroutineScope,
    private val session: SessionLayer,
    private val messages: MessageDao,
    private val clock: MonotonicClock,
    private val wall: WallClock,
    /**
     * The runtime's lock around a write that closes or opens Outbox entries and its event to delivery, so delivery hears of an entry in
     * the order of the writes: an edit opened here ([persist], [peerRead]) can be closed by a newer one at once.
     */
    private val outboxLock: Mutex = Mutex(),
    /** A message that was written before is transmitted again (the recovery timeline). */
    private val onResend: () -> Unit = {},
) : StateOwner<DeliveryState, DeliveryEvent> {

    private val transmits = Channel<DeliveryEffect.Transmit>(Channel.UNLIMITED)

    /** With the time of the event: a state can be written much later. */
    private class Persist(val effect: DeliveryEffect.Persist, val atMs: Long)

    private val persists = Channel<Persist>(Channel.UNLIMITED)

    /**
     * One the database failed is written later: nothing brings an ack a second time, and an entry acked has left the state. A
     * Delivered that waits is not replaced: its row still looks open, so Send again can put the message into the state once more.
     */
    private val statuses = UntilStored<MessageId, Persist>(
        scope,
        "store a delivery state",
        newer = { kept, next -> if (kept.effect.status == DeliveryStatus.Delivered) kept else next },
    ) { _, state -> persist(state.effect, state.atMs) }
    private val timers = Timers<DeliveryTimer>(scope, clock) { offer(DeliveryEvent.Timer(it)) }

    private val owner = ActorStateOwner(
        scope = scope,
        initial = DeliveryState(),
        reducer = DeliveryReducer(),
        onDrop = { Log.w(TAG, "inbox full, dropped ${it::class.simpleName}") },
        interpret = ::interpret,
    )

    override val state: StateFlow<DeliveryState> = owner.state

    override fun offer(event: DeliveryEvent): Boolean = owner.offer(event)

    init {
        scope.launch { for (t in transmits) transmit(t) }
    }

    private val persisting = scope.launch { for (p in persists) statuses.put(p.effect.id, p) }

    /**
     * Ends the run: returns when the Outbox holds the last state ([DeliveryEvent.Stopped]), also what the database refused before.
     * What it refuses now too is lost: a Delivered then shows as Queued, goes again, and the peer drops the copy. Cancel the scope after it.
     */
    suspend fun finish() {
        offerUntilTaken(DeliveryEvent.Stopped)
        persisting.join()
        statuses.writeKept()
    }

    /**
     * For an event with no second chance, such as the open entries of the Outbox read from the database: a full mailbox is asked
     * again until it takes it, or the engine ends.
     */
    suspend fun offerUntilTaken(event: DeliveryEvent) {
        while (!offer(event) && scope.isActive) delay(FULL_PAUSE_MS)
    }

    /** Writes the states that wait for the database, so that a rule about undelivered messages sees them. */
    suspend fun writeKept() = statuses.writeKept()

    private fun interpret(effect: DeliveryEffect) {
        when (effect) {
            is DeliveryEffect.Transmit -> transmits.trySend(effect)
            is DeliveryEffect.Persist -> persists.trySend(Persist(effect, effect.atMs ?: wall.nowEpochMs()))
            is DeliveryEffect.StartTimer -> timers.start(effect.timer, clock.nowMs() + effect.delayMs)
            is DeliveryEffect.CancelTimer -> timers.cancel(effect.timer)
            is DeliveryEffect.Doubt -> session.doubt(effect.to)
            DeliveryEffect.Finish -> persists.close()
        }
    }

    private suspend fun transmit(effect: DeliveryEffect.Transmit) {
        val resend = (state.value.entries[effect.id]?.attempts ?: 0) > 0
        val id = effect.id.toBytes()
        // Asked once: the row is noted as tried only when it goes.
        var takesMessage = true
        // An event first: a voice note is a message row too, but goes as its stored payload.
        val (event, message) = databaseCall("read a message to send") {
            val event = messages.eventToSend(id)
            event to if (event == null) {
                messages.outgoingForSend(id) { photo -> (!photo || peerHas(effect.to, PeerCapabilities.PHOTO)).also { takesMessage = it } }
            } else {
                null
            }
        }.getOrElse {
            // Not a missing message: the same short wait as for a full queue, then it is read again.
            offer(DeliveryEvent.Transmitted(effect.id, SessionSendResult.Backpressure))
            return
        }
        val payload = event?.payload
        val inner = when {
            payload != null -> encodeEvent(effect, payload, photo = event.kind == KIND_PHOTO_PART)
            message != null -> if (takesMessage) encodeMessage(effect.id, message) else park(effect)
            else -> null
        }
        if (inner === NOT_NOW) return
        if (inner == null) {
            offer(DeliveryEvent.Transmitted(effect.id, SessionSendResult.NoRoute))
            return
        }
        val result = session.send(effect.to, inner)
        if (resend && result is SessionSendResult.Sent) onResend()
        offer(DeliveryEvent.Transmitted(effect.id, result))
    }

    /** Null: a photo's message without its photo. It is never sent as a text. */
    private fun encodeMessage(id: MessageId, row: OutgoingForSend): ByteArray? {
        val message = if (row.mime != null) photoMessage(id, row) else InnerPayload.PrivateMessage(
            messageId = id,
            senderSeq = row.sender_seq,
            sentAtMs = row.sent_at,
            text = row.body,
            replyTo = row.reply_to?.let(MessageId::of),
        )
        return message?.let(InnerPayload::encode)
    }

    private fun photoMessage(id: MessageId, row: OutgoingForSend): InnerPayload? {
        val photo = InnerPayload.Photo(
            width = row.width?.toInt() ?: return null,
            height = row.height?.toInt() ?: return null,
            blurhash = row.blurhash ?: return null,
            caption = row.body.ifEmpty { null },
            album = row.album_id?.let { InnerPayload.Album(it, row.album_index?.toInt() ?: 0, row.album_count?.toInt() ?: 1) },
        )
        return InnerPayload.MediaMessage(
            messageId = id,
            senderSeq = row.sender_seq,
            sentAtMs = row.sent_at,
            mime = row.mime ?: return null,
            size = row.size?.toInt() ?: return null,
            parts = row.parts?.toInt() ?: return null,
            sha256 = row.sha256 ?: return null,
            replyTo = row.reply_to?.let(MessageId::of),
            photo = photo,
        )
    }

    private fun peerHas(peer: PeerId, feature: Int): Boolean = session.capabilities.value[peer]?.has(feature) == true

    private fun park(effect: DeliveryEffect.Transmit): ByteArray {
        offer(DeliveryEvent.Parked(effect.id))
        return NOT_NOW
    }

    /**
     * An event entry (a reaction set, a delete, an edit, a read mark, a voice note and its parts, the parts of a photo): its stored payload, sent only to a peer that announced
     * the feature in its handshake. For any other peer it is parked until the peer's next session.
     */
    private fun encodeEvent(effect: DeliveryEffect.Transmit, payload: ByteArray, photo: Boolean): ByteArray? {
        val feature = InnerPayload.featureOf(payload, photo) ?: return null
        return if (peerHas(effect.to, feature)) payload else park(effect)
    }

    private suspend fun persist(effect: DeliveryEffect.Persist, atMs: Long) {
        val id = effect.id.toBytes()
        when (effect.status) {
            DeliveryStatus.Queued -> messages.markPending(id, MessageStatus.QUEUED)
            DeliveryStatus.Sending -> effect.packetId?.let { messages.markInFlight(id, it) }
                ?: messages.markPending(id, MessageStatus.SENDING)
            DeliveryStatus.Sent -> messages.markSent(id)
            DeliveryStatus.Delivered -> outboxLock.withLock {
                messages.markDelivered(id, atMs)?.let { released(it) }
            }
        }
    }

    /**
     * [peer] read up to [mark]. Here for the edit that waited for the marked message: the mark says that the peer has it, also when its own
     * ack is never stored.
     */
    suspend fun peerRead(peer: PeerId, mark: MessageId, atMs: Long) = outboxLock.withLock {
        messages.applyPeerRead(peer.toBytes(), mark.toBytes(), atMs).edit?.let { released(it) }
        Unit
    }

    private suspend fun released(edit: EventEntry) = offerUntilTaken(DeliveryEvent.Enqueued(MessageId.of(edit.eventId), PeerId.of(edit.recipient)))

    private companion object {
        const val TAG = "Delivery"
        const val FULL_PAUSE_MS = 50L

        /** [encodeEvent] already answered the transmit (the peer lacks the feature). */
        val NOT_NOW = ByteArray(0)
    }
}
