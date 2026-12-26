package com.yet1other.bit.mesh

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.common.bytes.toHex
import com.yet1other.bit.common.state.MonotonicClock
import com.yet1other.bit.common.state.RandomBytes
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.database.AppDatabase
import com.yet1other.bit.database.di.DatabaseDaos
import com.yet1other.bit.database.driver.DriverResult
import com.yet1other.bit.database.message.MessagePlace
import com.yet1other.bit.messaging.DeleteMessagesResult
import com.yet1other.bit.messaging.LiveStreamEvent
import com.yet1other.bit.messaging.MessageId
import com.yet1other.bit.messaging.SendTextResult
import com.yet1other.bit.messaging.SendVoiceResult
import com.yet1other.bit.messaging.SetReactionsResult
import com.yet1other.bit.messaging.VoiceNote
import com.yet1other.bit.messaging.runtime.DefaultMessaging
import com.yet1other.bit.protocol.SessionLayer
import com.yet1other.bit.protocol.SessionLayerFactory
import com.yet1other.bit.protocol.SessionManager
import com.yet1other.bit.testing.MemorySecretStore
import com.yet1other.bit.testing.SimAir
import com.yet1other.bit.testing.inMemoryDatabaseDriverFactory
import com.yet1other.bit.transport.LinkId
import com.yet1other.bit.transport.LinkManager
import com.yet1other.bit.transport.LinkNonces
import com.yet1other.bit.transport.LinkManagerFactory
import com.yet1other.bit.transport.PeerId
import com.yet1other.bit.transport.link.DefaultLinkManager
import com.yet1other.bit.transport.link.LinkBudget
import com.yet1other.bit.transport.radio.BleRadio
import com.yet1other.bit.vault.DefaultKeyVault
import com.yet1other.bit.vault.IdentityKeys
import com.yet1other.bit.vault.KeyVaultResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlin.random.Random
import kotlin.test.assertIs
import kotlin.test.fail

/**
 * The app's own runtime ([DefaultMessaging]: announce schedule, Noise sessions, Outbox, receiver, database) with
 * [MeshPeerDirectory] on the simulated air. Nothing tells a phone about another but what comes over the mesh.
 * [kill] ends the process and keeps the database and the keys; [start] is the next launch.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class StackPhone(
    val name: String,
    private val air: SimAir,
    private val test: TestScope,
    seed: Long,
    private val central: Int = LinkBudget().central,
    /** Changes the radio of each run, for a slower or a shared one. */
    private val wrapRadio: (BleRadio) -> BleRadio = { it },
) {
    private val dispatcher = StandardTestDispatcher(test.testScheduler)
    private val random = Random(seed)
    private val bytes = RandomBytes { random.nextBytes(it) }
    private val clock = MonotonicClock { test.testScheduler.currentTime }
    private val wall = WallClock { 1_800_000_000_000L + test.testScheduler.currentTime }
    private val database = AppDatabase((inMemoryDatabaseDriverFactory().create(null) as DriverResult.Ok).driver)
    private val daos = DatabaseDaos.create(database, AppDispatchers(default = dispatcher, io = dispatcher, unconfined = dispatcher))
    private val store = MemorySecretStore()
    private val vault = DefaultKeyVault(store)
    private var job: Job? = null

    lateinit var directory: PeerDirectory
        private set
    lateinit var runtime: DefaultMessaging
        private set
    val live = mutableListOf<String>()

    /** When each text and each whole voice note of a peer was first seen here; [watch] fills it. */
    val arrivedAt = HashMap<String, Long>()

    init {
        test.backgroundScope.launch(dispatcher) {
            // Keys from the seed, so a run repeats: the PeerIds decide which link wins and who starts a handshake.
            store.put("identity.keys.v2", random.nextBytes(64).toHex())
            check(vault.identity() is KeyVaultResult.Present)
            daos.identities.create(name, avatarSeed = null, nowMs = 0)
        }
        test.runCurrent()
        start()
    }

    fun start() {
        val run = Job(test.backgroundScope.coroutineContext[Job])
        job = run
        val scope = CoroutineScope(test.backgroundScope.coroutineContext + dispatcher + run)
        runtime = DefaultMessaging(
            vault, daos.identities, daos.chats, daos.peers, daos.messages, daos.files, daos.blocks, daos.verified, daos.settings,
            linkManagers = LinkManagerFactory { self, s -> DefaultLinkManager(self, wrapRadio(air.radio(name)), s, clock, bytes, budget = LinkBudget(central = central)) },
            routers = object : MeshRouterFactory {
                override fun create(self: PeerId, links: LinkManager, scope: CoroutineScope) = fail("the runtime signs")
                override fun createSigned(signer: PacketSigner, verifier: PacketVerifier, gate: AnnounceGate, links: LinkManager, scope: CoroutineScope) =
                    DefaultMeshRouter(signer.self, links, scope, clock, wall, bytes, signer, verifier, gate)
            },
            sessions = object : SessionLayerFactory {
                override fun create(identity: IdentityKeys, mesh: MeshRouter, scope: CoroutineScope) = fail("the runtime has a directory")
                override fun create(
                    identity: IdentityKeys, mesh: MeshRouter, scope: CoroutineScope, directory: PeerDirectory, known: (PeerId) -> Boolean,
                    nonces: (LinkId) -> LinkNonces?,
                ): SessionLayer = SessionManager(identity, mesh, scope, clock, known = known, directory = directory, random = bytes, nonces = nonces)
            },
            clock, wall, bytes, scope,
            ownerDispatcher = { dispatcher },
            directories = { mesh, owner -> MeshPeerDirectory(mesh, owner, clock, wall).also { directory = it } },
            hasRoom = { true },
            fileStore = NoFiles,
        )
        scope.launch { runtime.live.events.collect { if (it is LiveStreamEvent.Message) live += it.text } }
        test.runCurrent()
        runtime.start()
        test.runCurrent()
    }

    /** The process dies: memory, timers and links are gone. */
    fun kill() {
        job?.cancel()
        air.crash(name)
    }

    val self: PeerId get() = runtime.self!!
    val mesh: MeshCounters get() = runtime.diagnostics().mesh
    fun sees(other: StackPhone): Reachability? = directory.reachability.value[other.self]
    suspend fun say(text: String) = check(runtime.live.broadcast(bytes.next(16), text))
    suspend fun chatWith(other: StackPhone): Long = daos.chats.ensurePrivateChat(other.self.toBytes(), 0)

    suspend fun send(to: StackPhone, text: String): MessageId =
        assertIs<SendTextResult.Committed>(runtime.sendText(chatWith(to), text)).id

    suspend fun sendVoice(to: StackPhone, frames: ByteArray, durationMs: Long = 60_000): MessageId =
        assertIs<SendVoiceResult.Committed>(runtime.sendVoice(chatWith(to), VoiceNote(frames, durationMs, List(32) { it * 8 }))).id

    suspend fun react(target: MessageId, vararg emoji: String) {
        assertIs<SetReactionsResult.Committed>(runtime.setReactions(target, emoji.toList()))
    }

    suspend fun delete(id: MessageId) {
        assertIs<DeleteMessagesResult.Committed>(runtime.deleteMessages(listOf(id), forEveryone = true))
    }

    /** The chat with [other] is on the screen. */
    suspend fun look(other: StackPhone) {
        val chat = chatWith(other)
        val shown = daos.history.between(chat, MessagePlace.FIRST, MessagePlace.LAST)
        shown.lastOrNull { it.mine != true }?.let { runtime.markReadUpTo(chat, MessageId.of(it.message_id)) }
    }

    suspend fun reactions(other: StackPhone): List<String> = daos.history.reactions(chatWith(other), MessagePlace.FIRST, MessagePlace.LAST)
        .map { (if (it.mine) "me" else "peer") + ":" + it.emoji + if (it.pending) "?" else "" }

    suspend fun mediaState(id: MessageId): String? = daos.messages.media(id.toBytes())?.state
    suspend fun mediaContent(id: MessageId): ByteArray? = daos.messages.mediaContent(id.toBytes())
    suspend fun mediaParts(id: MessageId): Long = database.mediaQueries.partCount(id.toBytes()).awaitAsOne()

    private suspend fun rows() = database.messageQueries.allMessages().awaitAsList()
    suspend fun received(): List<String> = rows().filter { it.status == "RECEIVED" }.map { it.body }
    suspend fun status(text: String): String? = rows().firstOrNull { it.body == text && it.status != "RECEIVED" }?.status

    /** Notes the time of what is new here; call it in small steps. */
    suspend fun watch() {
        for (text in received()) if (text !in arrivedAt) arrivedAt[text] = test.currentTime
    }
}

internal suspend fun TestScope.await(what: String, maxMs: Long, stepMs: Long = 500, done: suspend () -> Boolean) {
    repeat((maxMs / stepMs).toInt()) {
        if (done()) return
        advanceTimeBy(stepMs)
        runCurrent()
    }
    if (!done()) fail("timed out after $maxMs ms: $what")
}

/** Phones of which only the pairs in [near] are in range. */
internal fun TestScope.stackPhones(
    air: SimAir,
    count: Int,
    near: Set<Pair<Int, Int>>,
    seed: Long,
    central: Int = LinkBudget().central,
    wrapRadio: (Int, BleRadio) -> BleRadio = { _, radio -> radio },
): List<StackPhone> {
    for (a in 0 until count) for (b in 0 until a) air.setInRange("N$a", "N$b", (a to b) in near || (b to a) in near)
    return List(count) { StackPhone("N$it", air, this, seed * 31 + it, central) { radio -> wrapRadio(it, radio) } }
}
