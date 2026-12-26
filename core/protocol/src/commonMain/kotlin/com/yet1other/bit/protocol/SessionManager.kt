package com.yet1other.bit.protocol

import com.yet1other.bit.common.Log
import com.yet1other.bit.common.state.MonotonicClock
import com.yet1other.bit.common.state.RandomBytes
import com.yet1other.bit.common.state.Timers
import com.yet1other.bit.crypto.HandshakeResult
import com.yet1other.bit.crypto.HandshakeStep
import com.yet1other.bit.crypto.IdentityProof
import com.yet1other.bit.crypto.KeyPair
import com.yet1other.bit.crypto.NoiseRole
import com.yet1other.bit.crypto.NoiseXxHandshake
import com.yet1other.bit.crypto.OpenResult
import com.yet1other.bit.crypto.TransportCipher
import com.yet1other.bit.crypto.X25519
import com.yet1other.bit.mesh.MeshRouter
import com.yet1other.bit.mesh.MeshSendResult
import com.yet1other.bit.mesh.PeerDirectory
import com.yet1other.bit.mesh.Reachability
import com.yet1other.bit.mesh.ReceivedPacket
import com.yet1other.bit.mesh.isReachable
import com.yet1other.bit.mesh.wire.PacketType
import com.yet1other.bit.transport.LinkId
import com.yet1other.bit.transport.LinkNonces
import com.yet1other.bit.transport.PeerId
import com.yet1other.bit.transport.PowerProfile
import com.yet1other.bit.vault.IdentityKeys
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select

/**
 * One Noise XX session per peer (architecture §4.2, ADR-004, ADR-029), owned by one actor: every command —
 * a packet, a neighbor change, a timer, a send — runs on one coroutine, so the
 * handshake objects and ciphers are never shared. Sessions live in memory only.
 *
 * A session ends when the peer directory says the peer is out of range, not with its last link: links and routes may
 * change under it. With a Ready link to the peer the lower `PeerId` initiates, and the higher one too after
 * [FALLBACK_MS]. Over hops only, a session starts when there is something to send (ADR-030 amendment 2). Messages 2 and 3 prove the sender's
 * `PeerId` (signing key + bind signature, ADR-029). The initiator repeats message 3 until a transport packet of
 * the responder opens with the new keys (ADR-030). A packet that does not open changes nothing.
 *
 * What the owner reads and writes, and what happens when it is full. Nobody waits for room: the owner itself never
 * suspends but to read, so it cannot wait for a queue that only it empties.
 *
 * | Queue | Bound | Full |
 * |---|---|---|
 * | [fired]: timers | one per timer | never: a lost one would leave a handshake waiting for good |
 * | [reach]: links and reachability | the newest | an older one is replaced: it is state |
 * | [doubts] | one per peer, [MAX_DOUBTS] | dropped, counted; delivery doubts again |
 * | [commands]: packets | [COMMAND_QUEUE] | dropped, counted; no hop ack, so the sender sends again |
 * | [commands]: sends | the same | the caller gets Backpressure, counted |
 * | [receivedFlow] | [RECEIVED_BUFFER] | refused, counted; no hop ack, so the sender seals it again |
 * | [unannounced]: new sessions | the newest per peer, [MAX_UNANNOUNCED] | the oldest is dropped, counted |
 *
 * The owner takes the first three before the next command, so a flood of packets does not hold them back.
 */
class SessionManager(
    private val identity: IdentityKeys,
    private val mesh: MeshRouter,
    private val scope: CoroutineScope,
    private val clock: MonotonicClock,
    private val ephemerals: () -> KeyPair = X25519::generate,
    /** How long the higher PeerId waits for the lower one's message 1 before it initiates too. */
    private val fallbackMs: Long = FALLBACK_MS,
    /** Sent in handshake messages 2 and 3. */
    private val ownCapabilities: PeerCapabilities = PeerCapabilities.SUPPORTED,
    /** The user wrote to this peer: strangers never take its place. Any thread. */
    private val known: (PeerId) -> Boolean = { false },
    /** Only who is reachable is read here. Null: the Ready links alone, for tests with neighbors only. */
    directory: PeerDirectory? = null,
    /** Answers to handshake requests, on the link the request came in on. */
    private val linkSender: LinkSender = LinkSender { to, type, payload, padded, via -> mesh.sendDirected(to, type, payload, padded, via) },
    /**
     * Spreads the repeats and retries by up to 25 % each way, so that phones that start together do not resend in step
     * (review 3.5 finding 5). No default: [DefaultSessionLayerFactory] passes the app's CSPRNG; tests that need exact
     * times pass zero bytes from test code (review 3.5 finding 13).
     */
    private val random: RandomBytes,
    /** The LINK_HELLO nonces of a Ready link; null = not Ready, or a test without them: then no link is bound. */
    private val nonces: (LinkId) -> LinkNonces? = { null },
) : SessionLayer {

    private val self = PeerId.of(identity.peerId)
    /** A send that is not handled any more (stopped) still gets its answer. */
    private val commands = Channel<Command>(COMMAND_QUEUE, onUndeliveredElement = { (it as? Command.Send)?.reply?.complete(SessionSendResult.NoSession) })

    /** Bounded without a capacity: a timer has one job, only the owner starts it, and the owner empties this first. */
    private val fired = Channel<Command>(Channel.UNLIMITED)
    private val reach = Channel<Command>(Channel.CONFLATED)
    private val doubts = MutableStateFlow<Set<PeerId>>(emptySet())
    private val doubted = Channel<Unit>(Channel.CONFLATED)

    /** Sessions not told yet, oldest first. Like [timers] only used in [scope], which runs one coroutine at a time. */
    private val unannounced = LinkedHashMap<PeerId, EstablishedPeer>()
    private val announce = Channel<Unit>(Channel.CONFLATED)

    /** Oldest first. Bounded: peers with a link, peers the user wrote to, and [MAX_STRANGERS] others. */
    /** Entries now, for tests. */
    internal val sessionCount: Int get() = sessions.size

    private val sessions = LinkedHashMap<PeerId, PeerSession>()
    private var lastGeneration = 0

    /** Everyone with a Ready link or a path over hops, from the last report. */
    private var reachable = emptySet<PeerId>()

    /** The directory says there is no path at all (and there is no link). */
    private var outOfRange = emptySet<PeerId>()
    private val totals = HandshakeRoute.entries.associateWith { HandshakeLimits.readsInTotal() }
    private val answers = AnswerCap()

    /** For relayed packets, by the link they came in on. */
    private val linkLimits = HashMap<Pair<LinkId, HandshakeRoute>, RateLimit>()
    private val timers = Timers<SessionTimer>(scope, clock) { fired.trySend(Command.TimerFired(it)) }
    private val receivedFlow = MutableSharedFlow<InboundPayload>(extraBufferCapacity = RECEIVED_BUFFER)
    private val peersFlow = MutableSharedFlow<EstablishedPeer>(extraBufferCapacity = 64)
    private val establishedFlow = MutableStateFlow<Set<PeerId>>(emptySet())
    private val provenFlow = MutableStateFlow<Map<PeerId, EstablishedPeer>>(emptyMap())
    private val countersFlow = MutableStateFlow(SessionCounters())
    private val capabilitiesFlow = MutableStateFlow<Map<PeerId, PeerCapabilities>>(emptyMap())
    private val boundFlow = MutableStateFlow<Map<PeerId, LinkId>>(emptyMap())

    override val received: Flow<InboundPayload> = receivedFlow.asSharedFlow()
    override val peers: Flow<EstablishedPeer> = peersFlow.asSharedFlow()
    override val established: StateFlow<Set<PeerId>> = establishedFlow.asStateFlow()
    override fun establishedPeer(peer: PeerId): EstablishedPeer? = provenFlow.value[peer]
    override val counters: StateFlow<SessionCounters> = countersFlow.asStateFlow()
    override val capabilities: StateFlow<Map<PeerId, PeerCapabilities>> = capabilitiesFlow.asStateFlow()
    override val bound: StateFlow<Map<PeerId, LinkId>> = boundFlow.asStateFlow()

    init {
        scope.launch {
            try {
                while (true) {
                    // The first one that has something: in this order.
                    select {
                        fired.onReceive(::handle)
                        reach.onReceive(::handle)
                        doubted.onReceive { doubts.getAndUpdate { emptySet() }.forEach { handle(Command.Doubt(it)) } }
                        commands.onReceive(::handle)
                    }
                }
            } finally {
                commands.cancel()
            }
        }
        scope.launch {
            for (signal in announce) {
                while (unannounced.isNotEmpty()) unannounced.remove(unannounced.keys.first())?.let { peersFlow.emit(it) }
            }
        }
        scope.launch {
            mesh.received.collect { packet ->
                if (packet.type == PacketType.NoiseHandshake || packet.type == PacketType.NoiseTransport) {
                    if (!commands.trySend(Command.Packet(packet)).isSuccess) dropped("packet") { copy(packetsDropped = packetsDropped + 1) }
                }
            }
        }
        scope.launch {
            // Like [unannounced], what this reads is only used in [scope], which runs one coroutine at a time.
            mesh.hopAcks.collect { ack ->
                sessions.values.firstOrNull { it.bind?.epoch == ack.epoch && it.bind?.packets.orEmpty().any(ack.packetIds::contains) }?.let(::bindArrived)
            }
        }
        scope.launch {
            // A Ready link counts even while the directory does not show it yet.
            combine(mesh.neighborLinks, directory?.reachability ?: flowOf(emptyMap())) { links, all ->
                Command.Reach(
                    links,
                    links.keys + all.filterValues { it.isReachable }.keys,
                    all.filterValues { it is Reachability.OutOfRange }.keys - links.keys,
                )
            }.collect { reach.trySend(it) }
        }
    }

    override suspend fun send(to: PeerId, inner: ByteArray): SessionSendResult = send(to, inner, onlyBound = false)

    override suspend fun sendBound(to: PeerId, inner: ByteArray): SessionSendResult = send(to, inner, onlyBound = true)

    private suspend fun send(to: PeerId, inner: ByteArray, onlyBound: Boolean): SessionSendResult {
        val reply = CompletableDeferred<SessionSendResult>()
        if (!commands.trySend(Command.Send(to, inner, onlyBound, reply)).isSuccess) {
            dropped("send") { copy(sendsRefused = sendsRefused + 1) }
            return SessionSendResult.Backpressure
        }
        return reply.await()
    }

    override fun doubt(peer: PeerId) {
        var room = true
        doubts.update { all ->
            room = peer in all || all.size < MAX_DOUBTS
            if (room) all + peer else all
        }
        if (!room) dropped("doubt") { copy(doubtsDropped = doubtsDropped + 1) }
        doubted.trySend(Unit)
    }

    /** Any thread. A log line for the first of [what] and every [LOG_EVERY]th: a flood must not become a flood of lines. */
    private fun dropped(what: String, count: SessionCounters.() -> SessionCounters) {
        val before = countersFlow.getAndUpdate { it.count() }
        if (before.dropped % LOG_EVERY == 0L) Log.w(TAG, "queue full: $what dropped")
    }

    private val SessionCounters.dropped get() = packetsDropped + sendsRefused + payloadsRefused + doubtsDropped + peersDropped

    override fun close() {
        commands.cancel()
        ciphers().forEach(TransportCipher::destroy)
        handshakes().forEach(NoiseXxHandshake::destroy)
        sessions.clear()
        unannounced.clear()
        boundFlow.value = emptyMap()
        capabilitiesFlow.value = emptyMap()
        publishEstablished()
    }

    /** The handshakes in progress, with their ephemeral keys. */
    internal fun handshakes(): List<NoiseXxHandshake> =
        sessions.values.flatMap { listOfNotNull(it.initiating?.handshake) + it.responding.map(Response::handshake) }

    /** Everything that holds session keys. */
    internal fun ciphers(): List<TransportCipher> =
        sessions.values.flatMap { listOfNotNull(it.transport, it.previous, it.unconfirmed?.cipher, it.late?.cipher) }

    private class PeerSession(val peer: PeerId, val generation: Int) {
        /** The Ready link to the peer; null = over hops only, or not reported yet. */
        var link: LinkId? = null

        /** Something waits for a session that has no link to start it. */
        var wanted = false
        var retryAtMs = 0L

        /** When a packet of the peer last opened. */
        var heardAtMs = 0L

        /** When the last link went; cleared when one is back. */
        var linkLostAtMs: Long? = null

        /**
         * The peer may hold other keys than ours: it was silent from the loss of its last link until a link came back
         * (it may have restarted), or our message 3 was never confirmed. A handshake goes beside the session.
         */
        var uncertain = false

        /** The keys of our handshake whose message 3 was never confirmed: the peer may use them. Only to open. */
        var late: Unconfirmed? = null

        /** Set once when [late] is set; never moved by a packet (review 3.5 finding 10). */
        var lateUntilMs = 0L
        var doubtedAtMs: Long? = null

        /** A flood of relayed packets in the peer's name does not shut out the peer on its own link. */
        val directLimits = HandshakeLimits.ofSender()
        val relayedLimits = HandshakeLimits.ofSender()

        /**
         * The reads of relayed packets in the peer's name, per ingress link (review 3.5 finding 6): junk in its name on
         * one link does not use up what its real packets on another link need. Only Ready links.
         */
        val relayedReads = HashMap<LinkId, HandshakeLimits>()

        /** The handshake we started, while it waits for message 2. */
        var initiating: Initiating? = null

        /** The handshake we started, after message 3 went out. */
        var unconfirmed: Unconfirmed? = null

        /** The peer's handshakes that wait for message 3, oldest first. Anyone can send a message 1 in its name. */
        val responding = ArrayDeque<Response>()
        var transport: TransportCipher? = null

        /** The keys the handshake of [transport] proved. */
        var proven: EstablishedPeer? = null
        var epoch = 0
        var establishedAtMs = 0L

        /** The cipher before the last (re)handshake, kept for packets already on the way (§4.2). */
        var previous: TransportCipher? = null
        var previousEpoch = 0
        var previousUntilMs = 0L
        var failures = 0

        /** The message 3 we accepted: the same bytes again mean that our confirmation was lost. */
        var message3: ByteArray? = null
        var message3UntilMs = 0L

        /** The message 1 of that handshake: a repeat that was slower than message 3 needs no answer. */
        var message1: ByteArray? = null

        /** Our LINK_BIND of the current link and session. */
        var bind: BindOnTheWay? = null

        val ownHandshake: Boolean get() = initiating != null || unconfirmed != null
    }

    private class Initiating(val handshake: NoiseXxHandshake, val message1: ByteArray, val startedAtMs: Long) {
        var repeats = 0
    }

    /** The responder may not have these keys yet: they open packets, they never seal (ADR-030). */
    private class Unconfirmed(val cipher: TransportCipher, val peer: EstablishedPeer, val message3: ByteArray) {
        var sent = 0
    }

    /** [message2] is kept to answer a repeated message 1 without any new cryptography (ADR-030). */
    private class Response(
        val handshake: NoiseXxHandshake,
        val message1: ByteArray,
        val message2: ByteArray,
        val direct: Boolean,
        val untilMs: Long,
        var answeredAtMs: Long,
    )

    private sealed interface Command {
        class Packet(val packet: ReceivedPacket) : Command
        class Reach(val links: Map<PeerId, LinkId>, val reachable: Set<PeerId>, val outOfRange: Set<PeerId>) : Command
        class Doubt(val peer: PeerId) : Command
        class Send(val to: PeerId, val inner: ByteArray, val onlyBound: Boolean, val reply: CompletableDeferred<SessionSendResult>) : Command
        class TimerFired(val timer: SessionTimer) : Command
    }

    private sealed interface SessionTimer {
        val peer: PeerId
        val generation: Int

        data class HandshakeTimeout(override val peer: PeerId, override val generation: Int) : SessionTimer
        data class Message1(override val peer: PeerId, override val generation: Int) : SessionTimer
        data class Message3(override val peer: PeerId, override val generation: Int) : SessionTimer
        data class Retry(override val peer: PeerId, override val generation: Int) : SessionTimer
        data class Fallback(override val peer: PeerId, override val generation: Int) : SessionTimer
        data class Unreported(override val peer: PeerId, override val generation: Int) : SessionTimer
        data class Bind(override val peer: PeerId, override val generation: Int) : SessionTimer
        data class LateKeys(override val peer: PeerId, override val generation: Int) : SessionTimer
    }

    private fun handle(command: Command) {
        when (command) {
            is Command.Reach -> reach(command.links, command.reachable, command.outOfRange)
            is Command.Doubt -> sessions[command.peer]?.let(::checkSession)
            is Command.Packet -> when (command.packet.type) {
                PacketType.NoiseHandshake -> handshakePacket(command.packet)
                else -> transportPacket(command.packet)
            }
            is Command.Send -> command.reply.complete(send(command))
            is Command.TimerFired -> timer(command.timer)
        }
    }

    // --- who can be reached ------------------------------------------------------------------------------

    private fun reach(links: Map<PeerId, LinkId>, reachable: Set<PeerId>, outOfRange: Set<PeerId>) {
        this.reachable = reachable
        this.outOfRange = outOfRange
        linkLimits.keys.retainAll { (link, _) -> link in links.values }
        answers.retain(links.values)
        for ((peer, link) in links) {
            val session = sessions.getOrPut(peer) { newSession(peer) }
            if (session.link == link) continue
            val before = session.link
            session.link = link
            bindLink(session)
            when {
                // Another link, or the first one to a peer reached over hops: the peer may have restarted with no loss
                // known here. Keep the session, but a handshake in progress starts again: a peer that restarted does
                // not know it.
                session.ownHandshake -> initiate(session)
                before != null -> Unit
                // First contact, or back after a loss. A message 1 of the peer can be here before this report of the
                // link, so nothing is reset now. A peer that sent nothing that opened since its link went may have
                // restarted and lost the session we keep.
                else -> {
                    session.uncertain = session.transport != null && session.linkLostAtMs?.let { session.heardAtMs <= it } == true
                    session.linkLostAtMs = null
                    startOnLink(session)
                }
            }
        }
        // The links of now: [links] can be older, and must not take the proof of a newer one away.
        val live = mesh.neighborLinks.value
        boundFlow.update { all -> all.filter { (peer, link) -> live[peer] == link } }
        for (session in sessions.values.toList()) {
            session.relayedReads.keys.retainAll(links.values.toSet())
            if (session.peer !in links) {
                // ADR-029: the loss of the last link ends a handshake that has no session yet; a session stays.
                if (session.link != null && session.transport == null) {
                    remove(session)
                    continue
                }
                if (session.link != null) session.linkLostAtMs = clock.nowMs()
                session.link = null
            }
            when {
                session.transport == null || session.peer in reachable -> Unit
                heardLately(session) -> keepWhileHeard(session)
                else -> remove(session)
            }
        }
        publishEstablished()
    }

    /** A Ready link to the peer: the lower `PeerId` starts at once, the other after [fallbackMs] (ADR-029). */
    private fun startOnLink(session: PeerSession) {
        if (self < session.peer) {
            initiateIfNeeded(session)
        } else {
            timers.start(SessionTimer.Fallback(session.peer, session.generation), clock.nowMs() + spread(fallbackMs))
        }
    }

    /** [SessionLayer.doubt]. A peer with a link of its own starts a handshake itself when it restarts (ADR-029). */
    private fun checkSession(session: PeerSession) {
        val now = clock.nowMs()
        if (session.transport == null || session.link != null || session.ownHandshake || !mayReach(session)) return
        if (now - session.heardAtMs < HEARD_LATELY_MS) return
        if (session.doubtedAtMs?.let { now - it < DOUBT_SPACING_MS } == true) return
        session.doubtedAtMs = now
        initiate(session)
    }

    /** [UNREPORTED_MS] after the last authenticated packet of a peer that neither a link nor the directory shows. */
    private fun unreported(session: PeerSession) {
        if (session.peer in reachable) return
        if (heardLately(session)) return keepWhileHeard(session)
        remove(session)
        publishEstablished()
    }

    /**
     * An authenticated packet of the peer (one that opened in its session, or the handshake that made it) came within
     * [UNREPORTED_MS]: the peer counts as reachable over relays until then, also
     * when the directory says out of range. A claimed sender alone never counts.
     */
    private fun heardLately(session: PeerSession): Boolean =
        session.transport != null && clock.nowMs() - session.heardAtMs < UNREPORTED_MS

    /** Worth a handshake: a link, the directory shows the peer, it was heard lately, or the directory does not know it. */
    private fun mayReach(session: PeerSession): Boolean = session.peer !in outOfRange || heardLately(session)

    /** Ends the session [UNREPORTED_MS] after its last authenticated packet unless the directory shows the peer again. */
    private fun keepWhileHeard(session: PeerSession) {
        timers.start(SessionTimer.Unreported(session.peer, session.generation), session.heardAtMs + UNREPORTED_MS)
    }

    private fun remove(session: PeerSession) {
        sessions.remove(session.peer)
        val (peer, generation) = session.peer to session.generation
        timers.cancel(SessionTimer.HandshakeTimeout(peer, generation))
        timers.cancel(SessionTimer.Message1(peer, generation))
        timers.cancel(SessionTimer.Message3(peer, generation))
        timers.cancel(SessionTimer.Retry(peer, generation))
        timers.cancel(SessionTimer.Fallback(peer, generation))
        timers.cancel(SessionTimer.Unreported(peer, generation))
        timers.cancel(SessionTimer.LateKeys(peer, generation))
        timers.cancel(SessionTimer.Bind(peer, generation))
        boundFlow.update { it - peer }
        dropLate(session)
    }

    /** Our message 3 of [keys] was never confirmed: they stay to open for [LATE_KEYS_MS], in place of older ones. */
    private fun makeLate(session: PeerSession, keys: Unconfirmed) {
        dropLate(session)
        // One slot per peer, and [MAX_LATE_KEYS] in all: the oldest go first (review 3.5 finding 11).
        val others = sessions.values.filter { it.late != null }
        if (others.size >= MAX_LATE_KEYS) others.minBy { it.lateUntilMs }.let { oldest ->
            timers.cancel(SessionTimer.LateKeys(oldest.peer, oldest.generation))
            dropLate(oldest)
        }
        session.late = keys
        session.lateUntilMs = clock.nowMs() + LATE_KEYS_MS
        timers.start(SessionTimer.LateKeys(session.peer, session.generation), session.lateUntilMs)
    }

    /** Late keys whose time is over, or that a newer session made useless: zeroed. */
    private fun dropLate(session: PeerSession) {
        session.late?.cipher?.destroy()
        session.late = null
    }

    private fun newSession(peer: PeerId) = PeerSession(peer, ++lastGeneration)

    /** False = no place for another stranger: every one there has a session or a handshake that waits. */
    private fun makeRoom(): Boolean {
        val strangers = sessions.values.filter { it.link == null && !it.ownHandshake && !known(it.peer) }
        if (strangers.size < MAX_STRANGERS) return true
        val now = clock.nowMs()
        val idle = strangers.firstOrNull { it.transport == null && it.responding.none { r -> r.untilMs > now } } ?: return false
        remove(idle)
        return true
    }

    // --- handshake ---------------------------------------------------------------------------------------

    private fun initiateIfNeeded(session: PeerSession) {
        if (mayReach(session) && !session.ownHandshake && (handshakeNeeded(session) || session.uncertain)) initiate(session)
    }

    /** Over hops nothing starts by itself: a handshake costs three packets on every hop. */
    private fun send(command: Command.Send): SessionSendResult {
        if (command.onlyBound) {
            val link = boundLink(command.to) ?: return SessionSendResult.NoRoute
            return seal(command.to, command.inner, link)
        }
        val result = seal(command.to, command.inner)
        if (result == SessionSendResult.NoSession && command.to !in outOfRange) {
            val session = sessions.getOrPut(command.to) { newSession(command.to) }
            session.wanted = true
            // With a link, its own rules start the handshake.
            if (session.link == null && clock.nowMs() >= session.retryAtMs) initiateIfNeeded(session)
        }
        return result
    }

    /** [ms] ± 25 %, uniform; exactly [ms] for zero bytes. */
    private fun spread(ms: Long): Long {
        val bytes = random.next(2)
        val offset = (bytes[0].toInt() shl 8) or (bytes[1].toInt() and 0xFF) // -32 768..32 767
        return ms + ms * offset / (4 * 32_768)
    }

    private fun handshakeNeeded(session: PeerSession): Boolean =
        session.transport?.let { rekeyDue(session, it) } ?: true

    private fun initiate(session: PeerSession) {
        val handshake = NoiseXxHandshake(NoiseRole.Initiator, identity.noiseStatic, PROLOGUE)
        val step = handshake.writeMessage(ephemerals()) { ByteArray(0) }
        if (step !is HandshakeStep.Write) return failHandshake(session)
        session.initiating = Initiating(handshake, step.message, clock.nowMs())
        session.uncertain = false
        // A message 3 that went out may have been taken: those keys stay, to open.
        session.unconfirmed?.let { makeLate(session, it) }
        session.unconfirmed = null
        countersFlow.update { it.copy(handshakesStarted = it.handshakesStarted + 1) }
        sendHandshake(session.peer, STAGE_1, step.message)
        scheduleMessage1(session)
        timers.start(SessionTimer.HandshakeTimeout(session.peer, session.generation), clock.nowMs() + HANDSHAKE_TIMEOUT_MS)
    }

    /** The same bytes again 3, 6 and 12 s after the first, while message 2 has not come (ADR-030). */
    private fun scheduleMessage1(session: PeerSession) {
        val initiating = session.initiating ?: return
        val afterMs = MESSAGE_1_REPEATS_MS.getOrNull(initiating.repeats) ?: return
        timers.start(SessionTimer.Message1(session.peer, session.generation), initiating.startedAtMs + spread(afterMs))
    }

    private fun repeatMessage1(session: PeerSession) {
        val initiating = session.initiating ?: return
        initiating.repeats++
        sendHandshake(session.peer, STAGE_1, initiating.message1)
        scheduleMessage1(session)
    }

    private fun handshakePacket(packet: ReceivedPacket) {
        val bytes = packet.payload
        if (bytes.isEmpty()) return countBad()
        val ownLink = packet.hops == 0 && mesh.neighborLinks.value[packet.sender] == packet.ingress
        val relayedOn = packet.ingress.takeUnless { ownLink }
        val from = From(packet.ingress, ownLink)
        // Only a message 1 can make an entry, and only within the limits ([respond]).
        val session = sessions[packet.sender]
            ?: if (bytes[0].toInt() == STAGE_1) newSession(packet.sender) else return countBad()
        val message = bytes.copyOfRange(1, bytes.size)
        when (bytes[0].toInt()) {
            STAGE_1 -> {
                // Both initiated: the lower PeerId (mine) stays initiator, they yield (§4.2).
                if (session.ownHandshake && self < packet.sender) return
                respond(session, message, from)
            }
            STAGE_2 -> {
                val handshake = session.initiating?.handshake?.copy() ?: return countBad()
                if (!allowed(session, from.relayedOn)) return
                val read = handshake.readMessage(message) as? HandshakeStep.Read ?: return countBad()
                val remote = handshake.remoteStaticKey ?: return failHandshake(session)
                val proven = prove(packet.sender, remote, read) ?: return countFailure(identity = true)
                val written = handshake.writeMessage(ephemerals()) { h -> myPayload(h) }
                if (written !is HandshakeStep.Write) return failHandshake(session)
                val result = written.result ?: return failHandshake(session)
                // The two sides must not finish one handshake each. The lower PeerId's wins; and a higher one that gets
                // an answer knows that the lower one has no handshake in progress.
                session.responding.clear()
                session.initiating = null
                timers.cancel(SessionTimer.Message1(session.peer, session.generation))
                session.unconfirmed = Unconfirmed(TransportCipher(result.keys), proven.inSession(result), written.message)
                sendMessage3(session)
            }
            STAGE_3 -> readMessage3(session, message, from)
            else -> countBad()
        }
    }

    /**
     * Takes one piece of work from the limits of the claimed sender, of the link and of everyone on that route.
     * [relayedOn]: the link of a relayed packet; null = it came over the sender's own link.
     */
    private fun allowed(session: PeerSession, relayedOn: LinkId?): Boolean {
        val route = when {
            relayedOn == null -> HandshakeRoute.Direct
            session.transport != null || known(session.peer) -> HandshakeRoute.Known
            else -> HandshakeRoute.Stranger
        }
        val limits = listOfNotNull(
            if (relayedOn == null) session.directLimits.reads else session.relayedReads.getOrPut(relayedOn) { HandshakeLimits.ofSender() }.reads,
            relayedOn?.let { linkLimits.getOrPut(it to route) { HandshakeLimits.readsOfLink() } },
            totals.getValue(route),
        )
        val now = clock.nowMs()
        if (!limits.all { it.allows(now) }) {
            countLimited()
            return false
        }
        limits.forEach { it.take(now) }
        return true
    }

    /** Where a handshake request came in, and whether from the neighbor of that link itself. */
    private class From(val link: LinkId, val direct: Boolean) {
        val relayedOn: LinkId? get() = link.takeUnless { direct }
    }

    /**
     * [AnswerCap], and for a new message 1 or its repeat also the claimed sender's own limit (an extra: the name can
     * change every time). A confirmation needs no limit of the sender: messages 1 in its name must not hold it back.
     */
    private fun mayAnswer(session: PeerSession, from: From, ofSender: Boolean = true): Boolean {
        val now = clock.nowMs()
        val own = (if (from.direct) session.directLimits else session.relayedLimits).answers.takeIf { ofSender }
        if (own?.allows(now) == false || !answers.take(from.link, from.direct, now)) {
            countLimited()
            return false
        }
        own?.take(now)
        return true
    }

    private fun countLimited() {
        countersFlow.update { it.copy(handshakesLimited = it.handshakesLimited + 1) }
    }

    private fun respond(session: PeerSession, message1: ByteArray, from: From) {
        val direct = from.direct
        val now = clock.nowMs()
        session.responding.removeAll { it.untilMs <= now }
        if (now < session.message3UntilMs && session.message1.contentEquals(message1)) return
        session.responding.firstOrNull { it.message1.contentEquals(message1) }?.let { pending ->
            // Our message 2 was lost, or someone replays message 1.
            if (now - pending.answeredAtMs < MESSAGE_2_SPACING_MS || !mayAnswer(session, from)) return
            pending.answeredAtMs = now
            return sendHandshake(session.peer, STAGE_2, pending.message2, from.link)
        }
        // The cap comes before any Noise work and before an entry is made.
        if (!mayAnswer(session, from)) return
        val handshake = NoiseXxHandshake(NoiseRole.Responder, identity.noiseStatic, PROLOGUE)
        if (handshake.readMessage(message1) !is HandshakeStep.Read) return countBad()
        if (session.responding.size == MAX_RESPONDING) {
            // A relayed message 1 never pushes out one that came over the peer's own link.
            val oldest = session.responding.firstOrNull { !it.direct } ?: session.responding.first()
            if (oldest.direct && !direct) return countLimited()
            session.responding.remove(oldest)
        }
        val written = handshake.writeMessage(ephemerals()) { h -> myPayload(h) }
        if (written !is HandshakeStep.Write) return countBad()
        if (session.peer !in sessions) {
            if (!direct && !known(session.peer) && !makeRoom()) return countLimited()
            sessions[session.peer] = session
        }
        session.responding.addLast(Response(handshake, message1, written.message, direct, now + HANDSHAKE_TIMEOUT_MS, now))
        sendHandshake(session.peer, STAGE_2, written.message, from.link)
    }

    /** The same bytes every time: again 1, 3, 7 and 15 s after the first, until the session is confirmed (ADR-030). */
    private fun sendMessage3(session: PeerSession) {
        val unconfirmed = session.unconfirmed ?: return
        sendHandshake(session.peer, STAGE_3, unconfirmed.message3)
        timers.start(SessionTimer.Message3(session.peer, session.generation), clock.nowMs() + spread(MESSAGE_3_MS shl unconfirmed.sent++))
    }

    private fun readMessage3(session: PeerSession, message: ByteArray, from: From) {
        val repeated = clock.nowMs() < session.message3UntilMs && session.message3.contentEquals(message)
        if (!repeated && session.responding.isEmpty()) return countBad()
        if (repeated) return if (mayAnswer(session, from, ofSender = false)) confirm(session, from.link) else Unit
        if (!allowed(session, from.relayedOn)) return
        for ((index, response) in session.responding.withIndex()) {
            if (response.untilMs <= clock.nowMs()) continue
            val read = response.handshake.copy().readMessage(message) as? HandshakeStep.Read ?: continue
            val result = read.result ?: continue
            val proven = prove(session.peer, result.remoteStatic, read)
            if (proven == null) {
                session.responding.remove(response)
                return countFailure(identity = true)
            }
            // The peer may have started again since (its link changed): its newer handshakes can still complete.
            val newer = session.responding.drop(index + 1)
            establish(session, TransportCipher(result.keys), proven.inSession(result))
            session.responding.addAll(newer)
            session.message3 = message
            session.message1 = response.message1
            session.message3UntilMs = clock.nowMs() + HANDSHAKE_TIMEOUT_MS
            return if (mayAnswer(session, from, ofSender = false)) confirm(session, from.link) else Unit
        }
        countBad()
    }

    /** An empty inner payload in the new session tells the initiator that message 3 arrived (ADR-030). */
    private fun confirm(session: PeerSession, via: LinkId) {
        seal(session.peer, ByteArray(0), via)
    }

    private fun myPayload(handshakeHash: ByteArray): ByteArray = HandshakePayload(
        protocolVersion = PROTOCOL_VERSION,
        signingKey = identity.signing.publicKey,
        bindSignature = IdentityProof.sign(identity.signing.privateKey, handshakeHash),
        capabilities = ownCapabilities,
    ).encode()

    private fun prove(sender: PeerId, remoteStatic: ByteArray, read: HandshakeStep.Read): EstablishedPeer? =
        IdentityBinding.prove(sender, remoteStatic, read.payload, read.hashBeforePayload)

    private fun EstablishedPeer.inSession(result: HandshakeResult) =
        EstablishedPeer(peer, fingerprint, noiseKey, signingKey, epochOf(result.handshakeHash), capabilities)

    /** [late]: keys of an earlier handshake of ours that just opened; a newer handshake in progress goes on. */
    private fun establish(session: PeerSession, cipher: TransportCipher, peer: EstablishedPeer, late: Boolean = false) {
        if (late) {
            session.late = null
            timers.cancel(SessionTimer.LateKeys(session.peer, session.generation))
        } else {
            dropLate(session)
        }
        if (!late) {
            timers.cancel(SessionTimer.HandshakeTimeout(session.peer, session.generation))
            timers.cancel(SessionTimer.Message1(session.peer, session.generation))
            timers.cancel(SessionTimer.Fallback(session.peer, session.generation))
            session.initiating = null
            session.unconfirmed = null
            session.responding.clear()
            session.message3 = null
            session.message1 = null
            session.uncertain = false
            session.failures = 0
            session.retryAtMs = 0
        }
        session.transport?.let {
            session.previous = it
            session.previousEpoch = session.epoch
            session.previousUntilMs = clock.nowMs() + PREVIOUS_KEYS_MS
        }
        session.transport = cipher
        // The proof of the link was of these keys. A peer id is only 8 bytes of them.
        if (session.proven?.fingerprint?.contentEquals(peer.fingerprint) == false) boundFlow.update { it - peer.peer }
        session.proven = peer
        session.epoch = peer.epoch
        session.establishedAtMs = clock.nowMs()
        session.heardAtMs = clock.nowMs()
        session.wanted = false
        if (session.peer !in reachable) keepWhileHeard(session)
        countersFlow.update { it.copy(handshakesCompleted = it.handshakesCompleted + 1) }
        capabilitiesFlow.update { all ->
            (if (all.size < MAX_CAPABILITIES) all else all.filterKeys(sessions::containsKey)) + (peer.peer to peer.capabilities)
        }
        // The newest session of a peer is the one that counts, and the last one made comes last.
        unannounced.remove(peer.peer)
        if (unannounced.size >= MAX_UNANNOUNCED) {
            unannounced.remove(unannounced.keys.first())
            dropped("session") { copy(peersDropped = peersDropped + 1) }
        }
        unannounced[peer.peer] = peer
        announce.trySend(Unit)
        publishEstablished()
        bindLink(session)
    }

    /** The handshake we started failed. */
    private fun failHandshake(session: PeerSession) {
        timers.cancel(SessionTimer.HandshakeTimeout(session.peer, session.generation))
        timers.cancel(SessionTimer.Message1(session.peer, session.generation))
        session.initiating = null
        // The peer may have taken our message 3 and use these keys: keep them to open, and make sure with a new one.
        session.unconfirmed?.let { makeLate(session, it) }
        session.unconfirmed = null
        if (session.late != null) session.uncertain = true
        session.failures++
        countFailure(identity = false)
        if (handshakeNeeded(session) || session.uncertain) {
            session.retryAtMs = clock.nowMs() + spread(retryMs(session.failures))
            timers.start(SessionTimer.Retry(session.peer, session.generation), session.retryAtMs)
        }
    }

    private fun countFailure(identity: Boolean) {
        countersFlow.update {
            it.copy(
                handshakeFailures = it.handshakeFailures + 1,
                identityBindFailures = it.identityBindFailures + if (identity) 1 else 0,
            )
        }
        if (identity) Log.w(TAG, "handshake failed: identity not proven")
    }

    /** [via]: an answer, only on the link its request came in on; it is dropped if that link is gone. */
    private fun sendHandshake(to: PeerId, stage: Int, message: ByteArray, via: LinkId? = null) {
        val bytes = byteArrayOf(stage.toByte()) + message
        if (via == null) mesh.sendDirected(to, PacketType.NoiseHandshake, bytes) else linkSender.send(to, PacketType.NoiseHandshake, bytes, false, via)
    }

    // --- which link is whose (ADR-013) --------------------------------------------------------------------

    /** The link [peer] proved to be at the other end of, while it is still its link. */
    private fun boundLink(peer: PeerId): LinkId? = boundFlow.value[peer]?.takeIf { mesh.neighborLinks.value[peer] == it }

    /** Tells the peer once per link and session that we are at the other end of its link. */
    private fun bindLink(session: PeerSession) {
        val link = session.link ?: return
        if (session.transport == null || session.bind?.let { it.link == link && it.epoch == session.epoch } == true) return
        session.bind = BindOnTheWay(link, session.epoch)
        sendBind(session)
    }

    private fun sendBind(session: PeerSession) {
        val bind = session.bind ?: return
        if (bind.done || bind.link != session.link || bind.epoch != session.epoch) return
        nonces(bind.link)?.let { (seal(session.peer, LinkBind.encode(it.received), bind.link) as? SessionSendResult.Sent) }?.let { bind.packets += it.packetIds }
        if (++bind.tries < BIND_TRIES) timers.start(SessionTimer.Bind(session.peer, session.generation), clock.nowMs() + spread(BIND_AGAIN_MS))
    }

    private fun bindArrived(session: PeerSession) {
        session.bind?.done = true
        timers.cancel(SessionTimer.Bind(session.peer, session.generation))
    }

    /**
     * False = no hop ack, so the peer sends it again: the links and nonces this phone sees may be behind the packet (a new link, a reopen, a
     * duplicate that took the place of another). Only a bind that is taken or can never be right is acked.
     */
    private fun takeBind(session: PeerSession, packet: ReceivedPacket, epoch: Int, inner: ByteArray): Boolean {
        val theirs = LinkBind.decode(inner)
        val ours = nonces(packet.ingress)?.sent
        val couldBe = packet.hops == 0 && epoch == session.epoch && theirs != null
        if (couldBe && (ours == null || mesh.neighborLinks.value[packet.sender] != packet.ingress)) return false
        val proven = couldBe && ours.contentEquals(theirs)
        if (proven) boundFlow.update { it + (packet.sender to packet.ingress) }
        countersFlow.update { if (proven) it.copy(linksBound = it.linksBound + 1) else it.copy(bindsRefused = it.bindsRefused + 1) }
        return true
    }

    // --- transport ---------------------------------------------------------------------------------------

    private fun seal(to: PeerId, inner: ByteArray, via: LinkId? = null): SessionSendResult {
        val session = sessions[to]
        val cipher = session?.transport ?: return SessionSendResult.NoSession
        if (!session.ownHandshake && rekeyDue(session, cipher)) initiate(session)
        val (plaintext, padded) = TransportPadding.pad(inner)
        val sealed = cipher.seal(plaintext)
        val neighbors = mesh.neighborLinks.value
        val sent = if (via == null) mesh.sendDirected(to, PacketType.NoiseTransport, sealed, padded) else linkSender.send(to, PacketType.NoiseTransport, sealed, padded, via)
        return when (val result = sent) {
            is MeshSendResult.Sent -> {
                // The link can be a second one to the same neighbor, which the map does not show; but not another peer's.
                val direct = to in neighbors && neighbors.none { (peer, link) -> peer != to && link in result.links }
                SessionSendResult.Sent(result.packetIds.map { it.value }, result.link, session.epoch, links = result.links, direct = direct)
            }
            MeshSendResult.NoRoute -> SessionSendResult.NoRoute
            MeshSendResult.Backpressure -> SessionSendResult.Backpressure
        }
    }

    private fun rekeyDue(session: PeerSession, cipher: TransportCipher): Boolean =
        cipher.sealed >= REKEY_MESSAGES || clock.nowMs() - session.establishedAtMs >= REKEY_AFTER_MS

    private fun transportPacket(packet: ReceivedPacket) {
        val session = sessions[packet.sender] ?: return countBad()
        val (epoch, plaintext) = open(session, packet.payload) ?: return
        session.heardAtMs = clock.nowMs()
        val inner = TransportPadding.unpad(plaintext) ?: return countBad()
        if (LinkBind.isOne(inner)) {
            if (takeBind(session, packet, epoch, inner)) mesh.ackOpened(packet, epoch)
            return
        }
        val bound = packet.hops == 0 && epoch == session.epoch && boundLink(packet.sender) == packet.ingress
        // An empty one is a session confirmation (ADR-030). One without a place in the buffer is lost here: no hop ack
        // may say that we have it.
        if (inner.isNotEmpty() && !receivedFlow.tryEmit(InboundPayload(packet.sender, packet.hops, packet.ingress, inner, bound))) {
            return dropped("payload") { copy(payloadsRefused = payloadsRefused + 1) }
        }
        // ADR-028: the hop ack goes only now that the packet opened, with the epoch of the session that opened it.
        mesh.ackOpened(packet, epoch)
    }

    /** (epoch of the session that opened it, plaintext), or null. */
    private fun open(session: PeerSession, payload: ByteArray): Pair<Int, ByteArray>? {
        val unconfirmed = session.unconfirmed
        val late = session.late?.takeIf { clock.nowMs() < session.lateUntilMs }
        val ciphers = listOfNotNull(
            session.transport?.let { it to session.epoch },
            unconfirmed?.let { it.cipher to it.peer.epoch },
            late?.let { it.cipher to it.peer.epoch },
            session.previous?.takeIf { clock.nowMs() < session.previousUntilMs }?.let { it to session.previousEpoch },
        )
        var replay = false
        for ((cipher, epoch) in ciphers) {
            when (val result = cipher.open(payload)) {
                is OpenResult.Ok -> {
                    if (unconfirmed != null && cipher === unconfirmed.cipher) establish(session, cipher, unconfirmed.peer)
                    if (late != null && cipher === late.cipher) establish(session, cipher, late.peer, late = true)
                    return epoch to result.plaintext
                }
                // The nonce is checked before the tag, so this can be a new packet of another session.
                OpenResult.Replay -> replay = true
                OpenResult.Invalid -> Unit
            }
        }
        if (replay) countersFlow.update { it.copy(replays = it.replays + 1) } else countBad()
        return null
    }

    // --- timers ------------------------------------------------------------------------------------------

    private fun timer(timer: SessionTimer) {
        val session = sessions[timer.peer]?.takeIf { it.generation == timer.generation } ?: return
        when (timer) {
            is SessionTimer.HandshakeTimeout -> if (session.ownHandshake) failHandshake(session)
            is SessionTimer.Message1 -> repeatMessage1(session)
            is SessionTimer.Message3 -> sendMessage3(session)
            is SessionTimer.Retry -> if (session.link != null || session.wanted) initiateIfNeeded(session)
            is SessionTimer.Fallback -> initiateIfNeeded(session)
            is SessionTimer.Unreported -> unreported(session)
            is SessionTimer.LateKeys -> dropLate(session)
            is SessionTimer.Bind -> sendBind(session)
        }
    }

    /** First 4 bytes of the handshake hash, never 0 (0 = a relay's custody ack). */
    private fun epochOf(handshakeHash: ByteArray): Int {
        var value = 0
        for (i in 0 until 4) value = (value shl 8) or (handshakeHash[i].toInt() and 0xFF)
        return if (value == 0) 1 else value
    }

    private fun publishEstablished() {
        // First the keys, so a peer in [established] always has them.
        provenFlow.value = sessions.values.mapNotNull { it.proven }.associateBy { it.peer }
        establishedFlow.value = sessions.values.filter { it.transport != null }.map { it.peer }.toSet()
    }

    private fun countBad() {
        countersFlow.update { it.copy(openFailures = it.openFailures + 1) }
    }

    companion object {
        private const val TAG = "Sessions"
        const val PROTOCOL_VERSION = 1

        /** ADR-004: `"bitmessage/noise/1"` + protocol version. */
        val PROLOGUE: ByteArray = "bitmessage/noise/1".encodeToByteArray() + byteArrayOf(PROTOCOL_VERSION.toByte())

        private const val STAGE_1 = 1
        private const val STAGE_2 = 2
        private const val STAGE_3 = 3
        private const val COMMAND_QUEUE = 1_024
        private const val RECEIVED_BUFFER = 256
        internal const val MAX_DOUBTS = 1_024
        private const val MAX_UNANNOUNCED = 1_024
        private const val LOG_EVERY = 100L

        /** §4.2 */
        const val HANDSHAKE_TIMEOUT_MS = 20_000L
        const val FALLBACK_MS = 5_000L

        /** ADR-030: message 1 again this long after the first time. */
        val MESSAGE_1_REPEATS_MS = listOf(3_000L, 6_000L, 12_000L)

        /** A repeated message 1 is answered at most this often: the peer repeats after 3 s, a replay may come faster. */
        const val MESSAGE_2_SPACING_MS = 2_000L

        /** ADR-030: the wait before the first repeat of message 3; each next one is twice as long. */
        const val MESSAGE_3_MS = 1_000L

        /** Handshakes of one peer that may wait for message 3 at the same time. */
        const val MAX_RESPONDING = 4

        /**
         * Peers without a link that the user never wrote to, with a session or a handshake that waits. When full, only
         * idle ones make room: a stranger never takes a session from another one.
         */
        const val MAX_STRANGERS = 256

        /** A session with a peer that the directory does not show as reachable ends after this: three slow announces. */
        const val UNREPORTED_MS = 3 * PowerProfile.SLOWEST_ANNOUNCE_INTERVAL_MS

        /** A peer heard this lately has our session (the end-to-end ack timeout is as long). */
        const val HEARD_LATELY_MS = 30_000L

        /** The next handshake beside a session in doubt. */
        const val DOUBT_SPACING_MS = 60_000L

        /** Above this, the capabilities of peers without a session are forgotten; the next handshake brings them back. */
        private const val MAX_CAPABILITIES = 1_024
        const val PREVIOUS_KEYS_MS = 60_000L

        /** How long keys whose message 3 was never confirmed may still open (review 3.5 finding 10). */
        const val LATE_KEYS_MS = 60_000L

        /** Late keys of all peers together; one slot per peer besides (review 3.5 finding 11). */
        const val MAX_LATE_KEYS = 64

        /** LINK_BIND without a hop ack goes again. More tries than a link lives without one. */
        const val BIND_AGAIN_MS = 5_000L
        const val BIND_TRIES = 4
        const val REKEY_MESSAGES = 1L shl 20
        const val REKEY_AFTER_MS = 24 * 60 * 60_000L

        /** Failed → None after 5, 15, 60 s. */
        fun retryMs(failures: Int): Long = when (failures) {
            0, 1 -> 5_000L
            2 -> 15_000L
            else -> 60_000L
        }
    }
}
