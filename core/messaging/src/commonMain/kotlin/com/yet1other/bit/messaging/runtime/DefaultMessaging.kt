package com.yet1other.bit.messaging.runtime

import com.yet1other.bit.common.Log
import com.yet1other.bit.common.state.MonotonicClock
import com.yet1other.bit.common.state.RandomBytes
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.database.chat.ChatDao
import com.yet1other.bit.database.chat.ProvenPeer
import com.yet1other.bit.database.identity.IdentityDao
import com.yet1other.bit.database.message.MessageDao
import com.yet1other.bit.database.message.MessageStatus
import com.yet1other.bit.database.message.NewOutgoing
import com.yet1other.bit.database.setting.SettingDao
import com.yet1other.bit.database.message.DeleteResult
import com.yet1other.bit.database.message.OwnDelete
import com.yet1other.bit.database.message.OwnReactions
import com.yet1other.bit.database.message.OwnReactionsResult
import com.yet1other.bit.domain.chat.MessageText
import com.yet1other.bit.mesh.MeshCounters
import com.yet1other.bit.mesh.MeshRouter
import com.yet1other.bit.mesh.MeshRouterFactory
import com.yet1other.bit.mesh.PeerDirectory
import com.yet1other.bit.mesh.Reachability
import com.yet1other.bit.mesh.isReachable
import com.yet1other.bit.messaging.LiveStream
import com.yet1other.bit.messaging.MeshRuntime
import com.yet1other.bit.messaging.MessageId
import com.yet1other.bit.messaging.Messaging
import com.yet1other.bit.messaging.RuntimeMode
import com.yet1other.bit.messaging.DeleteMessagesResult
import com.yet1other.bit.messaging.SendTextResult
import com.yet1other.bit.messaging.SetReactionsResult
import com.yet1other.bit.messaging.delivery.DeliveryEngine
import com.yet1other.bit.messaging.delivery.DeliveryEvent
import com.yet1other.bit.messaging.delivery.RestoredEntry
import com.yet1other.bit.messaging.inbox.Inbox
import com.yet1other.bit.messaging.inner.InnerPayload
import com.yet1other.bit.messaging.inbox.InboxCounters
import com.yet1other.bit.messaging.live.AnnounceSchedule
import com.yet1other.bit.messaging.live.AnnounceSequence
import com.yet1other.bit.messaging.live.KnownPeers
import com.yet1other.bit.messaging.live.LiveFeed
import com.yet1other.bit.protocol.IdentityPacketSigner
import com.yet1other.bit.protocol.IdentityPacketVerifier
import com.yet1other.bit.protocol.LinkPeerDirectory
import com.yet1other.bit.protocol.PinningAnnounceGate
import com.yet1other.bit.protocol.PeerCapabilities
import com.yet1other.bit.protocol.SessionCounters
import com.yet1other.bit.protocol.SessionLayer
import com.yet1other.bit.protocol.SessionLayerFactory
import com.yet1other.bit.transport.LinkId
import com.yet1other.bit.transport.LinkManager
import com.yet1other.bit.transport.LinkManagerFactory
import com.yet1other.bit.transport.PeerId
import com.yet1other.bit.vault.IdentityKeys
import com.yet1other.bit.vault.KeyVault
import com.yet1other.bit.vault.KeyVaultResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** A snapshot of the counters for logs and the device tests (no identifiers, architecture §9.2). */
data class Diagnostics(
    val mesh: MeshCounters = MeshCounters(),
    val sessions: SessionCounters = SessionCounters(),
    val inbox: InboxCounters = InboxCounters(),
    val linkUnexpectedEvents: Long = 0,
    val deliveryUnexpectedEvents: Long = 0,
    val requeuedOnLinkDrop: Long = 0,
    val hopAckTimeouts: Long = 0,
    /**
     * ADR-031 item 3 (data for N of check C, M3): hop-ack timeouts on a link from which no hop ack has arrived.
     * [noHopAckTimeoutsOpen]: the highest count among the links not yet ended; [noHopAckTimeoutsMax]: the highest
     * of any link since the start; [noHopAckLinksEnded]: links that ended with at least one and no hop ack.
     */
    val noHopAckTimeoutsOpen: Long = 0,
    val noHopAckTimeoutsMax: Long = 0,
    val noHopAckLinksEnded: Long = 0,
    /**
     * Hop-ack timeouts in a row since a link's last hop ack (a link that worked and then stopped): the highest among
     * the links not yet ended, and the highest since the start.
     */
    val hopAckTimeoutsInARowOpen: Long = 0,
    val hopAckTimeoutsInARowMax: Long = 0,
    /** Write to hop ack, every hop-acked packet: the maximum (ms) and counts under 1 s, 1-5 s, 5-10 s, 10 s and over. */
    val hopAckLatencyMaxMs: Long = 0,
    val hopAckLatencyUnder1s: Long = 0,
    val hopAckLatency1to5s: Long = 0,
    val hopAckLatency5to10s: Long = 0,
    val hopAckLatencyOver10s: Long = 0,
    /** Hop-acked or waiting packets the buckets miss (an evicted write time, or a hop ack collected before its write). */
    val hopAckLatencyUnmeasured: Long = 0,
    val openDeliveries: Int = 0,
    /** Live texts dropped because the app's collector was too far behind ([LiveStream.events]). */
    val liveTextsDropped: Long = 0,
    /** Announces not sent because their sequence could not be stored or none is left: nobody sees us join. */
    val announcesFailed: Long = 0,
    val timeline: List<Timeline.Entry> = emptyList(),
)

/**
 * The runtime: opens the vault and the `identity` row (both written by onboarding, ADR-005), then builds the
 * stack of one run — link manager, mesh router, Noise sessions, delivery engine, inbox — each owner on its own
 * single-threaded dispatcher (architecture §7.1). A peer whose session is Established gets its `peer` row and
 * private chat (ADR-029); Established peers are the reachable ones. The Live area ([live]) runs on the same router.
 * [stop] ends that stack, session keys included, and a later [start] builds a new one; only the link manager stays.
 */
class DefaultMessaging(
    private val vault: KeyVault,
    private val identities: IdentityDao,
    private val chats: ChatDao,
    private val messages: MessageDao,
    private val settings: SettingDao,
    private val linkManagers: LinkManagerFactory,
    private val routers: MeshRouterFactory,
    private val sessions: SessionLayerFactory,
    private val clock: MonotonicClock,
    private val wall: WallClock,
    private val random: RandomBytes,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val ownerDispatcher: () -> CoroutineDispatcher = { Dispatchers.Default.limitedParallelism(1) },
    /** Who can be reached. From the links alone until the mesh has its directory (M3 step 3.4). */
    private val directories: (MeshRouter, CoroutineScope) -> PeerDirectory = { mesh, owner ->
        LinkPeerDirectory(mesh.neighborLinks, owner)
    },
) : Messaging, MeshRuntime {

    private class Stack(
        val self: PeerId,
        val links: LinkManager,
        val mesh: MeshRouter,
        val session: SessionLayer,
        val delivery: DeliveryEngine,
        val inbox: Inbox,
        val announces: AnnounceSchedule,
    )

    private sealed interface Command {
        data object Start : Command
        class Stop(val done: CompletableDeferred<Unit>) : Command
    }

    /** What one start made; a stop cancels it. [delivery] ends after the rest, so the Outbox gets the last state. */
    private class Run(process: CoroutineScope) {
        val job = SupervisorJob(process.coroutineContext[Job])
        val delivery = SupervisorJob(process.coroutineContext[Job])
        val scope = CoroutineScope(process.coroutineContext + job)
        var startup: Job? = null

        @kotlin.concurrent.Volatile var linksStarted = false
    }

    /**
     * The link manager, made once and kept over every run: only it knows whether Bluetooth is on (the radio says so
     * only on a change), and while stopped it still hangs up a phone that connects late. It holds no keys. The identity
     * cannot change under it: a wipe makes a new graph.
     */
    private class Radio(val links: LinkManager, val owner: CoroutineDispatcher)

    private val mutableMode = MutableStateFlow(RuntimeMode.Stopped)
    private val mutableNearby = MutableStateFlow<Set<PeerId>>(emptySet())

    /** Peers with a session, near or over hops: a message to one of them goes out now. */
    private val reachable = MutableStateFlow<Set<PeerId>>(emptySet())
    private val timeline = Timeline(clock)
    private val known = KnownPeers(chats)
    private val liveFeed = LiveFeed()

    /** One stream for the process: collect it before [start]. */
    val live: LiveStream get() = liveFeed

    @kotlin.concurrent.Volatile private var stack: Stack? = null

    @kotlin.concurrent.Volatile private var radio: Radio? = null

    /** Used only by the coroutine that handles [commands]. */
    private var run: Run? = null

    /** In the order of the calls: the last one wins. */
    private val commands = Channel<Command>(Channel.UNLIMITED)

    init {
        scope.launch { for (command in commands) handle(command) }
    }

    override val mode: StateFlow<RuntimeMode> = mutableMode.asStateFlow()
    override val nearby: StateFlow<Set<PeerId>> = mutableNearby.asStateFlow()

    private val mutableTyping = MutableStateFlow<Set<PeerId>>(emptySet())
    override val typing: StateFlow<Set<PeerId>> = mutableTyping.asStateFlow()

    /** The last TYPING sent to each peer: whether it was a start, and when (monotonic ms). */
    private val typingSent = HashMap<PeerId, Pair<Boolean, Long>>()
    private val typingLock = Mutex()

    /** A new text reads the stack and is stored in one step, so the end of a run sees it or it sees the end of the run. */
    private val sendLock = Mutex()

    /** The local PeerId once the runtime runs (debug tools only). */
    val self: PeerId? get() = stack?.self

    /** Debug tools: marks the start of a device-test disruption in the timeline. */
    fun debugMark() = timeline.record(Timeline.Phase.Mark)

    /** Debug tools: drops every link at the radio (the device-test link drop). */
    fun debugDropLinks() {
        stack?.links?.disconnectAll()
    }

    /**
     * Debug tools (ADR-031 item 1, the forced V2 D6 case): passes to `LinkManager.debugForceStuckReopen`. Does nothing
     * before the runtime runs. It stays as set over a stop and a start; a new process starts with it off.
     */
    fun debugForceStuckReopen(enabled: Boolean) {
        stack?.links?.debugForceStuckReopen(enabled)
    }

    fun diagnostics(): Diagnostics {
        val s = stack ?: return Diagnostics()
        val delivery = s.delivery.state.value
        return Diagnostics(
            mesh = s.mesh.counters.value,
            sessions = s.session.counters.value,
            inbox = s.inbox.counters.value,
            linkUnexpectedEvents = s.links.state.value.unexpectedEvents,
            deliveryUnexpectedEvents = delivery.unexpectedEvents,
            requeuedOnLinkDrop = delivery.requeuedOnLinkDrop,
            hopAckTimeouts = delivery.hopAckTimeouts,
            noHopAckTimeoutsOpen = delivery.linkAcks.openMaxTimeoutsWithoutHopAck,
            noHopAckTimeoutsMax = delivery.linkAcks.maxTimeoutsWithoutHopAck,
            noHopAckLinksEnded = delivery.linkAcks.linksEndedWithoutHopAck,
            hopAckTimeoutsInARowOpen = delivery.linkAcks.openMaxTimeoutsInARow,
            hopAckTimeoutsInARowMax = delivery.linkAcks.maxTimeoutsInARow,
            hopAckLatencyMaxMs = delivery.hopAckLatency.maxMs,
            hopAckLatencyUnder1s = delivery.hopAckLatency.under1s,
            hopAckLatency1to5s = delivery.hopAckLatency.from1to5s,
            hopAckLatency5to10s = delivery.hopAckLatency.from5to10s,
            hopAckLatencyOver10s = delivery.hopAckLatency.over10s,
            hopAckLatencyUnmeasured = delivery.hopAckLatency.unmeasured,
            openDeliveries = delivery.entries.size,
            liveTextsDropped = liveFeed.textsDropped,
            announcesFailed = s.announces.failed,
            timeline = timeline.snapshot(),
        )
    }

    override fun start() {
        commands.trySend(Command.Start)
    }

    override suspend fun stop() {
        val done = CompletableDeferred<Unit>()
        commands.trySend(Command.Stop(done))
        done.await()
    }

    /** Never waits for a startup, so a stop can end it. */
    private suspend fun handle(command: Command) {
        val from = mutableMode.value
        when (command) {
            Command.Start -> {
                if (from != RuntimeMode.Stopped && from != RuntimeMode.NoIdentity) return
                run?.let { close(it) }
                Log.i(TAG, "starting")
                mutableMode.value = RuntimeMode.Starting
                val next = Run(scope).also { run = it }
                next.startup = next.scope.launch {
                    val keys = openIdentity() ?: return@launch
                    build(keys, next)
                    mutableMode.value = RuntimeMode.Foreground
                }
            }
            is Command.Stop -> {
                run?.let {
                    Log.i(TAG, "stopping")
                    close(it)
                    run = null
                    mutableMode.value = RuntimeMode.Stopped
                    Log.i(TAG, "stopped")
                }
                command.done.complete(Unit)
            }
        }
    }

    private suspend fun openIdentity(): IdentityKeys? {
        val row = identities.exists()
        return when (val result = vault.identity()) {
            is KeyVaultResult.Present -> if (row) {
                result.value
            } else {
                mutableMode.value = RuntimeMode.NoIdentity // keys made, onboarding not finished
                null
            }
            KeyVaultResult.Absent -> {
                // The database knows an identity the vault lost: never create a new one silently (ADR-005).
                if (row) fail("identity row without keys") else mutableMode.value = RuntimeMode.NoIdentity
                null
            }
            KeyVaultResult.Unavailable -> {
                mutableMode.value = RuntimeMode.Locked
                null
            }
            is KeyVaultResult.Failed -> {
                fail(result.cause)
                null
            }
        }
    }

    private suspend fun build(keys: IdentityKeys, run: Run) {
        val scope = run.scope
        val self = PeerId.of(keys.peerId)
        val radio = radio ?: ownerDispatcher().let { owner ->
            Radio(linkManagers.create(self, CoroutineScope(this.scope.coroutineContext + owner)), owner).also { radio = it }
        }
        val links = radio.links
        val gate = PinningAnnounceGate(known = known::contains)
        // The router needs a scope that runs one coroutine at a time: its state is plain maps (MeshRouterFactory).
        val mesh = routers.createSigned(
            IdentityPacketSigner(keys),
            IdentityPacketVerifier,
            gate,
            links,
            CoroutineScope(scope.coroutineContext + ownerDispatcher()),
        )
        val directory = directories(mesh, CoroutineScope(scope.coroutineContext + ownerDispatcher()))
        val session = sessions.create(
            keys, mesh, CoroutineScope(scope.coroutineContext + ownerDispatcher()), directory, known::contains,
        )
        gate.attach(session)
        val deliveryScope = CoroutineScope(scope.coroutineContext + run.delivery + ownerDispatcher())
        val delivery = DeliveryEngine(deliveryScope, session, messages, clock, wall) { timeline.record(Timeline.Phase.Resend) }
        val inbox = Inbox(
            CoroutineScope(scope.coroutineContext + ownerDispatcher()),
            session,
            chats,
            messages,
            wall,
            readyLinks = { links.links.value.keys },
            toDelivery = delivery::offer,
        )
        // Visible before the Outbox is read: a message sent from now on is offered to the engine directly;
        // one that is also in the snapshot is skipped by the reducer.
        val announces = AnnounceSchedule(keys, mesh, links.links, identities.nickname(), AnnounceSequence(settings, wall))
        stack = Stack(self, links, mesh, session, delivery, inbox, announces)
        messages.purgeDeleted(beforeMs = wall.nowEpochMs() - DELETED_KEPT_MS)

        val open = messages.openOutbox().map { row ->
            RestoredEntry(
                MessageId.of(row.message_id),
                PeerId.of(row.recipient),
                sent = row.state == "IN_FLIGHT" && row.status == MessageStatus.SENT,
            )
        }
        delivery.offer(DeliveryEvent.Restored(open))

        scope.launch {
            session.peers.collect { peer ->
                delivery.offer(DeliveryEvent.SessionEstablished(peer.peer, peer.epoch))
                // A new session may replace one in place (the peer never left the reachable set): the acks it is
                // owed may have been lost with the old one, so they go out again now.
                inbox.sessionEstablished(peer.peer, peer.epoch)
                chats.recordPeer(
                    ProvenPeer(peer.peer.toBytes(), peer.fingerprint, peer.noiseKey, peer.signingKey),
                    wall.nowEpochMs(),
                )
            }
        }
        scope.launch {
            var before = emptySet<PeerId>()
            session.established.collect { now ->
                for (peer in now - before) {
                    timeline.record(Timeline.Phase.SessionUp)
                    inbox.peerReachable(peer)
                }
                repeat((before - now).size) { timeline.record(Timeline.Phase.SessionDown) }
                // A peer that comes back is told a typing start again at once.
                typingLock.withLock { (before - now).forEach(typingSent::remove) }
                before = now
            }
        }
        // Delivery's "reachable" comes from the directory (3.6): a peer it shows over relays has a path before its
        // session, and the transmit starts the handshake (ADR-030 amendment 2). An Established session counts too
        // unless the directory says out of range: until the mesh has its directory (3.4) a peer over relays is not
        // named, and the session layer keeps it for as long as it is heard.
        scope.launch {
            combine(session.established, directory.reachability) { established, all ->
                val relays = all.mapNotNull { (peer, how) -> (how as? Reachability.ViaHops)?.let { peer to it.relays } }.toMap()
                // Out of range is no path at all (Ruslan, 2026-12-15), also while the session layer keeps the session.
                (established.filterTo(HashSet()) { all[it] !is Reachability.OutOfRange } + all.filterValues { it.isReachable }.keys) to relays
            }.collect { (now, relays) ->
                reachable.value = now
                delivery.offer(DeliveryEvent.Reachable(now, relays))
            }
        }
        // A session alone does not prove that the peer is near: it can be made over relays.
        scope.launch { combine(session.established, mesh.neighbors) { all, near -> all intersect near }.collect { mutableNearby.value = it } }
        scope.launch { combine(inbox.typing, mutableNearby) { typing, near -> typing intersect near }.collect { mutableTyping.value = it } }
        scope.launch {
            mesh.hopAcks.collect {
                delivery.offer(DeliveryEvent.HopAcked(it.packetIds, it.epoch, it.link, clock.nowMs()))
                inbox.onHopAck(it.packetIds, it.epoch)
            }
        }
        // The write and hop-ack times are read here, when each flow is collected: a few ms after the event. The two
        // flows are collected by separate coroutines, so a HopAcked can reach the delivery engine before its Written.
        // Delivery handles that order; the latency counts such a packet as unmeasured (HopAckLatency.ackedEarly).
        scope.launch { mesh.written.collect { delivery.offer(DeliveryEvent.Written(it, clock.nowMs())) } }
        scope.launch {
            var before = emptySet<LinkId>()
            links.links.collect { ready ->
                val now = ready.keys
                for (gone in before - now) {
                    timeline.record(Timeline.Phase.LinkDown)
                    delivery.offer(DeliveryEvent.LinkDropped(gone))
                }
                // A DELIVERY_ACK written to a gone link may be lost with it while the session stays (a closed
                // duplicate link): the acks it carried go out again now, not after the sender's 30 s timeout. On
                // every emission, so a link that came and went between two samples is caught too.
                inbox.linksChanged()
                // The wake-up of attempts whose last link went (3.6): links are left, or a new one came.
                if (now != before && now.isNotEmpty()) delivery.offer(DeliveryEvent.RouteChanged)
                repeat((now - before).size) { timeline.record(Timeline.Phase.LinkUp) }
                before = now
            }
        }
        // Replayed (last 64), so the steps of a link that comes up before this collector runs are kept; those of
        // earlier runs are in the timeline already.
        val startedAt = clock.nowMs()
        scope.launch { links.linkUps.filter { it.atMs >= startedAt }.collect(timeline::record) }
        liveFeed.start(scope, ownerDispatcher(), mesh, links.links, process = this.scope)
        announces.start(CoroutineScope(scope.coroutineContext + ownerDispatcher()))
        scope.launch { known.load() }
        run.linksStarted = true
        links.start()
    }

    private suspend fun close(run: Run) {
        // From here on a new message only goes to the Outbox.
        val stack = stack
        this.stack = null
        run.startup?.cancelAndJoin()
        // The stack runs on meanwhile, so acks that still come in count.
        if (run.linksStarted) radio?.close()
        run.job.cancelAndJoin()
        // [stack] was read before the startup ended; it may have set it since.
        (this.stack ?: stack)?.let {
            withTimeoutOrNull(OUTBOX_MS) { it.delivery.finish() }
            run.delivery.cancelAndJoin()
            it.session.close()
            this.stack = null
            // A text stored as Sending at the last moment, or a status that finish() had no time to write. Nothing sends now.
            sendLock.withLock {
                messages.openOutbox().filter { row -> row.status == MessageStatus.SENDING }
                    .forEach { row -> messages.markPending(row.message_id, MessageStatus.QUEUED) }
            }
        }
        run.delivery.cancel()
        this.stack = null
        liveFeed.stop()
        mutableNearby.value = emptySet()
        mutableTyping.value = emptySet()
        reachable.value = emptySet()
        typingLock.withLock { typingSent.clear() }
    }

    private suspend fun Radio.close() = withContext(owner) {
        // On the owner's own thread: the state is published just before its effects (stop scan, hang up) run, so a
        // waiter elsewhere could return between the two.
        links.stop()
        val closed = withTimeoutOrNull(LINKS_MS) { links.state.first { !it.running && it.links.isEmpty() } }
        if (closed == null) Log.w(TAG, "links still closing after $LINKS_MS ms")
    }

    override suspend fun sendText(chatId: Long, text: String, replyTo: MessageId?): SendTextResult {
        val body = MessageText.normalize(text) ?: return SendTextResult.Invalid
        val peerBytes = chats.peerOf(chatId) ?: return SendTextResult.NoSuchChat
        val peer = PeerId.of(peerBytes)
        val id = MessageId.of(random.next(MessageId.SIZE))
        val now = wall.nowEpochMs()
        sendLock.withLock {
            val path = stack != null && peer in reachable.value
            messages.insertOutgoing(
                NewOutgoing(
                    messageId = id.toBytes(),
                    chatId = chatId,
                    recipient = peerBytes,
                    body = body,
                    nowMs = now,
                    expiresAtMs = now + OUTBOX_PERIOD_MS,
                    status = if (path) MessageStatus.SENDING else MessageStatus.QUEUED,
                    replyTo = replyTo?.toBytes(),
                ),
            )
            known.sentTo(peer)
            // Read again: a runtime that started since has either this stack already or the row in its Outbox.
            stack?.delivery?.offer(DeliveryEvent.Enqueued(id, peer))
        }
        // The message ends the indicator at the peer, so no stop is sent for it, and the next keystroke starts anew.
        typingLock.withLock { if (typingSent[peer]?.first == true) typingSent.remove(peer) }
        return SendTextResult.Committed(id)
    }

    override suspend fun setReactions(target: MessageId, emoji: List<String>): SetReactionsResult {
        val valid = runCatching { InnerPayload.Reactions(target, target, 0, emoji) }.isSuccess
        if (!valid) return SetReactionsResult.Invalid
        val eventId = MessageId.of(random.next(MessageId.SIZE))
        val now = wall.nowEpochMs()
        val result = messages.setOwnReactions(
            OwnReactions(eventId.toBytes(), target.toBytes(), emoji, now, expiresAtMs = now + OUTBOX_PERIOD_MS),
        ) { version -> InnerPayload.encode(InnerPayload.Reactions(eventId, target, version, emoji)) }
        return when (result) {
            is OwnReactionsResult.Committed -> {
                val delivery = stack?.delivery
                result.replaced?.let { delivery?.offer(DeliveryEvent.Cancelled(listOf(MessageId.of(it)))) }
                delivery?.offer(DeliveryEvent.Enqueued(eventId, PeerId.of(result.recipient)))
                SetReactionsResult.Committed(eventId)
            }
            OwnReactionsResult.Unchanged -> SetReactionsResult.Unchanged
            OwnReactionsResult.NoSuchMessage -> SetReactionsResult.NoSuchMessage
        }
    }

    override suspend fun deleteMessages(ids: List<MessageId>, forEveryone: Boolean): DeleteMessagesResult {
        val now = wall.nowEpochMs()
        val targets = ids.distinct().map(MessageId::toBytes)
        val result = if (forEveryone) {
            messages.deleteForEveryone(
                OwnDelete(targets, now, expiresAtMs = now + OUTBOX_PERIOD_MS) { random.next(MessageId.SIZE) },
            ) { event, chunk -> InnerPayload.encode(InnerPayload.Delete(MessageId.of(event), chunk.map(MessageId::of))) }
        } else {
            messages.deleteOnThisPhone(targets, now)
        }
        return when (result) {
            is DeleteResult.Committed -> {
                val delivery = stack?.delivery
                if (result.cancelled.isNotEmpty()) delivery?.offer(DeliveryEvent.Cancelled(result.cancelled.map(MessageId::of)))
                result.recipient?.let { to -> result.events.forEach { delivery?.offer(DeliveryEvent.Enqueued(MessageId.of(it), PeerId.of(to))) } }
                DeleteMessagesResult.Committed(result.deleted)
            }
            DeleteResult.NotOwn -> DeleteMessagesResult.NotOwn
        }
    }

    override suspend fun setTyping(chatId: Long, typing: Boolean) {
        val running = stack ?: return
        val peer = chats.peerOf(chatId)?.let(PeerId::of) ?: return
        // Typing is never sent over a relay: only to a peer with a Ready link of its own, and only if it says it reads it.
        if (peer !in running.mesh.neighbors.value || peer !in nearby.value) return
        if (running.session.capabilities.value[peer]?.has(PeerCapabilities.TYPING) != true) return
        val now = clock.nowMs()
        typingLock.withLock {
            val last = typingSent[peer]
            // The peer dropped a start this old already: a stop would only cost a packet.
            if (!typing && last?.first == true && now - last.second >= PEER_TYPING_TIMEOUT_MS) {
                typingSent.remove(peer)
                return
            }
            val skip = if (typing) last?.first == true && now - last.second < TYPING_REFRESH_MS else last?.first != true
            if (skip) return
            typingSent[peer] = typing to now
        }
        // Fire and forget: a lost one is renewed or times out at the peer.
        running.session.send(peer, InnerPayload.encode(InnerPayload.Typing(typing)))
    }

    override suspend fun markChatRead(chatId: Long) {
        // Stored even before the runtime runs: an owed mark goes at the peer's next session.
        val peer = messages.markChatRead(chatId) ?: return
        stack?.inbox?.readMarked(PeerId.of(peer))
    }

    override suspend fun chatWith(peer: PeerId): Long = chats.ensurePrivateChat(peer.toBytes(), wall.nowEpochMs())

    private fun fail(reason: String) {
        Log.e(TAG, "runtime failed: $reason")
        mutableMode.value = RuntimeMode.Failed
    }

    private companion object {
        const val TAG = "Runtime"

        /** [stop] takes 2.3 s at most, and what the database needs: this for the links, which hang up after 2 s at most ... */
        const val LINKS_MS = 2_100L

        /** ... and this for the last status writes. */
        const val OUTBOX_MS = 200L

        /** A start goes again after this long while typing goes on; the peer's timeout is 15 s. */
        const val TYPING_REFRESH_MS = 10_000L

        /** How long the peer shows a start without a renewal (the Inbox's typing timeout). */
        const val PEER_TYPING_TIMEOUT_MS = 15_000L

        /** ADR-025 default (72 h). Not enforced before M4. */
        const val OUTBOX_PERIOD_MS = 72 * 60 * 60_000L

        /** A deleted message is remembered for the Outbox period and a day more: no resend of it outlives that. */
        const val DELETED_KEPT_MS = OUTBOX_PERIOD_MS + 24 * 60 * 60_000L
    }
}
