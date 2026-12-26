package com.yet1other.bit.data.live

import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.common.bytes.hexToBytes
import com.yet1other.bit.common.bytes.toHex
import com.yet1other.bit.common.state.RandomBytes
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.data.peer.PeerRetention
import com.yet1other.bit.data.storage.stored
import com.yet1other.bit.data.text.DisplayText
import com.yet1other.bit.domain.identity.Nickname
import com.yet1other.bit.database.failure.UntilStored
import com.yet1other.bit.database.failure.databaseCall
import com.yet1other.bit.database.live.LiveDao
import com.yet1other.bit.database.live.LiveKind
import com.yet1other.bit.database.live.NewLiveEntry
import com.yet1other.bit.domain.chat.ChatEntry
import com.yet1other.bit.domain.chat.ChatHeader
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.ChatKind
import com.yet1other.bit.domain.chat.MessageDetails
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.domain.chat.SendResult
import com.yet1other.bit.domain.live.LiveArea
import com.yet1other.bit.domain.live.LiveAreaRepository
import com.yet1other.bit.domain.live.LiveText
import com.yet1other.bit.transport.PeerId
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The Live area (C5, ADR-011) over the `live_message` rows and a [LiveSource]. Once [start]ed (with the
 * mesh runtime) it records what the source receives, adds "You left the area" when the in-area count falls to 0,
 * and applies [LiveRetention]. It records from the source's one ordered event stream, one event at a time, so a clear on
 * entering an area never removes a message of the new area.
 *
 * Read and written as a chat through [LiveChat] (ADR-044 §8).
 */
@SingleIn(AppScope::class)
@Inject
internal class DefaultLiveAreaRepository(
    private val live: LiveDao,
    private val source: LiveSource,
    private val retention: LiveRetention,
    private val strangers: PeerRetention,
    private val wall: WallClock,
    private val random: RandomBytes,
    private val dispatchers: AppDispatchers,
) : LiveAreaRepository, LiveChat, LiveRecording {

    private val scope = CoroutineScope(SupervisorJob() + dispatchers.default)
    private val started = MutableStateFlow(false)

    /** The in-area count from the last [LiveEvent.AreaChanged] recorded: what Send and the screen go by. */
    private val inAreaNow = MutableStateFlow(0)

    override val area: Flow<LiveArea> = inAreaNow.map(::LiveArea)

    override suspend fun chat(): ChatId = stored { ChatId(live.ensureChat(wall.nowEpochMs())) }

    override suspend fun isLive(chat: ChatId): Boolean = live.isLiveChat(chat.value)

    override fun header(chat: ChatId): Flow<ChatHeader> =
        inAreaNow.map { ChatHeader(chat, ChatKind.Live, nearby = it > 0, inArea = it) }

    /** Recording state, touched under [lock] by the event collector and the once-a-minute mark. */
    private val lock = Mutex()
    private var inArea = 0
    private var markedAt = Long.MIN_VALUE

    /** The entry into the area whose [LiveRetention.onAreaEntered] is not done; no mark is written before it is. */
    private var enteredAt: Long? = null

    /** Who was in the area when this phone's own mesh stopped, and when that was. Under [lock]. In memory only: a new process shows them as joined. */
    private val hereAtStop = HashMap<PeerId, Long>()

    /** One [sendAgain] at a time. */
    private val again = Mutex()

    /**
     * Your texts of this run that go out now or went out: they never show as not sent, also while [marks] waits. Kept to the end
     * of the process, a few bytes for each text you typed: the list may still show rows from before the mark was stored.
     */
    private val out = MutableStateFlow(emptySet<MessageKey>())

    /**
     * Others have the text, so a refused write of that is no failure of the send. A process that ends first leaves it not sent
     * here; Send again then takes the same id, and those who have it drop the copy.
     */
    private val marks = UntilStored<MessageKey, NewLiveEntry>(scope, "mark a Live message as sent") { _, sent -> live.markSent(sent) }

    override fun start() {
        if (!started.compareAndSet(expect = false, update = true)) return
        // Undispatched: the collector is subscribed to the source's events before start() returns.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            source.events.collect { event -> lock.withLock { record(event) } }
        }
        scope.launch {
            while (true) {
                // The one sweep job of the app (§6.4).
                databaseCall("sweep the Live area") { retention.sweep(wall.nowEpochMs()) }
                databaseCall("sweep the strangers") { strangers.sweep(wall.nowEpochMs()) }
                delay(LiveRetention.SWEEP_EVERY_MS)
            }
        }
        // The "still in the area" mark: its own loop, so it never reorders the source's events.
        scope.launch {
            while (true) {
                delay(LiveRetention.IN_AREA_MARK_EVERY_MS)
                lock.withLock { if (inArea > 0) stayInArea(wall.nowEpochMs()) }
            }
        }
    }

    /**
     * The history without rows older than [LiveRetention.KEEP_MS]: the sweep deletes them only every few hours, so
     * "1 day" is exact here. While collected, the list is emitted again when its oldest row reaches the limit.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun lines(): Flow<List<ChatEntry>> = combine(live.entries(), out, ::Pair).transformLatest { (rows, out) ->
        while (true) {
            val cut = wall.nowEpochMs() - LiveRetention.KEEP_MS
            val kept = rows.filter { it.sort_key >= cut }
            emit(kept.toChatEntries(out))
            val oldest = kept.minOfOrNull { it.sort_key } ?: break
            delay(oldest - cut + 1)
        }
        // The rows come again after every write to a peer or a chat, and a store collects on the main thread.
    }.distinctUntilChanged().flowOn(dispatchers.default)

    override suspend fun messageDetails(key: MessageKey): MessageDetails? = idOf(key.value)?.let { live.details(it) }?.toDomain()

    override suspend fun sendText(text: String, replyTo: MessageKey?): SendResult {
        val body = LiveText.normalize(text) ?: return SendResult.Invalid
        val id = random.next(MESSAGE_ID_SIZE)
        val reply = replyTo?.let { idOf(it.value) }?.takeIf { live.details(it) != null }
        val now = wall.nowEpochMs()
        val key = MessageKey(id.toHex())
        // Stored first (ADR-009): what others may have is in the history. Not cancelled in between, the screen may close.
        return withContext(NonCancellable) {
            var sent = false
            out.update { it + key } // before the row, so that it never flashes as not sent
            try {
                live.insert(own(id, body, reply, now, sent = false), seenAtMs = now)
                sent = broadcast(LiveOutgoing(id, body, reply))
            } finally {
                if (!sent) out.update { it - key }
            }
            if (!sent) return@withContext SendResult.OutOfArea
            marks.put(key, own(id, body, reply, now, sent = true))
            SendResult.Committed
        }
    }

    /** Under [again] from the check to the write: a second tap finds the message sent, also one whose mark still waits. */
    override suspend fun sendAgain(key: MessageKey): SendResult = again.withLock {
        val id = idOf(key.value) ?: return SendResult.NotAllowed
        if (key in out.value) return SendResult.NotAllowed
        val row = live.notSent(id) ?: return SendResult.NotAllowed
        withContext(NonCancellable) {
            if (!broadcast(LiveOutgoing(id, row.body, row.reply_to))) return@withContext SendResult.OutOfArea
            out.update { it + key }
            marks.put(key, own(id, row.body, row.reply_to, wall.nowEpochMs(), sent = true))
            SendResult.Committed
        }
    }

    /** False when nobody is near, also while the area still counts a peer whose link was just lost. */
    private suspend fun broadcast(message: LiveOutgoing): Boolean = inAreaNow.value > 0 && source.broadcast(message)

    private fun own(id: ByteArray, body: String, replyTo: ByteArray?, now: Long, sent: Boolean) =
        NewLiveEntry(id, null, null, LiveKind.TEXT, body, replyTo, atMs = now, receivedAtMs = null, sent = sent)

    /** For tests: stops recording. The app keeps the repository for its whole life. */
    fun close() = scope.cancel()

    private suspend fun record(event: LiveEvent) {
        when (event) {
            is LiveEvent.AreaChanged -> {
                val before = inArea
                inArea = event.inArea
                inAreaNow.value = inArea
                val now = wall.nowEpochMs()
                event.stopped?.let { peer ->
                    hereAtStop.values.removeAll { now - it > LiveRetention.CLEAR_AFTER_OUT_MS }
                    hereAtStop[peer] = now
                }
                if (before == 0 && inArea > 0) {
                    enteredAt = now
                    markedAt = Long.MIN_VALUE
                    stayInArea(now)
                }
                if (before > 0 && inArea == 0) {
                    // Left before the entry was done: the marks still say when this phone was last out, for the next entry.
                    if (enteredAt == null) databaseCall("mark the Live area as left") { retention.markLeft(now) }
                    // Our own stop is no leaving (ADR-054): it writes no line, but the time out of the area counts from here.
                    if (event.stopped == null) databaseCall("store a Live line") { insertSystem(LiveKind.LEFT, sender = null) }
                }
            }
            // Nobody sends it again: one that is not stored is not shown.
            is LiveEvent.Received -> databaseCall("store a Live message") { receive(event) }
        }
    }

    /**
     * In the area at [now]. The entry first: Clear on leave compares it with the marks, so one the database refused is done
     * again before a new mark hides how long this phone was out (its clear then takes the lines of this minute along).
     */
    private suspend fun stayInArea(now: Long) {
        databaseCall("enter the Live area") {
            enteredAt?.let { retention.onAreaEntered(it) }
            enteredAt = null
            if (markedAt == Long.MIN_VALUE || now - markedAt >= LiveRetention.IN_AREA_MARK_EVERY_MS) {
                retention.markInArea(now)
                markedAt = now
            }
        }
    }

    private suspend fun receive(packet: LiveEvent.Received) {
        if (packet.sender.fingerprint.size != FINGERPRINT_SIZE) return
        when (packet) {
            is LiveEvent.Message -> {
                if (packet.messageId.size != MESSAGE_ID_SIZE || LiveText.normalize(packet.text) == null) return
                val text = DisplayText.message(packet.text) ?: return
                val now = wall.nowEpochMs()
                live.insert(
                    NewLiveEntry(
                        messageId = packet.messageId,
                        sender = packet.sender.fingerprint,
                        senderName = Nickname.shown(packet.sender.nickname),
                        kind = LiveKind.TEXT,
                        body = text,
                        replyTo = packet.replyTo?.takeIf { it.size == MESSAGE_ID_SIZE },
                        // §6.3: min(sent_at, received_at); a clock ahead of ours does not push it to the bottom.
                        atMs = minOf(packet.sentAtMs, now),
                        receivedAtMs = now,
                        avatarSeed = packet.sender.avatarSeed,
                        sentAtMs = packet.sentAtMs,
                    ),
                    seenAtMs = now,
                )
            }
            is LiveEvent.Joined -> {
                // Still here after a short stop of our own: nobody joined. Later it is a new visit, as for the history.
                val stoppedAt = hereAtStop.remove(PeerId.of(packet.sender.fingerprint.copyOf(PeerId.SIZE)))
                if (stoppedAt != null && wall.nowEpochMs() - stoppedAt <= LiveRetention.CLEAR_AFTER_OUT_MS) return
                insertSystem(LiveKind.JOINED, packet.sender)
            }
        }
    }

    private suspend fun insertSystem(body: String, sender: LiveSender?) {
        val now = wall.nowEpochMs()
        live.insert(
            NewLiveEntry(
                messageId = random.next(MESSAGE_ID_SIZE),
                sender = sender?.fingerprint,
                senderName = sender?.nickname?.let(Nickname::shown),
                kind = LiveKind.SYSTEM,
                body = body,
                replyTo = null,
                atMs = now,
                receivedAtMs = now,
                avatarSeed = sender?.avatarSeed,
            ),
            seenAtMs = now,
        )
    }

    private companion object {
        const val MESSAGE_ID_SIZE = 16
        const val FINGERPRINT_SIZE = 16

        /** A [MessageKey] of a Live row back to its 16-byte id; null for anything else. */
        fun idOf(key: String): ByteArray? =
            runCatching { key.hexToBytes() }.getOrNull()?.takeIf { it.size == MESSAGE_ID_SIZE }
    }
}
