package com.yet1other.bit.transport.link

import com.yet1other.bit.common.Log
import com.yet1other.bit.common.bytes.Decoded
import com.yet1other.bit.common.state.ActorStateOwner
import com.yet1other.bit.common.state.MonotonicClock
import com.yet1other.bit.common.state.Next
import com.yet1other.bit.common.state.RandomBytes
import com.yet1other.bit.common.state.Reducer
import com.yet1other.bit.common.state.Timers
import com.yet1other.bit.transport.Channel
import com.yet1other.bit.transport.AnnounceRequest
import com.yet1other.bit.transport.BulkSendResult
import com.yet1other.bit.transport.HopAck
import com.yet1other.bit.transport.InboundFrame
import com.yet1other.bit.transport.LinkId
import com.yet1other.bit.transport.LinkInfo
import com.yet1other.bit.transport.LinkManager
import com.yet1other.bit.transport.LinkUpEvent
import com.yet1other.bit.transport.PeerId
import com.yet1other.bit.transport.SendResult
import com.yet1other.bit.transport.TrafficClass
import com.yet1other.bit.transport.frame.CloseReason
import com.yet1other.bit.transport.frame.ControlFrame
import com.yet1other.bit.transport.frame.SegmentReassembler
import com.yet1other.bit.transport.frame.Segments
import com.yet1other.bit.transport.radio.BleRadio
import com.yet1other.bit.transport.radio.RadioDeviceRef
import com.yet1other.bit.transport.radio.RadioEvent
import com.yet1other.bit.transport.radio.WriteResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel as KChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile

/** Queue bounds and liveness windows (architecture §8.1, §8.5). */
data class LinkLimits(
    val controlQueue: Int = 16,
    val meshQueue: Int = 64,
    /** Mesh frames of other phones that we relay ([TrafficClass.Relay]); at most 64 KiB, since a packet is at most 1 KiB. */
    val relayQueue: Int = 64,
    /** Our own packets for peers that are not the neighbor ([TrafficClass.Flooded]). */
    val floodedQueue: Int = 64,
    /**
     * Our large packets ([LinkManager.sendWhole]), whole. Five parts of a voice note are 40 kB: more than a GATT link writes in
     * the second after which a refused one is tried again, and few enough to leave texts room in the delivery window (16).
     */
    val largeQueue: Int = 5,
    /** Other phones' fragments of large packets ([TrafficClass.RelayedParts]). */
    val relayedPartsQueue: Int = 128,
    /** Bulk frames that wait for credit or for the air ([LinkManager.sendBulk]). */
    val bulkQueue: Int = 4,
    val keepAliveAfterMs: Long = 20_000,
    /** A frame from the neighbor after this much real time without a write of ours gets a LINK_KEEPALIVE back. */
    val answerAfterMs: Long = 10_000,
    val silentAfterMs: Long = 45_000,
    /** The silence window while a written frame waits for its hop ack, from the end of that write (§8.1). */
    val ackSilentAfterMs: Long = 10_000,
    /** A closing link hangs up at the latest this long after the close was asked for, whatever is still queued or being written. */
    val drainMs: Long = 2_000,
    /** The end of [drainMs] that is kept for the LINK_CLOSE. */
    val goodbyeMs: Long = 500,
)

/**
 * The [LinkManager]: [LinkReducer] state in one [ActorStateOwner], effects interpreted here. Per link, one
 * writer coroutine (Control before Mesh before Bulk, keepalive when idle) and, per radio ref, one reader that puts
 * segments back into frames. Control frames go to the reducer; Mesh frames go to [inbound] and Bulk frames to [bulk]
 * once the link is Ready. [scope] must be single-threaded: the owner, its timers and its writer map share it.
 */
class DefaultLinkManager(
    self: PeerId,
    private val radio: BleRadio,
    private val scope: CoroutineScope,
    private val clock: MonotonicClock,
    private val random: RandomBytes,
    private val limits: LinkLimits = LinkLimits(),
    /**
     * How many links we open as central. The app keeps the default, one, until the duplicate-close fix and its phone
     * test (m3-phase3-plan, decision 2). `peripheral` is not enforced: after a lost hang-up the radio may still count
     * a dead session (iOS tells a peripheral nothing), so refusing at the limit would lock the neighbor out for 45 s.
     */
    budget: LinkBudget = LinkBudget(),
    /** Runs on while the phone sleeps: when to answer the neighbor (ADR draft, keepalive answer). */
    private val bootClock: MonotonicClock = bootClock(),
) : LinkManager {

    private val timers = Timers<LinkTimer>(scope, clock) { offer(LinkEvent.Timer(it, clock.nowMs())) }
    private val writers = MutableStateFlow<Map<LinkId, LinkWriter>>(emptyMap())
    private val readers = HashMap<RadioDeviceRef, LinkReader>() // used only on the serial [scope]
    private val inboundFlow = MutableSharedFlow<InboundFrame>(extraBufferCapacity = 256)

    /** No bound of its own: only frames within the credit get here ([BulkCredit.accept]). */
    private val bulkFrames = KChannel<InboundFrame>(KChannel.UNLIMITED)
    private val hopAckFlow = MutableSharedFlow<HopAck>(extraBufferCapacity = 256)
    private val announceRequestFlow = MutableSharedFlow<AnnounceRequest>(extraBufferCapacity = 64)
    private val linkUpRecorder = LinkUpRecorder(clock)
    private var radioJob: Job? = null

    /** Debug only, off unless a debug tool sets it: see [debugForceStuckReopen]. */
    @Volatile
    private var forceStuckReopen = false

    /**
     * Debug only, for the log: HELLOs the toggle lost since it was armed, and whether a HELLO passed it with no mesh
     * frame first. Read and written by the readers; reset when the toggle is set (a benign race on a debug log).
     */
    private var stuckReopenDrops = 0
    private var stuckReopenIdleLogged = false

    /**
     * Start, Stop and Drained, in order: nothing repeats one that was lost. In the owner's inbox they are only the sign
     * to look here. An inbox that refuses the sign is full, so the owner looks here before the next event it takes.
     * They may pass events that already waited. No bound: a caller's start or stop, and one Drained per link.
     */
    private val certain = KChannel<LinkEvent>(KChannel.UNLIMITED)

    private val owner = ActorStateOwner(
        scope = scope,
        initial = LinkManagerState(self = self, budget = budget),
        reducer = certainFirst(linkUpRecorder.recording(LinkReducer())),
        onDrop = { if (!it.isCertain()) Log.w(TAG, "inbox full, dropped ${it::class.simpleName}") },
        interpret = ::interpret,
    )

    override val state: StateFlow<LinkManagerState> = owner.state
    override val links: StateFlow<Map<LinkId, LinkInfo>> =
        owner.state.map { it.readyLinks }.stateIn(scope, SharingStarted.Eagerly, emptyMap())
    override val inbound: Flow<InboundFrame> = inboundFlow.asSharedFlow()
    override val bulk: Flow<InboundFrame> = bulkFrames.receiveAsFlow()

    @Volatile
    override var bulkFramesOverCredit: Long = 0
        private set
    override val hopAcks: Flow<HopAck> = hopAckFlow.asSharedFlow()
    override val announceRequests: Flow<AnnounceRequest> = announceRequestFlow.asSharedFlow()
    override val linkUps: Flow<LinkUpEvent> = linkUpRecorder.events

    /** False: the inbox is full and [event] is lost. Never for Start, Stop and Drained. */
    override fun offer(event: LinkEvent): Boolean {
        if (!event.isCertain()) return owner.offer(event)
        certain.trySend(event)
        owner.offer(event)
        return true
    }

    private fun LinkEvent.isCertain() = this is LinkEvent.Start || this is LinkEvent.Stop || this is LinkEvent.Drained

    private fun certainFirst(reducer: Reducer<LinkManagerState, LinkEvent, LinkEffect>) =
        Reducer<LinkManagerState, LinkEvent, LinkEffect> { state, event ->
            var now = state
            val effects = ArrayList<LinkEffect>()
            fun take(next: Next<LinkManagerState, LinkEffect>) {
                now = next.state
                effects += next.effects
            }
            while (true) take(reducer.reduce(now, certain.tryReceive().getOrNull() ?: break))
            if (!event.isCertain()) take(reducer.reduce(now, event))
            Next(now, effects)
        }

    override fun start() {
        if (radioJob == null) radioJob = scope.launch { radio.events.collect(::onRadio) }
        offer(LinkEvent.Start)
    }

    override fun stop() {
        offer(LinkEvent.Stop)
    }

    override fun disconnectAll() {
        for (link in state.value.readyLinks.values) {
            val ref = state.value.links[link.id]?.ref ?: continue
            radio.disconnect(ref)
        }
    }

    override fun debugForceStuckReopen(enabled: Boolean) {
        Log.w(TAG, "debug: stuck reopen ${if (enabled) "on" else "off"}")
        stuckReopenDrops = 0
        stuckReopenIdleLogged = false
        forceStuckReopen = enabled
    }

    override fun send(link: LinkId, channel: Channel, frame: ByteArray, cls: TrafficClass, onWritten: (() -> Unit)?): SendResult {
        require(channel != Channel.Bulk) { "Bulk frames need credit: sendBulk" }
        return enqueue(link, channel, Outgoing(frame, onWritten), cls = cls)
    }

    override fun sendAwaitingHopAck(link: LinkId, frame: ByteArray, packetId: Long, onWritten: (() -> Unit)?): SendResult =
        enqueue(link, Channel.Mesh, Outgoing(frame, onWritten, packetId))

    private fun enqueue(link: LinkId, channel: Channel, frame: Outgoing, cls: TrafficClass = TrafficClass.Directed): SendResult =
        readyWriter(link)?.enqueue(channel, frame, cls) ?: SendResult.LinkGone

    private fun readyWriter(link: LinkId): LinkWriter? =
        writers.value[link]?.takeIf { state.value.links[link]?.phase == LinkPhase.Ready }

    override fun sendWhole(link: LinkId, frames: List<ByteArray>, awaitedPacketId: Long?, onWritten: (Int) -> Unit): SendResult {
        val writer = readyWriter(link) ?: return SendResult.LinkGone
        return writer.enqueueWhole(
            frames.mapIndexed { i, frame -> Outgoing(frame, { onWritten(i) }, awaitedPacketId.takeIf { i == frames.lastIndex }) },
        )
    }

    override fun sendBulk(link: LinkId, frame: ByteArray, onWritten: (() -> Unit)?): BulkSendResult {
        require(frame.isNotEmpty()) { "an empty Bulk frame" }
        if (frame.size > Segments.MAX_FRAME) return BulkSendResult.TooLarge
        return readyWriter(link)?.enqueueBulk(Outgoing(frame, onWritten)) ?: BulkSendResult.LinkGone
    }

    override fun grantBulk(link: LinkId, bytes: Int): Boolean {
        require(bytes >= 0) { "a grant is never taken back" }
        return readyWriter(link)?.grantBulk(bytes) ?: false
    }

    override fun sendHopAck(link: LinkId, packetIds: List<Long>, epoch: Int) {
        val writer = writers.value[link] ?: return
        if (state.value.links[link]?.phase != LinkPhase.Ready) return
        packetIds.chunked(ControlFrame.MAX_ACK_IDS).forEach { ids ->
            if (writer.enqueue(Channel.Control, ControlFrame.encode(ControlFrame.Ack(epoch, ids))) != SendResult.Queued) {
                Log.w(TAG, "control queue full, hop ack dropped")
            }
        }
    }

    override fun sendAnnounceRequest(link: LinkId, peerId: PeerId): SendResult {
        val writer = writers.value[link] ?: return SendResult.LinkGone
        if (state.value.links[link]?.phase != LinkPhase.Ready) return SendResult.LinkGone
        return writer.enqueue(Channel.Control, ControlFrame.encode(ControlFrame.AnnounceRequest(peerId)))
    }

    private fun onRadio(event: RadioEvent) {
        when (event) {
            is RadioEvent.AdapterChanged -> offer(LinkEvent.AdapterChanged(event.on))
            is RadioEvent.Discovered -> offer(LinkEvent.Discovered(event.ref, clock.nowMs()))
            is RadioEvent.Advertised -> offer(LinkEvent.Advertised(event.ref, event.atMs))
            is RadioEvent.CentralConnected -> offer(LinkEvent.CentralConnected(event.ref))
            is RadioEvent.CentralReady -> offer(LinkEvent.CentralReady(event.ref, event.maxSegment, newNonce(), event.atMs))
            is RadioEvent.PeripheralReady -> offer(LinkEvent.PeripheralReady(event.ref, event.maxSegment, newNonce(), event.atMs))
            is RadioEvent.GattFailed -> {
                readers.remove(event.ref)?.close()
                offer(LinkEvent.GattFailed(event.ref, serviceMissing = event.reason == RadioEvent.GattFailed.SERVICE_MISSING))
            }
            is RadioEvent.Disconnected -> {
                readers.remove(event.ref)?.close()
                offer(LinkEvent.Disconnected(event.ref))
            }
            is RadioEvent.SegmentReceived -> readers.getOrPut(event.ref) { LinkReader(event.ref) }.offer(event.bytes)
        }
    }

    private fun interpret(effect: LinkEffect) {
        when (effect) {
            LinkEffect.StartScan -> radio.startScan()
            LinkEffect.StopScan -> radio.stopScan()
            LinkEffect.StartAdvertising -> radio.startAdvertising()
            LinkEffect.StopAdvertising -> radio.stopAdvertising()
            is LinkEffect.Connect -> radio.connect(effect.ref)
            is LinkEffect.Disconnect -> {
                Log.d(TAG, "disconnect (link state machine)")
                radio.disconnect(effect.ref)
            }
            is LinkEffect.OpenLink -> {
                writers.value[effect.link]?.drop()
                val writer = LinkWriter(effect.link, effect.ref, effect.maxSegment.coerceAtLeast(Segments.MIN_SEGMENT))
                writers.update { it + (effect.link to writer) }
                writer.enqueue(Channel.Control, ControlFrame.encode(hello(effect.ownNonce)))
            }
            is LinkEffect.CloseLink -> {
                // The local link id (a counter, as `L<id>` in the timeline), never a device identifier.
                Log.d(TAG, "close link: ${effect.reason} on L${effect.link.value}")
                val writer = writers.value[effect.link]
                if (writer == null) {
                    radio.disconnect(effect.ref)
                    offer(LinkEvent.Drained(effect.link))
                } else {
                    writer.close(effect.reason)
                }
            }
            is LinkEffect.DropLink -> {
                writers.value[effect.link]?.drop()
                writers.update { it - effect.link }
            }
            is LinkEffect.SendKeepAlive -> {
                // Queued before the link's state reaches anyone who could send (this runs on the owner coroutine),
                // and Control goes before Mesh: the neighbor gets it before our first mesh frame (ADR-031).
                writers.value[effect.link]?.enqueue(Channel.Control, ControlFrame.encode(ControlFrame.KeepAlive))
            }
            is LinkEffect.StartTimer -> {
                val delay = if (effect.jitter) {
                    (effect.delayMs * (0.8 + 0.4 * unitFraction())).toLong()
                } else {
                    effect.delayMs
                }
                timers.start(effect.timer, clock.nowMs() + delay)
            }
            is LinkEffect.CancelTimer -> timers.cancel(effect.timer)
        }
    }

    /** A value in [0, 1) for the backoff jitter, from [random] like every other random input. */
    private fun unitFraction(): Double {
        val b = random.next(2)
        return ((b[0].toInt() and 0xFF) shl 8 or (b[1].toInt() and 0xFF)) / 65_536.0
    }

    /** For a LINK_HELLO of ours, should the event it goes with open a link. */
    private fun newNonce(): List<Byte> = random.next(ControlFrame.NONCE_SIZE).toList()

    private fun hello(nonce: List<Byte>) = ControlFrame.Hello(
        protoMin = LinkTimeouts.PROTOCOL_VERSION,
        protoMax = LinkTimeouts.PROTOCOL_VERSION,
        peerIdHint = state.value.self,
        linkNonce = nonce.toByteArray(),
        l2capPsm = 0,
        maxFrame = Segments.MAX_FRAME,
    )

    /** A queued frame; [onWritten] runs when its last segment went to the radio. [ackId]: the packet a hop ack names. */
    private class Outgoing(val bytes: ByteArray, val onWritten: (() -> Unit)? = null, val ackId: Long? = null)

    private enum class FrameResult { Written, OutOfTime, Failed }

    /** A packet that waits for its hop ack; [writtenAt] is null while its write runs. */
    private class AwaitedAck(val packetId: Long, var writtenAt: Long? = null)

    /**
     * One link's outbound side: bounded queues, one write outstanding, keepalive when idle. Control (hop acks
     * included) always goes before Mesh, so an ack waits behind at most the one frame being written. Relayed frames
     * have their own queue and go last: other phones' traffic never fills our queue and delays our frames by at most
     * the one frame being written.
     *
     * Fragments of large packets go behind all of that, one at a time, so a text passes a photo on every link of its way.
     * Our large packets and relayed fragments take turns. After [SMALL_PER_FRAGMENT] small relayed frames a waiting
     * fragment goes, so other phones' texts cannot stop our photo.
     *
     * Bulk frames go last of all, within the [credit]. After [RELAYED_PER_BULK_BYTES] of other phones' frames and
     * fragments one passes them, but none of ours, so a busy relay does not stop a file.
     *
     * Everything of a link's Bulk traffic is in its writer, also what was granted and received: each new link and each
     * HELLO of ours has a fresh one, so both sides count from 0 again. A frame or credit of the time before is never
     * counted here: the reader hands over only what came behind the neighbor's LINK_HELLO, or drops it.
     */
    private inner class LinkWriter(val id: LinkId, val ref: RadioDeviceRef, val maxSegment: Int) {
        private val control = KChannel<Outgoing>(limits.controlQueue)
        private val mesh = KChannel<Outgoing>(limits.meshQueue)
        private val flooded = KChannel<Outgoing>(limits.floodedQueue)
        private val relayed = KChannel<Outgoing>(limits.relayQueue)
        private val large = KChannel<List<Outgoing>>(limits.largeQueue)
        private val relayedParts = KChannel<Outgoing>(limits.relayedPartsQueue)

        /** In a flow and not a channel: the first one is looked at and stays while there is no credit for it. */
        private val bulk = MutableStateFlow<List<Outgoing>>(emptyList())

        /** Something about Bulk changed that may let the writer go on: a frame, the neighbor's credit, a grant of ours. */
        private val bulkWake = KChannel<Unit>(KChannel.CONFLATED)
        private val credit = BulkCredit()

        /** Bytes of other phones' frames since the last Bulk frame. */
        private var relayedSinceBulk = 0

        /** What is left of the large packet being written. */
        private val fragments = ArrayDeque<Outgoing>()

        /** Small relayed frames since the last fragment: after [SMALL_PER_FRAGMENT] a waiting fragment goes first. */
        private var smallSinceFragment = 0

        /** The last fragment was ours: a relayed one goes first now. */
        private var oursLast = false
        private var closing = false
        private var closeReason: CloseReason? = null

        /** While closing: no segment of a queued frame is written from here on. */
        private var lastSegmentMs = Long.MAX_VALUE

        /** Hung up or dropped: a write that still ends changes nothing, and none follows it. */
        private var ended = false
        private var deadline: Job? = null
        private var seq = 0

        /** When we last wrote a frame, on [bootClock]. */
        private var lastWriteAt = bootClock.nowMs()

        /** A queued frame is being written. */
        private var writing = false

        /**
         * In write order. Like [ackWatch], used only on the link manager's serial scope. At most [MAX_AWAITED]: a
         * neighbor that keeps sending but never acks would let it grow. The oldest stays, since the count runs from
         * it, and so do the newest, whose acks end the wait; the second oldest goes.
         */
        private val awaited = ArrayDeque<AwaitedAck>()
        private var ackWatch: Job? = null
        private val job: Job = scope.launch { run() }

        fun enqueue(channel: Channel, frame: ByteArray): SendResult = enqueue(channel, Outgoing(frame))

        /**
         * A frame from the neighbor came (ADR draft, keepalive answer). A sleeping phone's own keepalive timer may not
         * fire for minutes, because a `delay` counts only awake time; the neighbor's packet wakes it, so it answers
         * then if it has written nothing for [LinkLimits.answerAfterMs] of real time. At most one answer in that time,
         * so two phones never answer each other in a loop.
         */
        fun heard() {
            val now = bootClock.nowMs()
            if (closing || now - lastWriteAt < limits.answerAfterMs) return
            lastWriteAt = now
            enqueue(Channel.Control, ControlFrame.encode(idleFrame()))
        }

        fun enqueue(channel: Channel, frame: Outgoing, cls: TrafficClass = TrafficClass.Directed): SendResult {
            if (closing) return SendResult.LinkGone
            val queue = when {
                channel == Channel.Control -> control
                cls == TrafficClass.Relay -> relayed
                cls == TrafficClass.RelayedParts -> relayedParts
                cls == TrafficClass.Flooded -> flooded
                else -> mesh
            }
            return if (queue.trySend(frame).isSuccess) SendResult.Queued else SendResult.QueueFull
        }

        fun enqueueWhole(frames: List<Outgoing>): SendResult = when {
            closing -> SendResult.LinkGone
            large.trySend(frames).isSuccess -> SendResult.Queued
            else -> SendResult.QueueFull
        }

        fun enqueueBulk(frame: Outgoing): BulkSendResult {
            if (closing) return BulkSendResult.LinkGone
            while (true) {
                val queued = bulk.value
                if (queued.size >= limits.bulkQueue) return BulkSendResult.QueueFull
                if (bulk.compareAndSet(queued, queued + frame)) break
            }
            bulkWake.trySend(Unit)
            return BulkSendResult.Queued
        }

        fun grantBulk(bytes: Int): Boolean {
            if (closing) return false
            credit.grant(bytes)
            bulkWake.trySend(Unit)
            return true
        }

        /** The neighbor's LINK_CREDIT. */
        fun credited(totalBytes: Long) {
            if (credit.credited(totalBytes)) bulkWake.trySend(Unit)
        }

        /** Whether a Bulk frame of [size] bytes from the neighbor is within what we granted. */
        fun acceptsBulk(size: Int): Boolean = credit.accept(size)

        /**
         * The neighbor acknowledged [packetIds]. It read our frames in order, so nothing written before them can
         * still tell us that the link is dead: an older packet without an ack was not opened, or its ack was lost.
         */
        fun acked(packetIds: List<Long>) {
            val last = awaited.indexOfLast { it.packetId in packetIds }
            repeat(last + 1) { awaited.removeFirst() }
        }

        /**
         * Ends the link after [LinkLimits.ackSilentAfterMs] with a hop ack outstanding and no inbound frame, from the
         * end of the oldest unacknowledged write or the neighbor's last frame, whichever is later.
         */
        private suspend fun watchAcks() {
            while (true) {
                val writtenAt = awaited.firstOrNull()?.writtenAt ?: return
                val from = maxOf(writtenAt, readers[ref]?.lastLive ?: writtenAt)
                val leftMs = from + limits.ackSilentAfterMs - clock.nowMs()
                if (leftMs <= 0) {
                    Log.w(TAG, "no frame for ${limits.ackSilentAfterMs} ms with a hop ack outstanding on L${id.value}")
                    offer(LinkEvent.Silent(ref))
                    return
                }
                delay(leftMs)
            }
        }

        fun close(reason: CloseReason?) {
            if (closing) return
            closing = true
            closeReason = reason
            lastSegmentMs = clock.nowMs() + limits.drainMs - if (reason != null) limits.goodbyeMs else 0
            control.close()
            mesh.close()
            // Its own coroutine: a write may never end.
            deadline = scope.launch {
                delay(limits.drainMs)
                hangUp()
                job.cancel()
            }
        }

        fun drop() {
            closing = true
            ended = true
            deadline?.cancel()
            job.cancel()
            ackWatch?.cancel()
        }

        private suspend fun run() {
            while (true) {
                val next = nextFrame() ?: break
                // Listed before the write: the hop ack can come before the radio reports the write done.
                val awaiting = next.second.ackId?.let(::AwaitedAck)?.also {
                    if (awaited.size == MAX_AWAITED) awaited.removeAt(1)
                    awaited.addLast(it)
                }
                writing = true
                val result = writeFrame(next.first, next.second.bytes, untilMs = { lastSegmentMs })
                when (result) {
                    FrameResult.Written -> writing = false
                    FrameResult.OutOfTime -> break
                    FrameResult.Failed -> {
                        if (!ended) offer(LinkEvent.Disconnected(ref))
                        return
                    }
                }
                if (ended) return // the write ended after the hang-up: nobody knows whether it arrived
                lastWriteAt = bootClock.nowMs()
                if (awaiting != null) {
                    awaiting.writtenAt = clock.nowMs()
                    if (ackWatch?.isActive != true) ackWatch = scope.launch { watchAcks() }
                }
                next.second.onWritten?.invoke()
            }
            // Closing: the queues are empty or out of time. Say goodbye and hang up; [deadline] ends it if this takes too long.
            closeReason?.let { writeFrame(Channel.Control, ControlFrame.encode(ControlFrame.Close(it))) }
            hangUp()
        }

        /**
         * Ends the link, once. What is left in the queues was never written: its `onWritten` never runs, and whoever sent
         * it learns from the end of the link (it left `links` when the close began) that it did not go.
         */
        private fun hangUp() {
            if (ended) return
            ended = true
            deadline?.cancel()
            val single = listOf(control, mesh, flooded, relayed, relayedParts).sumOf { generateSequence { it.tryReceive().getOrNull() }.count() }
            val whole = fragments.size + generateSequence { large.tryReceive().getOrNull() }.sumOf { it.size }
            val unsent = single + whole + bulk.value.size + if (writing) 1 else 0
            if (unsent > 0) Log.i(TAG, "closed L${id.value} with $unsent frames not sent")
            radio.disconnect(ref)
            offer(LinkEvent.Drained(id))
        }

        /** The next frame to write; a keepalive after [LinkLimits.keepAliveAfterMs] idle; null once closing and empty or out of time. */
        private suspend fun nextFrame(): Pair<Channel, Outgoing>? {
            // Fixed here: being woken for Bulk without writing anything must not put the keepalive off.
            val idleAt = clock.nowMs() + limits.keepAliveAfterMs
            while (true) {
                if (clock.nowMs() >= lastSegmentMs) return null
                queuedFrame()?.let { return it }
                if (closing) return null
                var woken = false
                val next = withTimeoutOrNull(idleAt - clock.nowMs()) {
                    select<Pair<Channel, Outgoing>?> {
                        control.onReceiveCatching { r -> r.getOrNull()?.let { Channel.Control to it } }
                        mesh.onReceiveCatching { r -> r.getOrNull()?.let { Channel.Mesh to it } }
                        flooded.onReceiveCatching { r -> r.getOrNull()?.let { Channel.Mesh to it } }
                        relayed.onReceiveCatching { r -> r.getOrNull()?.let { Channel.Mesh to relayedOut(it) } }
                        large.onReceiveCatching { r -> r.getOrNull()?.let { Channel.Mesh to firstOf(it) } }
                        relayedParts.onReceiveCatching { r -> r.getOrNull()?.let { Channel.Mesh to relayedOut(it) } }
                        bulkWake.onReceive {
                            woken = true
                            null
                        }
                    }
                }
                if (next != null) return next
                // Woken by a close: once more for what is queued.
                if (!woken && !closing) return Channel.Control to Outgoing(ControlFrame.encode(idleFrame()))
            }
        }

        /**
         * The frame of a link with nothing to say, on its own timer or in answer to the neighbor ([heard]). After a grant it
         * repeats the total: the last LINK_CREDIT may be lost on the air.
         */
        private fun idleFrame(): ControlFrame =
            credit.granted.let { if (it > 0) ControlFrame.Credit(it) else ControlFrame.KeepAlive }

        /**
         * Control first, then our Mesh frames to the neighbor, then ours for others, then relayed ones and fragments, then
         * Bulk (all behind our Mesh frames to the neighbor are not drained on a close). Null: nothing can go now.
         */
        @OptIn(ExperimentalCoroutinesApi::class) // Channel.isEmpty: only this coroutine receives
        private fun queuedFrame(): Pair<Channel, Outgoing>? {
            control.tryReceive().getOrNull()?.let { return Channel.Control to it }
            if (!closing) credit.unsentGrant()?.let { return Channel.Control to Outgoing(ControlFrame.encode(ControlFrame.Credit(it))) }
            mesh.tryReceive().getOrNull()?.let { return Channel.Mesh to it }
            if (closing) return null
            flooded.tryReceive().getOrNull()?.let { return Channel.Mesh to it }
            if (relayedSinceBulk >= RELAYED_PER_BULK_BYTES && fragments.isEmpty() && large.isEmpty) {
                nextBulk()?.let { return Channel.Bulk to it }
            }
            if (smallSinceFragment >= SMALL_PER_FRAGMENT) nextFragment()?.let { return Channel.Mesh to it }
            relayed.tryReceive().getOrNull()?.let {
                smallSinceFragment++
                return Channel.Mesh to relayedOut(it)
            }
            nextFragment()?.let { return Channel.Mesh to it }
            return nextBulk()?.let { Channel.Bulk to it }
        }

        /** The first Bulk frame, if the credit has room for it. Only this coroutine takes frames out. */
        private fun nextBulk(): Outgoing? {
            val first = bulk.value.firstOrNull() ?: return null
            if (!credit.take(first.bytes.size)) return null
            bulk.update { it.drop(1) }
            relayedSinceBulk = 0
            return first
        }

        /** Counts a frame of another phone on its way out. */
        private fun relayedOut(frame: Outgoing): Outgoing {
            relayedSinceBulk = minOf(relayedSinceBulk + frame.bytes.size, RELAYED_PER_BULK_BYTES)
            return frame
        }

        private fun nextFragment(): Outgoing? {
            smallSinceFragment = 0
            if (oursLast) relayedParts.tryReceive().getOrNull()?.let {
                oursLast = false
                return relayedOut(it)
            }
            val ours = fragments.removeFirstOrNull() ?: large.tryReceive().getOrNull()?.let(::firstOf)
            oursLast = ours != null
            return ours ?: relayedParts.tryReceive().getOrNull()?.let(::relayedOut)
        }

        private fun firstOf(packet: List<Outgoing>): Outgoing {
            fragments.addAll(packet)
            return fragments.removeFirst()
        }

        /** [untilMs] is read before each segment: a close can begin in the middle of a frame. The neighbor drops a frame cut short. */
        private suspend fun writeFrame(channel: Channel, frame: ByteArray, untilMs: () -> Long = { Long.MAX_VALUE }): FrameResult {
            for (segment in Segments.split(channel, frame, maxSegment, seq)) {
                if (ended || clock.nowMs() >= untilMs()) return FrameResult.OutOfTime
                seq = (seq + 1) and 0x3F
                if (radio.write(ref, segment) != WriteResult.Sent) return FrameResult.Failed
            }
            return FrameResult.Written
        }
    }

    /**
     * One radio ref's inbound side. Mesh and Bulk frames and credits wait (briefly) for the link to be Ready. It relies
     * on the ordering written in architecture §8.1, "Reader ordering": the radio emits `PeripheralReady` (or
     * `CentralReady`) before that connection's segments, and the link owner and the readers run on one serial dispatcher. A change to
     * either must revisit the wait below.
     */
    private inner class LinkReader(val ref: RadioDeviceRef) {
        private val segments = KChannel<ByteArray>(SEGMENT_QUEUE)
        private val reassembler = SegmentReassembler()
        private var helloSeen = false

        /**
         * The Ready link a passed LINK_HELLO with a new nonce is about to replace (a reopen): until the reducer has
         * taken that HELLO, frames behind it belong to the new link, not to this one.
         */
        private var replacedLink: LinkId? = null

        /**
         * ADR-031, B2: when the radio last delivered a segment of a frame other than LINK_HELLO. Taken on arrival, so
         * a reader held up by a slow collector does not make the neighbor look silent.
         */
        var lastLive = clock.nowMs()
            private set

        /** Whether the frame now arriving counts for liveness; decided by its first segment. */
        private var liveFrame = true

        /** Debug only ([debugForceStuckReopen]): the link on which the neighbor's last mesh frame came. */
        private var meshOn: LinkId? = null

        /** The link whose frames beyond the credit are in the log already. */
        private var overCreditOn: LinkId? = null
        private val job = scope.launch { run() }

        fun offer(bytes: ByteArray) {
            Segments.startsHello(bytes)?.let { liveFrame = !it }
            if (liveFrame) lastLive = clock.nowMs()
            if (!segments.trySend(bytes).isSuccess) Log.w(TAG, "segment queue full")
        }

        fun close() {
            segments.close()
            job.cancel()
        }

        private suspend fun run() {
            while (true) {
                // ADR-031, B2: a deadline from the last frame other than LINK_HELLO, so a neighbor that only
                // reconnects (a LINK_HELLO every few seconds, V2 D6) cannot keep a dead link alive.
                val waitMs = (lastLive + limits.silentAfterMs - clock.nowMs()).coerceAtLeast(1)
                val segment = withTimeoutOrNull(waitMs) { segments.receiveCatching() }
                if (segment == null) {
                    owner.offer(LinkEvent.Silent(ref))
                    lastLive = clock.nowMs()
                    continue
                }
                val bytes = segment.getOrNull() ?: return
                val frame = reassembler.add(bytes) ?: continue
                readyLink()?.let { writers.value[it]?.heard() }
                when (frame.channel) {
                    Channel.Control -> when (val decoded = ControlFrame.decode(frame.bytes)) {
                        is Decoded.Ok -> when (val control = decoded.value) {
                            // Hop acks bypass the reducer: they change no link state.
                            is ControlFrame.Ack -> {
                                helloUsed()
                                val link = readyLink()
                                if (link == null || helloSeen) owner.offer(LinkEvent.PeerFrame(ref, newNonce()))
                                if (link != null) {
                                    writers.value[link]?.acked(control.packetIds)
                                    hopAckFlow.emit(HopAck(link, control.packetIds, control.epoch))
                                }
                            }
                            // Like hop acks: no link state, and proof for a reopened link (ADR-031, B1).
                            is ControlFrame.AnnounceRequest -> {
                                helloUsed()
                                val link = readyLink()
                                if (link == null || helloSeen) owner.offer(LinkEvent.PeerFrame(ref, newNonce()))
                                if (link != null && !announceRequestFlow.tryEmit(AnnounceRequest(link, control.peerId))) {
                                    Log.w(TAG, "announce request dropped: collector behind")
                                }
                            }
                            // No link state either, but it waits for Ready as a Mesh frame does: the neighbor may grant
                            // right behind its LINK_HELLO and LINK_KEEPALIVE, and nothing sends that credit again soon.
                            is ControlFrame.Credit -> linkOfFrame()?.let { writers.value[it]?.credited(control.totalBytes) }
                            is ControlFrame.Hello -> hello(control)
                            else -> {
                                helloUsed()
                                owner.offer(LinkEvent.Control(ref, control, newNonce()))
                            }
                        }
                        is Decoded.Malformed -> Log.w(TAG, "malformed control frame: ${decoded.reason}")
                    }
                    Channel.Mesh, Channel.Bulk -> {
                        meshOn = state.value.linkFor(ref)?.id
                        val link = linkOfFrame()
                        if (link == null) {
                            Log.d(TAG, "${if (frame.channel == Channel.Bulk) "bulk" else "mesh"} frame before the link is Ready, dropped")
                            continue
                        }
                        val received = InboundFrame(link, frame.channel, frame.bytes)
                        if (frame.channel == Channel.Bulk) onBulk(received) else inboundFlow.emit(received)
                    }
                }
            }
        }

        /** Never suspends: a slow collector of Bulk frames must not hold up the messages behind them. */
        private fun onBulk(frame: InboundFrame) {
            if (writers.value[frame.link]?.acceptsBulk(frame.bytes.size) == true) {
                bulkFrames.trySend(frame)
            } else {
                if (overCreditOn != frame.link) Log.w(TAG, "bulk frames beyond the credit on L${frame.link.value}, dropped")
                overCreditOn = frame.link
                bulkFramesOverCredit++
            }
        }

        /** The Ready link the frame just read belongs to, or null: drop it (architecture §8.1, "Frames before Ready"). */
        private suspend fun linkOfFrame(): LinkId? {
            helloUsed()
            val ready = readyLink()
            // ADR-031, B1: a reopened link waits for this frame as proof. Report it before waiting, or
            // the wait would hold the very frame that makes the link Ready.
            if (ready == null || helloSeen) owner.offer(LinkEvent.PeerFrame(ref, newNonce()))
            // Wait for Ready only behind a LINK_HELLO this reader has passed on (the reducer has not taken
            // it yet). Without one, the frame belongs to a link the peer still counts as Ready and we do
            // not: drop it. Waiting would hold the peer's LINK_HELLO queued behind it until our hello
            // timeout ends the link (device run V2 D6: 15 links in 102 s, none Ready). The wait also ends
            // when the link is gone or Closing (that HELLO was refused: a duplicate, a bad version), so the
            // frames and the LINK_CLOSE behind it do not wait 5 s each (review R4, finding 3).
            // A dropped frame is not resent by the link layer; before R4 it was dropped too, after a 5 s
            // stall. Delivery packets come back on the sender's hop-ack timeout, Noise handshake messages
            // on the handshake retry, delivery receipts on the resend at link drop or the 30 s end-to-end
            // retry, chunks of a file by the receiver asking for the next one, a credit with the next credit.
            return ready ?: if (!helloSeen) null else withTimeoutOrNull(LinkTimeouts.HELLO_MS) {
                state.first { s ->
                    s.linkFor(ref).let { it == null || it.phase == LinkPhase.Closing || isReady(it) }
                }.linkFor(ref)?.takeIf(::isReady)?.id
            }
        }

        private fun hello(hello: ControlFrame.Hello) {
            val current = state.value.linkFor(ref)
            if (forceStuckReopen && current != null && current.phase == LinkPhase.Hello) {
                if (current.id == meshOn) {
                    // Debug: the neighbor's mesh frames came on this link before its LINK_HELLO, so it still counted
                    // an old link Ready and this HELLO answers our HELLO from its reopen. Lose it, as V2 D6 did.
                    stuckReopenDrops++
                    Log.w(TAG, "debug: stuck reopen forced, the neighbor's LINK_HELLO is ignored ($stuckReopenDrops since armed)")
                    return
                }
                if (stuckReopenDrops == 0 && !stuckReopenIdleLogged) {
                    // Armed, but the neighbor sent no mesh frame first: a link-up like any other, nothing is forced.
                    // A forced run needs the neighbor sending when the link drops (review R5, finding 3). Only until
                    // the first forced drop: the fresh connection that recovers from it is this case too, and a line
                    // there would void a valid run (review R6, finding 1).
                    stuckReopenIdleLogged = true
                    Log.w(TAG, "debug: stuck reopen armed, but no mesh frame came first: this LINK_HELLO is taken, nothing forced")
                }
            }
            helloSeen = true
            replacedLink = current?.takeIf { it.phase == LinkPhase.Ready && it.peerNonce != hello.linkNonce.toList() }?.id
            owner.offer(LinkEvent.Control(ref, hello, newNonce()))
        }

        private fun isReady(link: Link) = link.phase == LinkPhase.Ready && link.id != replacedLink

        private fun readyLink(): LinkId? = state.value.linkFor(ref)?.takeIf(::isReady)?.id

        /**
         * A frame other than LINK_HELLO that finds the link Ready: the reducer has taken the HELLO passed before it.
         * Clearing the flag keeps a later link on this ref (a reopen, or a drop without a radio Disconnected) from
         * waiting behind a HELLO used up long ago, the V2 D6 stall (review R4, finding 2).
         */
        private fun helloUsed() {
            if (helloSeen && readyLink() != null) {
                helloSeen = false
                replacedLink = null
            }
        }
    }

    private companion object {
        const val TAG = "LinkManager"
        const val SEGMENT_QUEUE = 512

        /** Four texts have about the bytes of one fragment. */
        const val SMALL_PER_FRAGMENT = 4

        /** ADR-049, amendment 1, part 4: this much of other phones' traffic, then one Bulk frame. */
        const val RELAYED_PER_BULK_BYTES = 4 * 1_024

        /** Twice what a burst of 50 messages/s has outstanding at the slowest simulated hop ack (2.4 s). */
        const val MAX_AWAITED = 256
    }
}
