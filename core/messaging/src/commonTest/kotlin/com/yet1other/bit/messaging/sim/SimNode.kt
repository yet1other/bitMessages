package com.yet1other.bit.messaging.sim

import com.yet1other.bit.protocol.LinkPeerDirectory
import com.yet1other.bit.transport.LinkId

import com.yet1other.bit.mesh.wire.PacketType

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.common.bytes.toHex
import com.yet1other.bit.crypto.KeyPair
import com.yet1other.bit.common.state.MonotonicClock
import com.yet1other.bit.common.state.RandomBytes
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.database.AppDatabase
import com.yet1other.bit.database.di.DatabaseDaos
import com.yet1other.bit.database.driver.DriverResult
import com.yet1other.bit.database.message.OwnReactions
import com.yet1other.bit.database.message.OwnReactionsResult
import com.yet1other.bit.mesh.AnnounceGate
import com.yet1other.bit.mesh.DefaultMeshRouter
import com.yet1other.bit.mesh.MeshRouter
import com.yet1other.bit.mesh.MeshRouterFactory
import com.yet1other.bit.mesh.PacketSigner
import com.yet1other.bit.mesh.PacketVerifier
import com.yet1other.bit.mesh.PeerDirectory
import com.yet1other.bit.mesh.ReceivedPacket
import com.yet1other.bit.mesh.wire.Tlv
import com.yet1other.bit.messaging.LiveStreamEvent
import com.yet1other.bit.messaging.RuntimeMode
import com.yet1other.bit.messaging.MessageId
import com.yet1other.bit.messaging.SendTextResult
import com.yet1other.bit.messaging.DeleteMessagesResult
import com.yet1other.bit.messaging.SetReactionsResult
import com.yet1other.bit.messaging.inner.InnerPayload
import com.yet1other.bit.protocol.PeerCapabilities
import com.yet1other.bit.messaging.runtime.DefaultMessaging
import com.yet1other.bit.protocol.SessionLayerFactory
import com.yet1other.bit.protocol.SessionManager
import com.yet1other.bit.testing.FakeRadio
import com.yet1other.bit.testing.MemorySecretStore
import com.yet1other.bit.testing.SimAir
import com.yet1other.bit.testing.inMemoryDatabaseDriverFactory
import com.yet1other.bit.transport.LinkManager
import com.yet1other.bit.transport.LinkManagerFactory
import com.yet1other.bit.transport.PeerId
import com.yet1other.bit.transport.radio.BleRadio
import com.yet1other.bit.transport.link.DefaultLinkManager
import com.yet1other.bit.vault.DefaultKeyVault
import com.yet1other.bit.vault.IdentityKeys
import com.yet1other.bit.vault.KeyVaultResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlin.random.Random
import kotlin.test.fail

/**
 * One simulated phone: the real stack (link manager, mesh, Noise sessions, delivery, inbox) over a
 * [FakeRadio], an in-memory SQLite database and an in-memory vault. The first [start] makes the identity, as
 * onboarding does. [kill] drops memory and links; [start] after it is an app restart that keeps the database
 * and the vault, as a process kill does (architecture §10.1).
 */
class SimNode(
    val name: String,
    private val air: SimAir,
    private val test: TestScope,
    seed: Long,
    /** An impostor: LINK_HELLO and the mesh header claim this PeerId instead of the one the keys prove. */
    private val claimedPeerId: PeerId? = null,
    /** Wraps the real link manager of each run, to record calls the runtime makes to it. */
    private val wrapLinks: (LinkManager) -> LinkManager = { it },
    /** Wraps the mesh router of each run, to change what the runtime reads from it. */
    private val wrapRouter: (MeshRouter) -> MeshRouter = { it },
    /** Wraps the radio of each process, to record what the runtime commands. */
    private val wrapRadio: (BleRadio) -> BleRadio = { it },
    /** The peer directory of each run; null = the runtime's one-hop default (until M3 step 3.4). */
    private val directory: ((MeshRouter, CoroutineScope) -> PeerDirectory)? = null,
    /** What this phone's handshake announces; [PeerCapabilities.NONE] is an M2 build. Read at each [start]. */
    var capabilities: PeerCapabilities = PeerCapabilities.SUPPORTED,
) {
    private val dispatcher = StandardTestDispatcher(test.testScheduler)
    private val store = MemorySecretStore()
    private val database = AppDatabase((inMemoryDatabaseDriverFactory().create(null) as DriverResult.Ok).driver)
    private val daos = DatabaseDaos.create(database, AppDispatchers(default = dispatcher, io = dispatcher, unconfined = dispatcher))
    private val random = Random(seed)
    private val bytes = RandomBytes { random.nextBytes(it) }
    private val clock = MonotonicClock { test.testScheduler.currentTime }
    private val wall = WallClock { 1_800_000_000_000L + test.testScheduler.currentTime }

    /** Changes a packet for this phone after the mesh took it and before the session layer sees it. */
    var tamper: (ReceivedPacket) -> ReceivedPacket = { it }

    private val vault = DefaultKeyVault(store)
    private var job: Job? = null
    private var identityMade = false
    lateinit var runtime: DefaultMessaging
        private set
    lateinit var radio: FakeRadio
        private set

    val self: PeerId get() = runtime.self ?: fail("$name has not started")

    fun start() {
        if (!identityMade) {
            identityMade = true
            test.backgroundScope.launch(dispatcher) {
                // Keys from the seed, not vault.createIdentity() (the CSPRNG): the PeerIds decide which duplicate
                // link wins and who initiates, so a seed reproduces a run only with fixed keys. Test code only.
                store.put(IDENTITY_ENTRY, random.nextBytes(2 * KeyPair.KEY_SIZE).toHex())
                check(vault.identity() is KeyVaultResult.Present)
                daos.identities.create(name, 0)
            }
            test.runCurrent()
        }
        val nodeJob = Job(test.backgroundScope.coroutineContext[Job])
        job = nodeJob
        val scope = CoroutineScope(test.backgroundScope.coroutineContext + dispatcher + nodeJob)
        radio = air.radio(name)
        val radioNow = wrapRadio(radio)
        runtime = DefaultMessaging(
            vault = vault,
            identities = daos.identities,
            chats = daos.chats,
            messages = daos.messages,
            settings = daos.settings,
            linkManagers = LinkManagerFactory { self, s ->
                wrapLinks(DefaultLinkManager(claimedPeerId ?: self, radioNow, s, clock, bytes)).also { links = it }
            },
            routers = SimRouters(),
            sessions = SimSessions(),
            clock = clock,
            wall = wall,
            random = bytes,
            scope = scope,
            ownerDispatcher = { dispatcher },
            directories = directory ?: { mesh, owner -> LinkPeerDirectory(mesh.neighborLinks, owner) },
        )
        live.clear()
        val events = runtime.live.events
        scope.launch(start = CoroutineStart.UNDISPATCHED) { events.collect { onLive(it); live += it } }
        runtime.start()
        test.runCurrent()
        check(runtime.mode.value == RuntimeMode.Foreground) { "$name: ${runtime.mode.value}" }
    }

    /** The link manager of this run, wrapped. */
    lateinit var links: LinkManager
        private set

    /** What the runtime gave the router to decide on announces and known peers. */
    lateinit var gate: AnnounceGate
        private set

    /** The session layer of the latest run. */
    lateinit var sessions: SessionManager
        private set

    private inner class SimSessions : SessionLayerFactory {
        override fun create(identity: IdentityKeys, mesh: MeshRouter, scope: CoroutineScope) = fail("the runtime has a directory")

        override fun create(
            identity: IdentityKeys,
            mesh: MeshRouter,
            scope: CoroutineScope,
            directory: PeerDirectory,
            known: (PeerId) -> Boolean,
        ) = SessionManager(identity, mesh, scope, clock, ownCapabilities = capabilities, known = known, directory = directory, random = bytes)
            .also { sessions = it }
    }

    private inner class SimRouters : MeshRouterFactory {
        override fun create(self: PeerId, links: LinkManager, scope: CoroutineScope): MeshRouter = fail("the runtime signs")

        override fun createSigned(
            signer: PacketSigner,
            verifier: PacketVerifier,
            gate: AnnounceGate,
            links: LinkManager,
            scope: CoroutineScope,
        ): MeshRouter {
            this@SimNode.gate = gate
            val self = claimedPeerId ?: signer.self
            val router = DefaultMeshRouter(
                self, links, scope, clock, wall, bytes,
                signer = object : PacketSigner by signer { override val self = self },
                // An impostor announces its own keys under the claimed PeerId: its own router must let it.
                verifier = if (claimedPeerId == null) verifier else object : PacketVerifier by verifier {
                    override fun peerIdOf(noiseStaticKey: ByteArray, signingKey: ByteArray) =
                        verifier.peerIdOf(noiseStaticKey, signingKey).let { if (it == signer.self) claimedPeerId else it }
                },
                gate = gate,
            )
            return wrapRouter(
                object : MeshRouter by router {
                    override val received = router.received.map { tamper(it) }
                    override fun sendDirected(to: PeerId, type: PacketType, payload: ByteArray, padded: Boolean, via: LinkId?) =
                        router.sendDirected(to, type, payload, padded, via)
                },
            )
        }
    }

    /** The app's collector of the Live stream: it may be slow or hang. */
    var onLive: suspend (LiveStreamEvent) -> Unit = {}

    /** Events of the Live stream since the last [start], in order. */
    val live = mutableListOf<LiveStreamEvent>()

    fun liveTexts(): List<String> = live.filterIsInstance<LiveStreamEvent.Message>().map { it.text }

    suspend fun sendLive(text: String): Boolean = runtime.live.broadcast(bytes.next(16), text)

    suspend fun rename(nickname: String) = daos.identities.setNickname(nickname)

    /** The coroutines of this process, jobs without a body included. */
    fun coroutines(): Int {
        fun count(job: Job): Int = job.children.sumOf { 1 + count(it) }
        return count(job!!)
    }

    /** The process dies: memory, timers and links are gone; the database and the vault stay. */
    fun kill() {
        job?.cancel()
        air.crash(name)
    }

    suspend fun chatWith(other: SimNode): Long = daos.chats.ensurePrivateChat(other.self.toBytes(), 0)

    suspend fun send(chat: Long, text: String, replyTo: MessageId? = null): MessageId {
        val result = runtime.sendText(chat, text, replyTo)
        check(result is SendTextResult.Committed)
        return result.id
    }

    suspend fun react(target: MessageId, vararg emoji: String) {
        val result = runtime.setReactions(target, emoji.toList())
        check(result is SetReactionsResult.Committed) { "$name: $result" }
    }

    /**
     * An event the peer opens (hop ack) but cannot read (no DELIVERY_ACK), queued in the database only: it goes out
     * after the next [start].
     */
    suspend fun storeUnreadableEvent(target: MessageId, n: Int) =
        storeEvent(target) { _, _ -> byteArrayOf(InnerPayload.REACTIONS.toByte(), n.toByte()) }

    /** A reaction set with any strings, as a newer build would send; it goes out after the next [start]. */
    suspend fun storeReactions(target: MessageId, vararg emoji: String) = storeEvent(target) { event, version ->
        val list = emoji.map { it.encodeToByteArray() }.fold(byteArrayOf(emoji.size.toByte())) { all, e -> all + e.size.toByte() + e }
        byteArrayOf(InnerPayload.REACTIONS.toByte()) + Tlv.Writer()
            .put(0x81, event).put(0x82, target.toBytes()).put(0x83, ByteArray(8) { (version shr (56 - 8 * it)).toByte() })
            .put(0x84, list).toByteArray()
    }

    private suspend fun storeEvent(target: MessageId, encode: (event: ByteArray, version: Long) -> ByteArray) {
        val set = OwnReactions(bytes.next(16), target.toBytes(), listOf("👍"), wall.nowEpochMs(), Long.MAX_VALUE)
        val result = daos.messages.setOwnReactions(set) { version -> encode(set.eventId, version) }
        check(result is OwnReactionsResult.Committed)
    }

    suspend fun delete(vararg ids: MessageId, forEveryone: Boolean = true) {
        val result = runtime.deleteMessages(ids.toList(), forEveryone)
        check(result is DeleteMessagesResult.Committed) { "$name: $result" }
    }

    /** The reactions in [chat] as "who:emoji" ("me" for this phone), with a trailing "?" while unacked. */
    suspend fun markRead(chat: Long) = runtime.markChatRead(chat)

    suspend fun typing(chat: Long, typing: Boolean) = runtime.setTyping(chat, typing)

    suspend fun reactions(chat: Long): List<String> = database.reactionQueries.reactionsOfChat(chat).awaitAsList()
        .map { (if (it.mine) "me" else "peer") + ":" + it.emoji + if (it.pending) "?" else "" }

    /** The messages of [chat] as the chat screen reads them. */
    suspend fun chatRows(chat: Long) = database.messageQueries.messagesOfChat(chat).awaitAsList()

    /** Bodies of the messages this phone received, in display order. */
    suspend fun received(): List<String> =
        database.messageQueries.allMessages().awaitAsList().filter { it.status == "RECEIVED" }.map { it.body }

    /** `pending_ack` rows for [other]: acks owed and not yet hop-acked (ADR-028). */
    suspend fun owedRead(other: SimNode): ByteArray? = daos.messages.owedReadMark(other.self.toBytes())

    suspend fun owedAcks(other: SimNode): Int = daos.messages.pendingAcks(other.self.toBytes()).size

    /** Own messages by body → status. */
    suspend fun sentStatus(): Map<String, String> =
        database.messageQueries.allMessages().awaitAsList().filter { it.status != "RECEIVED" }.associate { it.body to it.status }

    private companion object {
        /** The vault entry of `DefaultKeyVault` (private there): Noise private key ‖ Ed25519 seed, hex. */
        const val IDENTITY_ENTRY = "identity.keys.v2"
    }
}

/** Advances virtual time in steps until [done] holds; fails with [what] after [maxMs]. */
suspend fun TestScope.awaitUntil(what: String, maxMs: Long = 30 * 60_000L, stepMs: Long = 500, done: suspend () -> Boolean) {
    var waited = 0L
    while (!done()) {
        if (waited >= maxMs) fail("timed out after ${maxMs / 1000} s (virtual): $what")
        advanceTimeBy(stepMs)
        runCurrent()
        waited += stepMs
    }
}
