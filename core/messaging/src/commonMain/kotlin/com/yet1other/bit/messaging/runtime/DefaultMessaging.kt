package com.yet1other.bit.messaging.runtime

import com.yet1other.bit.common.Log
import com.yet1other.bit.common.state.MonotonicClock
import com.yet1other.bit.common.state.RandomBytes
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.crypto.Sha256
import com.yet1other.bit.database.block.BlockDao
import com.yet1other.bit.database.block.PeerBlocked
import com.yet1other.bit.database.failure.UntilStored
import com.yet1other.bit.database.failure.databaseCall
import com.yet1other.bit.database.failure.databaseCallUntilDone
import com.yet1other.bit.database.failure.databasePauseMs
import com.yet1other.bit.database.chat.ChatDao
import com.yet1other.bit.database.chat.ProvenPeer
import com.yet1other.bit.database.file.FileDao
import com.yet1other.bit.database.identity.IdentityDao
import com.yet1other.bit.database.message.MessageDao
import com.yet1other.bit.database.message.MessageStatus
import com.yet1other.bit.database.message.AlbumPlace
import com.yet1other.bit.database.message.NewMedia
import com.yet1other.bit.database.message.NewOwnPhoto
import com.yet1other.bit.database.message.NewOutgoing
import com.yet1other.bit.database.message.NewPart
import com.yet1other.bit.database.message.NewPhoto
import com.yet1other.bit.database.peer.PeerDao
import com.yet1other.bit.database.setting.SettingDao
import com.yet1other.bit.database.message.DeleteResult
import com.yet1other.bit.database.message.OwnDelete
import com.yet1other.bit.database.message.OwnEdit
import com.yet1other.bit.database.message.OwnEditResult
import com.yet1other.bit.database.message.SentAgain
import com.yet1other.bit.database.message.OwnReactions
import com.yet1other.bit.database.message.OwnReactionsResult
import com.yet1other.bit.domain.audio.VoiceCodec
import com.yet1other.bit.domain.chat.ChatMessage
import com.yet1other.bit.domain.chat.MessageText
import com.yet1other.bit.domain.outbox.OutboxTimeLimit
import com.yet1other.bit.domain.outbox.SendAgainLimit
import com.yet1other.bit.domain.outbox.SendAgainResult
import com.yet1other.bit.domain.outbox.canSendAgain
import com.yet1other.bit.domain.photo.Photo
import com.yet1other.bit.media.file.FileStore
import com.yet1other.bit.messaging.SendPhotosResult
import com.yet1other.bit.messaging.photo.PhotoContent
import com.yet1other.bit.mesh.MeshCounters
import com.yet1other.bit.mesh.MeshPeerDirectory
import com.yet1other.bit.mesh.MeshRouter
import com.yet1other.bit.mesh.MeshRouterFactory
import com.yet1other.bit.mesh.PeerDirectory
import com.yet1other.bit.mesh.Reachability
import com.yet1other.bit.mesh.isReachable
import com.yet1other.bit.messaging.DeliveryProgress
import com.yet1other.bit.messaging.LiveStream
import com.yet1other.bit.messaging.MeshRuntime
import com.yet1other.bit.messaging.MessageId
import com.yet1other.bit.messaging.Messaging
import com.yet1other.bit.messaging.OutboxControl
import com.yet1other.bit.messaging.PeerBlocks
import com.yet1other.bit.messaging.RuntimeMode
import com.yet1other.bit.messaging.DeleteMessagesResult
import com.yet1other.bit.messaging.EditTextResult
import com.yet1other.bit.messaging.SendTextResult
import com.yet1other.bit.messaging.SendVoiceResult
import com.yet1other.bit.messaging.VoiceNote
import com.yet1other.bit.messaging.SetReactionsResult
import com.yet1other.bit.messaging.block.Blocks
import com.yet1other.bit.messaging.block.SessionPastBlocks
import com.yet1other.bit.messaging.delivery.DeliveryEngine
import com.yet1other.bit.messaging.delivery.DeliveryEvent
import com.yet1other.bit.messaging.delivery.RestoredEntry
import com.yet1other.bit.messaging.SendFileResult
import com.yet1other.bit.messaging.file.FileCleaner
import com.yet1other.bit.messaging.file.FileOffers
import com.yet1other.bit.messaging.file.FileProgress
import com.yet1other.bit.messaging.file.FileTransfer
import com.yet1other.bit.messaging.file.BulkFileTransfer
import com.yet1other.bit.messaging.file.TransferCounters
import com.yet1other.bit.messaging.inbox.Inbox
import com.yet1other.bit.messaging.inner.InnerPayload
import com.yet1other.bit.messaging.inbox.InboxCounters
import com.yet1other.bit.messaging.live.AnnounceSchedule
import com.yet1other.bit.messaging.live.AnnounceSequence
import com.yet1other.bit.messaging.live.KnownPeers
import com.yet1other.bit.messaging.live.LiveFeed
import com.yet1other.bit.messaging.voice.VoiceClock
import com.yet1other.bit.messaging.voice.VoiceParts
import com.yet1other.bit.messaging.peer.PeerWriter
import com.yet1other.bit.messaging.verify.Verifier
import com.yet1other.bit.messaging.Verification
import com.yet1other.bit.database.verify.VerifyDao
import com.yet1other.bit.protocol.IdentityPacketSigner
import com.yet1other.bit.protocol.IdentityPacketVerifier
import com.yet1other.bit.protocol.PinningAnnounceGate
import com.yet1other.bit.protocol.PeerCapabilities
import com.yet1other.bit.protocol.SessionCounters
import com.yet1other.bit.protocol.EstablishedPeer
import com.yet1other.bit.protocol.SessionLayer
import com.yet1other.bit.protocol.SessionLayerFactory
import com.yet1other.bit.transport.LinkId
import com.yet1other.bit.transport.LinkManager
import com.yet1other.bit.transport.LinkManagerFactory
import com.yet1other.bit.transport.PeerId
import com.yet1other.bit.vault.IdentityKeys
import com.yet1other.bit.vault.KeyVault
import com.yet1other.bit.vault.KeyVaultResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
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
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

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
    /** Announces not looked at for the `peer` rows, and writes to those that failed (ADR-055 §7). */
    val peerAnnouncesDropped: Long = 0,
    val peerWritesFailed: Long = 0,
    /** The chunks of files (ADR-049): what was dropped, and frames beyond what the neighbor was granted. */
    val files: TransferCounters = TransferCounters(),
    val bulkFramesOverCredit: Long = 0,
    /** Requests to verify from a neighbor over its share ([com.yet1other.bit.messaging.verify.VerifyReducer.MAX_QUESTIONS]). */
    val verifyRequestsLimited: Long = 0,
    val timeline: List<Timeline.Entry> = emptyList(),
)

/**
 * How long the id of a deleted message is remembered. A sender whose ack was lost can send the message again until it is
 * [SendAgainLimit] old, and that try can take [OutboxTimeLimit] more: with the id forgotten, the message would come back here as
 * a new one. The rest is for clocks that differ and for the purge, which runs only at a start.
 */
internal val DELETED_KEPT_MS = (SendAgainLimit + OutboxTimeLimit + 7.days).inWholeMilliseconds

/**
 * The runtime: opens the vault and the `identity` row (both written by onboarding, ADR-005), then builds the
 * stack of one run — link manager, mesh router, Noise sessions, delivery engine, inbox — each owner on its own
 * single-threaded dispatcher (architecture §7.1). A peer whose session is Established gets its `peer` row and
 * private chat (ADR-029), and [PeerWriter] keeps the nickname and the avatar in it; Established peers are the reachable ones. The Live area ([live]) runs on the same router.
 * [stop] ends that stack, session keys included, and a later [start] builds a new one; only the link manager stays.
 */
class DefaultMessaging(
    private val vault: KeyVault,
    private val identities: IdentityDao,
    private val chats: ChatDao,
    private val peers: PeerDao,
    private val messages: MessageDao,
    private val files: FileDao,
    blockRows: BlockDao,
    verifiedRows: VerifyDao,
    private val settings: SettingDao,
    private val linkManagers: LinkManagerFactory,
    private val routers: MeshRouterFactory,
    private val sessions: SessionLayerFactory,
    private val clock: MonotonicClock,
    private val wall: WallClock,
    private val random: RandomBytes,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val ownerDispatcher: () -> CoroutineDispatcher = { Dispatchers.Default.limitedParallelism(1) },
    /** Who can be reached; null = [MeshPeerDirectory]. A test can give its own. */
    private val directories: ((MeshRouter, CoroutineScope) -> PeerDirectory)? = null,
    /** Room for so many more bytes, 0 for one more part of a photo ([com.yet1other.bit.media.space.FreeSpace.isEnough]). */
    private val hasRoom: (bytes: Long) -> Boolean,
    private val fileStore: FileStore,
    /** What moves the chunks of files in each run; null = [BulkFileTransfer]. A test can give its own. */
    private val transfers: ((FileProgress) -> FileTransfer)? = null,
) : Messaging, OutboxControl, PeerBlocks, MeshRuntime, DeliveryProgress {

    private class Stack(
        val self: PeerId,
        val links: LinkManager,
        val mesh: MeshRouter,
        val session: SessionLayer,
        val delivery: DeliveryEngine,
        val inbox: Inbox,
        val announces: AnnounceSchedule,
        val peers: PeerWriter,
        /** The row and the chat of a peer: a session is told once, and without them nobody can write to the peer. */
        val proven: UntilStored<PeerId, Pair<ProvenPeer, Long>>,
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
    private val known = KnownPeers(chats, verifiedRows)
    private val blocks = Blocks(blockRows)

    /** One for the process: a wall clock that is set ahead between two runs must not fail what waits. */
    private val voiceClock = VoiceClock(wall, clock)
    private val verifier = Verifier(
        CoroutineScope(scope.coroutineContext + ownerDispatcher()), vault, verifiedRows, isBlocked = blocks::contains, onVerified = known::setVerified, clock, wall, random,
    )
    private val liveFeed = LiveFeed()

    /** One stream for the process: collect it before [start]. */
    val live: LiveStream get() = liveFeed

    /** One for the process, over every run. */
    val verification: Verification get() = verifier

    @kotlin.concurrent.Volatile private var stack: Stack? = null

    @kotlin.concurrent.Volatile private var radio: Radio? = null

    /** Used only by the coroutine that handles [commands]. */
    private var run: Run? = null

    /** In the order of the calls: the last one wins. Bound: a tap or a change of the settings makes one, and one that changes nothing is over at once. */
    private val commands = Channel<Command>(Channel.UNLIMITED)

    init {
        scope.launch { for (command in commands) handle(command) }
    }

    override val mode: StateFlow<RuntimeMode> = mutableMode.asStateFlow()
    override val nearby: StateFlow<Set<PeerId>> = mutableNearby.asStateFlow()
    override val connected: Set<PeerId> get() = stack?.let { it.mesh.neighbors.value + it.session.established.value }.orEmpty()

    private val mutableDelivering = MutableStateFlow(false)
    override val delivering: StateFlow<Boolean> = mutableDelivering.asStateFlow()

    private val mutableTyping = MutableStateFlow<Set<PeerId>>(emptySet())
    override val typing: StateFlow<Set<PeerId>> = mutableTyping.asStateFlow()

    /** The last TYPING sent to each peer: whether it was a start, and when (monotonic ms). */
    private val typingSent = HashMap<PeerId, Pair<Boolean, Long>>()
    private val typingLock = Mutex()

    /**
     * Around a transaction that makes, closes or opens Outbox entries, and its event to delivery: a send, the time limit, Send again, a
     * delete, an edit and a block. Else delivery could hear of them in the other order and drop an entry that waits again, or keep one that is closed.
     * A send also reads in it whether there is a run ([firstStatus]), so the end of a run either sees its row or is seen by it.
     */
    private val outboxLock = Mutex()

    private val mutableMovingFiles = MutableStateFlow<Set<MessageId>>(emptySet())
    override val movingFiles: StateFlow<Set<MessageId>> = mutableMovingFiles.asStateFlow()
    @kotlin.concurrent.Volatile private var chunks: BulkFileTransfer? = null
    private val offers = FileOffers(files, fileStore, hasRoom, wall, random, outboxLock) { events ->
        deliveryNow()?.let { delivery -> events.forEach { delivery.offerUntilTaken(it) } }
    }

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
            peerAnnouncesDropped = s.peers.dropped,
            peerWritesFailed = s.peers.failed,
            files = chunks?.counters ?: TransferCounters(),
            bulkFramesOverCredit = s.links.bulkFramesOverCredit,
            verifyRequestsLimited = verifier.limited,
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
                if (from != RuntimeMode.Stopped && from != RuntimeMode.NoIdentity && from != RuntimeMode.Locked) return
                run?.let { close(it) }
                Log.i(TAG, "starting")
                mutableMode.value = RuntimeMode.Starting
                val next = Run(scope).also { run = it }
                next.startup = next.scope.launch {
                    val keys = databaseCallUntilDone("open the identity") { openIdentity() } ?: return@launch
                    databaseCallUntilDone("read the blocked peers") { blocks.load() }
                    build(keys, next)
                    mutableMode.value = RuntimeMode.Foreground
                }
            }
            is Command.Stop -> try {
                run?.let {
                    Log.i(TAG, "stopping")
                    close(it)
                    run = null
                    mutableMode.value = RuntimeMode.Stopped
                    Log.i(TAG, "stopped")
                }
            } finally {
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
        val directoryScope = CoroutineScope(scope.coroutineContext + ownerDispatcher())
        val directory = directories?.invoke(mesh, directoryScope)
            ?: MeshPeerDirectory(mesh, directoryScope, clock, wall, known = known::contains)
        val sealed = sessions.create(
            keys, mesh, CoroutineScope(scope.coroutineContext + ownerDispatcher()), directory, known::contains,
            nonces = { links.links.value[it]?.nonces },
        )
        gate.attach(sealed)
        val session = SessionPastBlocks(sealed, blocks)
        val deliveryScope = CoroutineScope(scope.coroutineContext + run.delivery + ownerDispatcher())
        val delivery = DeliveryEngine(deliveryScope, session, messages, clock, wall, outboxLock) { timeline.record(Timeline.Phase.Resend) }
        val inbox = Inbox(
            CoroutineScope(scope.coroutineContext + ownerDispatcher()),
            session,
            chats,
            messages,
            wall,
            readyLinks = { links.links.value.keys },
            voiceNow = voiceClock::nowMs,
            applyRead = delivery::peerRead,
            hasRoom = { hasRoom(0) },
            isBlocked = blocks::contains,
            files = offers,
            verify = verifier::received,
            toDelivery = delivery::offer,
        )
        verifier.attach(session, scope)
        // Visible before the Outbox is read: a message sent from now on is offered to the engine directly;
        // one that is also in the snapshot is skipped by the reducer.
        val announces = AnnounceSchedule(keys, mesh, links.links, identities.own(), AnnounceSequence(settings, wall))
        val writer = PeerWriter(CoroutineScope(scope.coroutineContext + ownerDispatcher()), peers, clock, wall)
        val proven = UntilStored<PeerId, Pair<ProvenPeer, Long>>(scope, "store a proven peer") { _, (peer, seenAt) -> chats.recordPeer(peer, seenAt) }
        stack = Stack(self, links, mesh, session, delivery, inbox, announces, writer, proven)
        // Failed: the next start does it.
        databaseCall("purge the deleted ids") { messages.purgeDeleted(beforeMs = wall.nowEpochMs() - DELETED_KEPT_MS) }
        // Before the Outbox is read, so a message that expired while the app was closed is not sent again.
        expireOutbox(delivery)
        if (databaseCall("read the Outbox") { restoreOutbox(delivery) }.isFailure) {
            // The rest of the phone does not wait for it. Delivery skips an entry it already has.
            scope.launch {
                databaseCallUntilDone("read the Outbox") {
                    delay(databasePauseMs(0))
                    expireOutbox(delivery)
                    restoreOutbox(delivery)
                }
            }
        }
        scope.launch { delivery.state.collect { mutableDelivering.value = it.delivering } }

        scope.launch {
            session.peers.collect { peer ->
                delivery.offer(DeliveryEvent.SessionEstablished(peer.peer, peer.epoch))
                // A new session may replace one in place (the peer never left the reachable set): the acks it is
                // owed may have been lost with the old one, so they go out again now.
                inbox.sessionEstablished(peer.peer, peer.epoch)
                proven.put(peer)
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
        // unless the directory says out of range: until its first relayed announce a peer over relays is not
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
        // A session alone does not prove that the peer is near: it can be made over relays. Somebody blocked is not counted.
        scope.launch {
            combine(session.established, mesh.neighbors, blocks.peers) { all, near, blocked -> (all intersect near) - blocked }.collect { mutableNearby.value = it }
        }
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
        writer.start(mesh.broadcasts, mesh.neighbors)
        announces.start(CoroutineScope(scope.coroutineContext + ownerDispatcher()))
        scope.launch { FileCleaner(files, fileStore).run() }
        val transfer = transfers?.invoke(offers) ?: bulkTransfer(scope, links, mesh, session)
        scope.launch { transfer.moving.collect { mutableMovingFiles.value = it } }
        scope.launch { databaseCallUntilDone("read the files on their way") { offers.attach(transfer) } }
        scope.launch { databaseCallUntilDone("read the known peers") { known.load() } }
        scope.launch {
            while (true) {
                delay(VoiceParts.EXPIRY_CHECK_MS)
                expireOutbox(delivery)
            }
        }
        run.linksStarted = true
        links.start()
    }

    private suspend fun close(run: Run) {
        // From here on a new message only goes to the Outbox.
        var ended = stack
        stack = null
        run.startup?.cancelAndJoin()
        // The startup may have made it since.
        stack?.let { ended = it }
        stack = null
        // The stack runs on meanwhile, so acks that still come in count.
        if (run.linksStarted) radio?.close()
        run.job.cancelAndJoin()
        ended?.let { withTimeoutOrNull(OUTBOX_MS) { it.delivery.finish() } }
        // Also without a stack: the job lives until it is cancelled.
        run.delivery.cancelAndJoin()
        // Only then: a start after [RuntimeMode.Locked] closes a run without one, and must not wait for a send that holds the lock.
        ended?.let {
            it.session.close()
            putBackSending()
            offers.detach()
        }
        verifier.detach()
        chunks = null
        liveFeed.stop()
        mutableMovingFiles.value = emptySet()
        mutableDelivering.value = false
        mutableNearby.value = emptySet()
        mutableTyping.value = emptySet()
        reachable.value = emptySet()
        typingLock.withLock { typingSent.clear() }
    }

    /**
     * A message stored as Sending at the last moment, or a status that [DeliveryEngine.finish] had no time to write. Nothing sends now.
     * What the database refuses here the next start puts right.
     */
    private suspend fun putBackSending() {
        try {
            databaseCall("put back what was being sent") {
                outboxLock.withLock {
                    messages.openOutbox().filter { row -> row.status == MessageStatus.SENDING }
                        .forEach { row -> messages.markPending(row.message_id, MessageStatus.QUEUED) }
                }
            }
        } catch (_: CancellationException) {
            // A wipe sealed the database: there is nothing to put back, and the stop goes on.
            currentCoroutineContext().ensureActive()
        }
    }

    private suspend fun Radio.close() = withContext(owner) {
        // On the owner's own thread: the state is published just before its effects (stop scan, hang up) run, so a
        // waiter elsewhere could return between the two.
        // Asked again until it is so: "stopped" must not be said while the phone still scans and holds links.
        while (true) {
            links.stop()
            if (withTimeoutOrNull(LINKS_MS) { links.state.first { !it.running && it.links.isEmpty() } } != null) break
            Log.w(TAG, "links not closed after $LINKS_MS ms, asking again")
        }
    }

    private fun bulkTransfer(scope: CoroutineScope, links: LinkManager, mesh: MeshRouter, session: SessionLayer): FileTransfer {
        val transfer = BulkFileTransfer(CoroutineScope(scope.coroutineContext + ownerDispatcher()), links, offers, fileStore, hasRoom, clock)
        chunks = transfer
        transfer.start(
            combine(mesh.neighborLinks, session.established, session.capabilities, blocks.peers) { near, established, capabilities, blocked ->
                near.filterKeys { it in established && it !in blocked && capabilities[it]?.has(PeerCapabilities.FILE) == true }
            },
        )
        return transfer
    }

    /** Under [outboxLock]: a block between the read and the event would close entries that delivery then takes as open. */
    private suspend fun restoreOutbox(delivery: DeliveryEngine) = outboxLock.withLock {
        val open = messages.openOutbox().map { row ->
            RestoredEntry(
                MessageId.of(row.message_id),
                PeerId.of(row.recipient),
                sent = row.state == "IN_FLIGHT" && row.status == MessageStatus.SENT,
                part = row.is_part,
            )
        }
        delivery.offerUntilTaken(DeliveryEvent.Restored(open))
    }

    /**
     * Closes this phone's texts and voice notes past [OutboxTimeLimit] that are not delivered (delivery drops their open entries),
     * and peers' notes still missing parts (draft ADR-040 amendment 1), by [VoiceClock], so a clock set ahead fails none. A check the
     * database fails is logged and the next one, in [VoiceParts.EXPIRY_CHECK_MS], tries again: it neither stops the runtime at
     * its start nor ends the checks.
     */
    private suspend fun expireOutbox(delivery: DeliveryEngine) {
        // A message whose ack came while the database refused is delivered, not expired.
        delivery.writeKept()
        databaseCall("expire the Outbox") {
            val now = voiceClock.nowMs()
            outboxLock.withLock {
                val closed = messages.expireOwn(now)
                if (closed.isNotEmpty()) delivery.offer(DeliveryEvent.Cancelled(closed.map(MessageId::of)))
            }
            offers.check(now)
            val broken = messages.expirePeerMedia(receivedUpToMs = now - VoiceParts.PERIOD_MS)
            if (broken > 0) Log.i(TAG, "$broken incomplete voice notes past their wait")
        }
    }

    /**
     * Asked for only after the rows are written: [build] sets [stack] before it reads the Outbox, so either this is not null or
     * that read finds the rows. A stack read before the write can miss both, and the message would wait for the next start.
     */
    private fun deliveryNow(): DeliveryEngine? = stack?.delivery

    /** Of a new message to [peer]. Under [outboxLock]: a stop first takes [stack] away and then puts back, under the lock, what is Sending. */
    private fun firstStatus(peer: PeerId): String =
        if (stack != null && peer in reachable.value) MessageStatus.SENDING else MessageStatus.QUEUED

    override suspend fun block(peer: PeerId): Boolean {
        val own = self ?: (vault.identity() as? KeyVaultResult.Present)?.let { PeerId.of(it.value.peerId) } ?: return false
        if (peer == own) return false
        // A message whose ack came while the database refused is delivered, not cancelled.
        stack?.delivery?.writeKept()
        return withContext(NonCancellable) {
            outboxLock.withLock {
                val ends = databaseCall("block a peer") { blocks.block(peer, wall.nowEpochMs()) }.getOrElse { return@withContext false }
                if (ends.entries.isNotEmpty()) deliveryNow()?.offerUntilTaken(DeliveryEvent.Cancelled(ends.entries.map(MessageId::of)))
                offers.deletedLocked(ends.files.map(MessageId::of))
            }
            typingLock.withLock { typingSent.remove(peer) }
            verifier.blocked(peer)
            true
        }
    }

    override suspend fun unblock(peer: PeerId): Boolean = withContext(NonCancellable) {
        if (outboxLock.withLock { databaseCall("unblock a peer") { blocks.unblock(peer) }.isFailure }) return@withContext false
        // A session that began during the block made no chat, and it is not told again.
        stack?.let { on -> if (peer in on.session.established.value) on.session.establishedPeer(peer)?.let { on.proven.put(it) } }
        true
    }

    private suspend fun UntilStored<PeerId, Pair<ProvenPeer, Long>>.put(peer: EstablishedPeer) =
        put(peer.peer, ProvenPeer(peer.peer.toBytes(), peer.fingerprint, peer.noiseKey, peer.signingKey) to wall.nowEpochMs())

    /** The rows and the event of a [send], in its turn with a block: that finds either no row, or one that delivery knows. [blocked]: the peer is. */
    private suspend fun <T> sending(blocked: T, send: suspend () -> T): T = outboxLock.withLock {
        try {
            send()
        } catch (_: PeerBlocked) {
            blocked
        }
    }

    override suspend fun sendText(chatId: Long, text: String, replyTo: MessageId?): SendTextResult = sending(SendTextResult.Blocked) {
        sendTextLocked(chatId, text, replyTo)
    }

    private suspend fun sendTextLocked(chatId: Long, text: String, replyTo: MessageId?): SendTextResult {
        val body = MessageText.normalize(text) ?: return SendTextResult.Invalid
        val peerBytes = chats.peerOf(chatId) ?: return SendTextResult.NoSuchChat
        val peer = PeerId.of(peerBytes)
        val id = MessageId.of(random.next(MessageId.SIZE))
        val now = wall.nowEpochMs()
        messages.insertOutgoing(
            NewOutgoing(
                messageId = id.toBytes(),
                chatId = chatId,
                recipient = peerBytes,
                body = body,
                nowMs = now,
                expiresAtMs = now + OutboxTimeLimit.inWholeMilliseconds,
                status = firstStatus(peer),
                replyTo = replyTo?.toBytes(),
            ),
        )
        known.add(peer)
        deliveryNow()?.offer(DeliveryEvent.Enqueued(id, peer))
        // The message ends the indicator at the peer, so no stop is sent for it, and the next keystroke starts anew.
        typingLock.withLock { if (typingSent[peer]?.first == true) typingSent.remove(peer) }
        return SendTextResult.Committed(id)
    }

    override suspend fun sendVoice(chatId: Long, note: VoiceNote, replyTo: MessageId?): SendVoiceResult = sending(SendVoiceResult.Blocked) {
        sendVoiceLocked(chatId, note, replyTo)
    }

    private suspend fun sendVoiceLocked(chatId: Long, note: VoiceNote, replyTo: MessageId?): SendVoiceResult {
        val chunks = VoiceParts.split(note.frames) ?: return SendVoiceResult.Invalid
        val voice = runCatching { InnerPayload.Voice(VoiceCodec.OpusFrames.id, note.durationMs, note.waveform) }
            .getOrNull() ?: return SendVoiceResult.Invalid
        val peerBytes = chats.peerOf(chatId) ?: return SendVoiceResult.NoSuchChat
        val peer = PeerId.of(peerBytes)
        val id = MessageId.of(random.next(MessageId.SIZE))
        val parts = chunks.mapIndexed { index, data -> NewPart(index, random.next(MessageId.SIZE), data) }
        val sha256 = Sha256.hash(note.frames)
        val now = wall.nowEpochMs()
        messages.insertOutgoingMedia(
            NewOutgoing(
                messageId = id.toBytes(),
                chatId = chatId,
                recipient = peerBytes,
                body = "",
                nowMs = now,
                expiresAtMs = now + OutboxTimeLimit.inWholeMilliseconds,
                status = firstStatus(peer),
                replyTo = replyTo?.toBytes(),
            ),
            NewMedia(
                mime = InnerPayload.VOICE_MIME,
                size = note.frames.size,
                parts = parts.size,
                sha256 = sha256,
                codec = voice.codec,
                durationMs = voice.durationMs,
                waveform = ByteArray(voice.waveform.size) { voice.waveform[it].toByte() },
            ),
            parts,
            encodeMessage = { seq ->
                InnerPayload.encode(
                    InnerPayload.MediaMessage(id, seq, now, InnerPayload.VOICE_MIME, note.frames.size, parts.size, sha256, voice, replyTo),
                )
            },
            encodePart = { encodePart(id, it) },
        )
        known.add(peer)
        deliveryNow()?.let { delivery ->
            delivery.offer(DeliveryEvent.Enqueued(id, peer))
            parts.forEach { delivery.offer(DeliveryEvent.Enqueued(MessageId.of(it.partId), peer, part = true)) }
        }
        typingLock.withLock { if (typingSent[peer]?.first == true) typingSent.remove(peer) }
        return SendVoiceResult.Committed(id)
    }

    override suspend fun sendPhotos(chatId: Long, photos: List<Photo>, caption: String, replyTo: MessageId?): SendPhotosResult {
        val text = PhotoContent.caption(caption) ?: return SendPhotosResult.Invalid
        // What the wire refuses is refused before it is stored: a stored one could never go.
        if (!PhotoContent.isAlbum(photos)) return SendPhotosResult.Invalid
        val peerBytes = chats.peerOf(chatId) ?: return SendPhotosResult.NoSuchChat
        val peer = PeerId.of(peerBytes)
        val album = PhotoContent.albumId(photos.size, random)
        val now = wall.nowEpochMs()
        val media = photos.mapIndexed { index, photo ->
            val parts = PhotoContent.split(photo.jpeg).mapIndexed { part, data -> NewPart(part, random.next(MessageId.SIZE), data) }
            NewMedia(
                mime = InnerPayload.PHOTO_MIME,
                size = photo.jpeg.size,
                parts = parts.size,
                sha256 = Sha256.hash(photo.jpeg),
                photo = NewPhoto(photo.width, photo.height, photo.blurhash, album?.let { AlbumPlace(it, index, photos.size) }),
            ) to parts
        }
        // Split and hashed before the turn. Not cancelled between the rows and delivery: the preview closes with the send. One event for all, an
        // album is up to 170 entries.
        return withContext(NonCancellable) {
            sending(SendPhotosResult.Blocked) {
                val status = firstStatus(peer)
                val rows = media.mapIndexed { index, (photo, parts) ->
                    NewOwnPhoto(
                        NewOutgoing(
                            messageId = random.next(MessageId.SIZE),
                            chatId = chatId,
                            recipient = peerBytes,
                            body = if (index == 0) text else "",
                            nowMs = now,
                            expiresAtMs = now + OutboxTimeLimit.inWholeMilliseconds,
                            status = status,
                            replyTo = replyTo?.toBytes().takeIf { index == 0 },
                        ),
                        photo,
                        parts,
                    )
                }
                messages.insertOutgoingPhotos(rows) { message, part -> encodePart(MessageId.of(message.messageId), part) }
                known.add(peer)
                val messageIds = rows.map { MessageId.of(it.message.messageId) }
                val parts = rows.flatMap { row -> row.parts.map { MessageId.of(it.partId) } }
                deliveryNow()?.offerUntilTaken(DeliveryEvent.SendNow(messageIds + parts, peer, parts.toSet()))
                typingLock.withLock { if (typingSent[peer]?.first == true) typingSent.remove(peer) }
                SendPhotosResult.Committed(messageIds)
            }
        }
    }

    override suspend fun sendFile(chatId: Long, path: String, name: String, caption: String, replyTo: MessageId?): SendFileResult {
        val peer = chats.peerOf(chatId)?.let(PeerId::of) ?: return SendFileResult.NoSuchChat
        // Not copied for nothing; the transaction decides.
        if (peer in blocks) return SendFileResult.Blocked
        val sent = try {
            offers.send(chatId, peer, path, name, caption, replyTo) { firstStatus(peer) }
        } catch (_: PeerBlocked) {
            SendFileResult.Blocked
        }
        if (sent is SendFileResult.Committed) {
            known.add(peer)
            typingLock.withLock { if (typingSent[peer]?.first == true) typingSent.remove(peer) }
        }
        return sent
    }

    override suspend fun acceptFile(chatId: Long, id: MessageId) {
        offers.accept(chatId, id)
    }

    override suspend fun cancelFile(chatId: Long, id: MessageId) {
        offers.cancel(chatId, id)
    }

    override suspend fun openableFile(chatId: Long, id: MessageId): String? = offers.openable(chatId, id)

    private fun encodePart(message: MessageId, part: NewPart): ByteArray =
        InnerPayload.encode(InnerPayload.MediaPart(MessageId.of(part.partId), message, part.index, part.data))

    override suspend fun sendAgain(chatId: Long, id: MessageId): SendAgainResult = outboxLock.withLock {
        val now = Instant.fromEpochMilliseconds(wall.nowEpochMs())
        val status = { peer: ByteArray -> firstStatus(PeerId.of(peer)) }
        offers.sendAgainLocked(chatId, id, status)?.let { return@withLock it }
        val again = messages.sendAgain(
            chatId,
            id.toBytes(),
            expiresAtMs = (now + OutboxTimeLimit).toEpochMilliseconds(),
            allowed = { sentAtMs -> canSendAgain(Instant.fromEpochMilliseconds(sentAtMs), now) },
            status = status,
            // As sendVoice made them.
            encodeMessage = { message, media ->
                val voice = media.codec?.let { codec ->
                    InnerPayload.Voice(codec.toInt(), media.duration_ms ?: 0, (media.waveform ?: ByteArray(0)).map { it.toInt() and 0xFF })
                }
                InnerPayload.encode(
                    InnerPayload.MediaMessage(
                        id, message.sender_seq, message.sent_at, media.mime, media.size.toInt(), media.parts.toInt(), media.sha256, voice,
                        message.reply_to?.let(MessageId::of),
                    ),
                )
            },
            encodePart = { encodePart(id, it) },
        )
        when (again) {
            is SentAgain.Waits -> {
                val entries = again.entries.map(MessageId::of)
                deliveryNow()?.offer(DeliveryEvent.SendNow(entries, PeerId.of(again.recipient), parts = entries.toSet() - id))
                SendAgainResult.Queued
            }
            SentAgain.NotInOutbox -> SendAgainResult.NotInOutbox
            SentAgain.TooOld -> SendAgainResult.TooOld
        }
    }

    override suspend fun setReactions(target: MessageId, emoji: List<String>): SetReactionsResult = sending(SetReactionsResult.Invalid) {
        setReactionsLocked(target, emoji)
    }

    private suspend fun setReactionsLocked(target: MessageId, emoji: List<String>): SetReactionsResult {
        val valid = runCatching { InnerPayload.Reactions(target, target, 0, emoji) }.isSuccess
        if (!valid) return SetReactionsResult.Invalid
        val eventId = MessageId.of(random.next(MessageId.SIZE))
        val now = wall.nowEpochMs()
        val result = messages.setOwnReactions(
            OwnReactions(eventId.toBytes(), target.toBytes(), emoji, now, expiresAtMs = now + OutboxTimeLimit.inWholeMilliseconds),
            nextVersion = { last -> maxOf(now, (last ?: 0) + 1) },
        ) { version -> InnerPayload.encode(InnerPayload.Reactions(eventId, target, version, emoji)) }
        return when (result) {
            is OwnReactionsResult.Committed -> {
                val delivery = deliveryNow()
                result.replaced?.let { delivery?.offer(DeliveryEvent.Cancelled(listOf(MessageId.of(it)))) }
                delivery?.offer(DeliveryEvent.Enqueued(eventId, PeerId.of(result.recipient)))
                SetReactionsResult.Committed(eventId)
            }
            OwnReactionsResult.Unchanged -> SetReactionsResult.Unchanged
            OwnReactionsResult.NoSuchMessage -> SetReactionsResult.NoSuchMessage
        }
    }

    override suspend fun editText(chatId: Long, id: MessageId, text: String): EditTextResult {
        val body = MessageText.normalize(text)
        val caption = PhotoContent.caption(text)
        if (body == null && caption == null) return EditTextResult.Invalid
        val eventId = MessageId.of(random.next(MessageId.SIZE))
        val now = wall.nowEpochMs()
        val edit = OwnEdit(chatId, id.toBytes(), body, eventId.toBytes(), now, now + OutboxTimeLimit.inWholeMilliseconds, caption)
        // Not cancelled between the row and delivery: the composer closes with the edit.
        return withContext(NonCancellable) {
            sending(EditTextResult.NotAllowed) {
                val result = messages.editOwn(
                    edit,
                    allowed = { sentAtMs -> now - sentAtMs <= ChatMessage.EDIT_TIME.inWholeMilliseconds },
                    nextVersion = { last -> maxOf(now, (last ?: 0) + 1) },
                ) { version, new -> InnerPayload.encode(InnerPayload.Edit(eventId, id, version, new)) }
                when (result) {
                    is OwnEditResult.Committed -> {
                        val delivery = deliveryNow()
                        result.replaced?.let { delivery?.offerUntilTaken(DeliveryEvent.Cancelled(listOf(MessageId.of(it)))) }
                        result.event?.let { delivery?.offerUntilTaken(DeliveryEvent.Enqueued(MessageId.of(it.eventId), PeerId.of(it.recipient))) }
                        EditTextResult.Done
                    }
                    OwnEditResult.Unchanged -> EditTextResult.Done
                    OwnEditResult.Invalid -> EditTextResult.Invalid
                    OwnEditResult.NotAllowed -> EditTextResult.NotAllowed
                    OwnEditResult.NoSuchMessage -> EditTextResult.NoSuchMessage
                }
            }
        }
    }

    override suspend fun deleteMessages(ids: List<MessageId>, forEveryone: Boolean): DeleteMessagesResult = outboxLock.withLock {
        val now = wall.nowEpochMs()
        val targets = ids.distinct().map(MessageId::toBytes)
        val result = if (forEveryone) {
            messages.deleteForEveryone(
                OwnDelete(targets, now, expiresAtMs = now + OutboxTimeLimit.inWholeMilliseconds) { random.next(MessageId.SIZE) },
            ) { event, chunk -> InnerPayload.encode(InnerPayload.Delete(MessageId.of(event), chunk.map(MessageId::of))) }
        } else {
            messages.deleteOnThisPhone(targets, now, offers.events(now))
        }
        when (result) {
            is DeleteResult.Committed -> {
                val delivery = deliveryNow()
                if (result.cancelled.isNotEmpty()) delivery?.offer(DeliveryEvent.Cancelled(result.cancelled.map(MessageId::of)))
                result.recipient?.let { to -> result.events.forEach { delivery?.offer(DeliveryEvent.Enqueued(MessageId.of(it), PeerId.of(to))) } }
                result.fileEvents.forEach { delivery?.offer(DeliveryEvent.Enqueued(MessageId.of(it.eventId), PeerId.of(it.recipient))) }
                offers.deletedLocked(ids)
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

    override suspend fun markReadUpTo(chatId: Long, upTo: MessageId) {
        // Stored even before the runtime runs: an owed mark goes at the peer's next session.
        tellRead { messages.markReadUpTo(chatId, upTo.toBytes(), tellPeer = true) }
    }

    /**
     * Not cancelled between the two: a user who reads the last message and goes back ends the caller just then, and the mark, stored
     * and never asked for again, would wait for the peer's next session.
     */
    private suspend fun tellRead(mark: suspend () -> ByteArray?) = withContext(NonCancellable) {
        mark()?.let { stack?.inbox?.readMarked(PeerId.of(it)) }
        Unit
    }

    override suspend fun chatWith(peer: PeerId): Long = chats.ensurePrivateChat(peer.toBytes(), wall.nowEpochMs())

    private fun fail(reason: String) {
        Log.e(TAG, "runtime failed: $reason")
        mutableMode.value = RuntimeMode.Failed
    }

    private companion object {
        const val TAG = "Runtime"

        /** [stop] takes 2.3 s, and what the database needs: this for the links, which hang up after 2 s at most (else they are asked again) ... */
        const val LINKS_MS = 2_100L

        /** ... and this for the last status writes. */
        const val OUTBOX_MS = 200L

        /** A start goes again after this long while typing goes on; the peer's timeout is 15 s. */
        const val TYPING_REFRESH_MS = 10_000L

        /** How long the peer shows a start without a renewal (the Inbox's typing timeout). */
        const val PEER_TYPING_TIMEOUT_MS = 15_000L
    }
}
