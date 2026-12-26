package com.yet1other.bit.data.live

import com.yet1other.bit.data.space
import com.yet1other.bit.data.chat.history.DefaultChatHistoryRepository
import com.yet1other.bit.data.chat.history.messagesOf
import com.yet1other.bit.data.chat.history.entriesOf
import com.yet1other.bit.domain.chat.ChatHistoryRepository
import com.yet1other.bit.data.FailingDriver
import com.yet1other.bit.domain.chat.DeliveryStatus
import com.yet1other.bit.data.peer.DefaultPeerRepository
import com.yet1other.bit.data.peer.DefaultPeopleRepository
import com.yet1other.bit.data.peer.PeerRetention
import com.yet1other.bit.data.verify.DefaultVerificationRepository
import com.yet1other.bit.crypto.VerifyNumbers
import com.yet1other.bit.domain.peer.PeopleRepository
import com.yet1other.bit.domain.verify.MyCode
import com.yet1other.bit.domain.verify.ScanStep
import com.yet1other.bit.domain.verify.VerificationRepository
import com.yet1other.bit.domain.verify.VerifyRequest
import com.yet1other.bit.mesh.PeerDirectory
import com.yet1other.bit.transport.LinkId
import com.yet1other.bit.transport.LinkNonces
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlin.test.assertFalse
import com.yet1other.bit.domain.peer.PeerId as DomainPeerId
import com.yet1other.bit.data.peer.toDomain
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.live.LiveAreaRepository
import com.yet1other.bit.domain.chat.SendResult
import com.yet1other.bit.domain.chat.QuotedMessage
import com.yet1other.bit.domain.chat.ChatRepository
import com.yet1other.bit.domain.chat.ChatNote
import com.yet1other.bit.domain.chat.ChatKind
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.ChatHeader
import com.yet1other.bit.data.settings.FakeSettingsRepository
import com.yet1other.bit.data.NoFiles
import com.yet1other.bit.data.saved.DefaultSavedMessagesRepository
import com.yet1other.bit.data.chat.DefaultChatRepository
import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.common.bytes.toHex
import com.yet1other.bit.common.state.MonotonicClock
import com.yet1other.bit.common.state.RandomBytes
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.database.AppDatabase
import com.yet1other.bit.database.di.DatabaseDaos
import com.yet1other.bit.database.driver.DriverResult
import com.yet1other.bit.domain.chat.ChatMessage
import com.yet1other.bit.mesh.AnnounceGate
import com.yet1other.bit.mesh.DefaultMeshRouter
import com.yet1other.bit.mesh.MeshRouter
import com.yet1other.bit.mesh.MeshRouterFactory
import com.yet1other.bit.mesh.PacketSigner
import com.yet1other.bit.mesh.PacketVerifier
import com.yet1other.bit.messaging.MeshRuntime
import com.yet1other.bit.messaging.runtime.DefaultMessaging
import com.yet1other.bit.protocol.SessionLayerFactory
import com.yet1other.bit.protocol.SessionManager
import com.yet1other.bit.testing.MemorySecretStore
import com.yet1other.bit.testing.SimAir
import com.yet1other.bit.testing.inMemoryDatabaseDriverFactory
import com.yet1other.bit.transport.LinkManager
import com.yet1other.bit.transport.LinkManagerFactory
import com.yet1other.bit.transport.PeerId
import com.yet1other.bit.transport.link.DefaultLinkManager
import com.yet1other.bit.vault.DefaultKeyVault
import com.yet1other.bit.vault.IdentityKeys
import com.yet1other.bit.vault.KeyVaultResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import com.yet1other.bit.transport.PeerId as TransportPeerId

/** The Live area from one phone's repository to the other's: the real stack and databases on the simulated air. */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveTwoPhonesTest {
    private val nobody = DomainPeerId(5)

    private class Phone(
        val repository: DefaultLiveAreaRepository,
        val fingerprint: ByteArray,
        val chats: ChatRepository,
        val history: ChatHistoryRepository,
        val daos: DatabaseDaos,
        val disk: FailingDriver,
        val runtime: MeshRuntime,
        val verification: VerificationRepository,
        val people: PeopleRepository,
        /** The Live area after the app was started again; [repository] must be closed. */
        val startedAgain: () -> DefaultLiveAreaRepository,
    ) {
        suspend fun inArea() = repository.area.first().inArea
        suspend fun texts() = repository.lines().first().filterIsInstance<ChatMessage>()
    }

    private suspend fun TestScope.phone(name: String, nickname: String, air: SimAir, seed: Long): Phone {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dispatchers = AppDispatchers(default = dispatcher, io = dispatcher, unconfined = dispatcher)
        val disk = FailingDriver((inMemoryDatabaseDriverFactory().create(null) as DriverResult.Ok).driver)
        val database = AppDatabase(disk)
        val daos = DatabaseDaos.create(database, dispatchers)
        val random = Random(seed).let { r -> RandomBytes { r.nextBytes(it) } }
        val clock = MonotonicClock { testScheduler.currentTime }
        val wall = WallClock { 1_800_000_000_000L + testScheduler.currentTime }
        val vault = DefaultKeyVault(MemorySecretStore())
        val keys = assertIs<KeyVaultResult.Present<IdentityKeys>>(vault.createIdentity()).value
        daos.identities.create(nickname, avatarSeed = null, nowMs = 0)
        val radio = air.radio(name)
        val messaging = DefaultMessaging(
            vault, daos.identities, daos.chats, daos.peers, daos.messages, daos.files, daos.blocks, daos.verified, daos.settings,
            linkManagers = LinkManagerFactory { self, scope -> DefaultLinkManager(self, radio, scope, clock, random) },
            routers = object : MeshRouterFactory {
                override fun create(self: PeerId, links: LinkManager, scope: CoroutineScope): MeshRouter = error("the runtime signs")
                override fun createSigned(
                    signer: PacketSigner,
                    verifier: PacketVerifier,
                    gate: AnnounceGate,
                    links: LinkManager,
                    scope: CoroutineScope,
                ): MeshRouter = DefaultMeshRouter(signer.self, links, scope, clock, wall, random, signer, verifier, gate)
            },
            sessions = object : SessionLayerFactory {
                override fun create(identity: IdentityKeys, mesh: MeshRouter, scope: CoroutineScope) = error("the runtime has a directory")
                override fun create(
                    identity: IdentityKeys,
                    mesh: MeshRouter,
                    scope: CoroutineScope,
                    directory: PeerDirectory,
                    known: (PeerId) -> Boolean,
                    nonces: (LinkId) -> LinkNonces?,
                ) = SessionManager(identity, mesh, scope, clock, directory = directory, known = known, random = random, nonces = nonces)
            },
            clock = clock,
            wall = wall,
            random = random,
            scope = CoroutineScope(backgroundScope.coroutineContext + dispatcher),
            ownerDispatcher = { dispatcher },
            hasRoom = { true },
            fileStore = NoFiles,
        )
        fun live() = DefaultLiveAreaRepository(
            daos.live, MeshLiveSource(messaging.live), LiveRetention(daos.live, daos.settings), PeerRetention(daos.peers, messaging, daos.settings), wall, random, dispatchers,
        )
        val repository = live()
        repository.start()
        messaging.start()
        val saved = DefaultSavedMessagesRepository(daos.saved, daos.settings, wall, random, NoFiles)
        val chats = DefaultChatRepository(daos.chats, daos.messages, messaging, FakeSettingsRepository(), saved, repository, vault, dispatchers, wall)
        val verification = DefaultVerificationRepository(
            messaging.verification, daos.verified, DefaultPeerRepository(daos.peers, daos.blocks, dispatchers), vault, dispatchers,
        )
        val people = DefaultPeopleRepository(daos.peers, messaging, dispatchers)
        val history = DefaultChatHistoryRepository(daos.history, daos.messages, messaging, FakeSettingsRepository(), saved, repository, space(), dispatchers)
        return Phone(repository, keys.fingerprint, chats, history, daos, disk, messaging, verification, people, ::live)
    }

    private suspend fun TestScope.await(what: String, done: suspend () -> Boolean) {
        repeat(240) {
            if (done()) return
            advanceTimeBy(500)
            runCurrent()
        }
        error("timed out: $what")
    }

    /** ADR-013 from one phone's screens to the other's: the QR code, and then everywhere a person is shown. */
    @Test
    fun aPersonVerifiedInPersonIsShownSoEverywhereUntilItIsTakenBack() = runTest(timeout = 2.minutes) {
        val air = SimAir(backgroundScope, seed = 9) { testScheduler.currentTime }
        val a = phone("A", "Alex", air, seed = 21)
        val b = phone("B", "Nino", air, seed = 22)
        val (alex, nino) = listOf(a, b).map { PeerId.of(it.fingerprint.copyOf(8)).toDomain() }
        try {
            await("both in the area") { a.inArea() == 1 && b.inArea() == 1 }
            assertEquals(null, a.verification.safetyNumber(nobody).first())
            b.repository.sendText("hi all", null)
            await("both know the keys") { a.verification.safetyNumber(nino).first() != null && b.verification.safetyNumber(alex).first() != null }
            await("the text") { a.texts().isNotEmpty() }
            advanceTimeBy(5_000)
            assertEquals(a.verification.safetyNumber(nino).first(), b.verification.safetyNumber(alex).first(), "the same on both phones")

            var code: MyCode? = null
            val asked = mutableListOf<VerifyRequest?>()
            val steps = mutableListOf<ScanStep>()
            backgroundScope.launch { b.verification.myCode.collect { code = it } }
            backgroundScope.launch { b.verification.request.collect(asked::add) }
            await("the code") { code != null }
            assertEquals(VerifyNumbers.fingerprint(b.fingerprint), code!!.fingerprint)
            val scan = launch { a.verification.scan(code!!.text, expected = nino).toList(steps) }
            await("asked") { asked.lastOrNull() != null }
            val question = asked.last()!!
            val waiting = assertIs<ScanStep.Waiting>(steps.single())
            assertEquals("Nino" to false, waiting.peer.nickname to waiting.peer.verified)
            assertEquals(waiting.checkCode, question.checkCode)
            assertEquals("Alex", question.peer.nickname)
            assertEquals(VerifyNumbers.fingerprint(a.fingerprint), question.fingerprint)
            assertTrue(b.verification.answer(question, match = true))
            await("over") { scan.isCompleted }
            assertEquals(null, asked.last(), "the question closes itself")
            assertTrue(assertIs<ScanStep.Verified>(steps.last()).peer.verified)
            assertEquals(listOf(alex), b.verification.verified.first().map { it.peer.id })

            suspend fun shown() = listOf(
                a.verification.verified.first().any { it.peer.id == nino && it.peer.verified },
                a.texts().single().author!!.verified,
                a.people.people.first().single { it.peer.id == nino }.peer.verified,
            )
            await("shown everywhere") { shown() == listOf(true, true, true) }
            assertTrue(a.verification.unverify(nino))
            await("and nowhere") { shown() == listOf(false, false, false) }
            assertEquals(1, b.verification.verified.first().size, "only on this phone")
            assertTrue(a.verification.confirmSafetyNumber(nino))
            await("by the number") { shown() == listOf(true, true, true) }
            assertFalse(a.verification.confirmSafetyNumber(nobody), "no keys")
        } finally {
            a.repository.close()
            b.repository.close()
        }
    }

    /** ADR-055 §2: a nickname of an older build that was only a code. Without an announce others would drop the texts. */
    @Test
    fun aPhoneWithoutANameIsSeenByItsCodeAndItsTextsArrive() = runTest(timeout = 2.minutes) {
        val air = SimAir(backgroundScope, seed = 6) { testScheduler.currentTime }
        val a = phone("A", "#3F2A", air, seed = 11)
        val b = phone("B", "Nino", air, seed = 12)
        val code = a.fingerprint.toHex().take(4).uppercase()
        try {
            await("both in the area") { a.inArea() == 1 && b.inArea() == 1 }
            assertEquals(SendResult.Committed, a.repository.sendText("anyone?", null))
            await("the text on B") { b.texts().isNotEmpty() }

            assertEquals("anyone?" to code, b.texts().single().let { it.text to it.author?.name?.code })
            assertEquals(null, b.texts().single().author?.nickname)
            assertEquals(code, b.repository.lines().first().firstNotNullOf { it as? ChatNote.Joined }.peer.name.code)
        } finally {
            a.repository.close()
            b.repository.close()
        }
    }

    @Test
    fun aTextShowsOnceOnTheOtherPhoneWithItsAuthorAndALostLinkRefusesTheNextOne() = runTest(timeout = 2.minutes) {
        val air = SimAir(backgroundScope, seed = 5) { testScheduler.currentTime }
        val a = phone("A", "Alex", air, seed = 11)
        val b = phone("B", "Nino", air, seed = 12)
        try {
            await("both in the area") { a.inArea() == 1 && b.inArea() == 1 }

            assertEquals(SendResult.Committed, a.repository.sendText(" power bank? ", null))
            await("the text on B") { b.texts().isNotEmpty() }
            val question = b.texts().single()
            assertEquals(SendResult.Committed, b.repository.sendText("tent 4", question.key))
            await("the reply on A") { a.texts().size == 2 }
            advanceTimeBy(60_000)
            runCurrent()

            assertEquals("power bank?", question.text)
            assertEquals("Alex", question.author?.nickname)
            assertEquals(a.fingerprint.toHex().take(4).uppercase(), question.author?.name?.code)
            val (own, reply) = a.texts()
            assertEquals(null, own.author)
            assertEquals(own.key, question.key, "one id on both phones")
            assertEquals("Nino", reply.author?.nickname)
            assertEquals(own.key, reply.replyTo?.key)
            assertEquals(2, b.texts().size, "each text once")
            assertTrue(b.repository.lines().first().any { it is ChatNote.Joined && it.peer.nickname == "Alex" })

            air.setInRange("A", "B", false)
            advanceTimeBy(1_000)
            runCurrent()
            assertEquals(SendResult.OutOfArea, a.repository.sendText("lost?", null))
            assertEquals(1, a.inArea(), "still counted for 10 s")
            assertEquals(listOf(false, false, true), a.texts().map { it.notSent })
            await("A left the area") { a.inArea() == 0 }
        } finally {
            a.repository.close()
            b.repository.close()
        }
    }

    /** The app is closed and opened again beside the same phones (ADR-054): no "You left the area", and the usual rule decides what is cleared. */
    @Test
    fun ourOwnStopIsNoLeavingAndOnlyALongOneClears() = runTest(timeout = 2.minutes) {
        val air = SimAir(backgroundScope, seed = 7) { testScheduler.currentTime }
        val a = phone("A", "Alex", air, seed = 11)
        val b = phone("B", "Nino", air, seed = 12)
        try {
            suspend fun joined(phone: Phone) = phone.repository.lines().first().count { it is ChatNote.Joined }
            suspend fun left(phone: Phone) = phone.repository.lines().first().count { it is ChatNote.YouLeft }
            await("both in the area") { a.inArea() == 1 && b.inArea() == 1 }
            assertEquals(SendResult.Committed, b.repository.sendText("before", null))
            await("on A") { a.texts().size == 1 }

            for ((away, kept) in listOf(30_000L to true, 60 * 60_000L to false)) {
                a.runtime.stop()
                runCurrent()
                assertEquals(0, a.inArea())
                assertEquals(1, a.texts().size, "nothing is cleared at the stop")
                await("B sees it") { b.inArea() == 0 }
                assertIs<ChatNote.YouLeft>(b.repository.lines().first().last(), "for B it is a leaving")
                advanceTimeBy(away)
                a.runtime.start()
                await("both in the area again") { a.inArea() == 1 && b.inArea() == 1 }
                assertEquals(if (kept) listOf("before") else emptyList(), a.texts().map { it.text }, "after $away ms")
                assertEquals(0, left(a))
                assertEquals(1, joined(a), "the first visit, or after an hour the new one")
            }

            assertEquals(SendResult.Committed, b.repository.sendText("after", null))
            await("the recorder heard it") { a.texts().map { it.text } == listOf("after") }
            air.setInRange("A", "B", false)
            await("A left the area") { a.inArea() == 0 }
            assertEquals(1, left(a), "a real one still shows")
        } finally {
            a.repository.close()
            b.repository.close()
        }
    }

    /**
     * The text went out and the process ended before that could be written: it is not sent here, and goes again with its id.
     * Who has it drops the copy, also when the id is forgotten and only the row is left.
     */
    @Test
    fun aTextWhoseMarkWasLostGoesAgainAndShowsOnceOnTheOtherPhone() = runTest(timeout = 2.minutes) {
        val air = SimAir(backgroundScope, seed = 5) { testScheduler.currentTime }
        val a = phone("A", "Alex", air, seed = 11)
        val b = phone("B", "Nino", air, seed = 12)
        var again: DefaultLiveAreaRepository? = null
        try {
            await("both in the area") { a.inArea() == 1 && b.inArea() == 1 }
            a.disk.fails = { it.trimStart().startsWith("UPDATE live_message") }
            assertEquals(SendResult.Committed, a.repository.sendText("power bank?", null))
            await("the text on B") { b.texts().isNotEmpty() }
            a.repository.close()
            a.disk.works()

            again = a.startedAgain().also { it.start() }
            fun texts(): Flow<List<ChatMessage>> = again.lines().map { lines -> lines.filterIsInstance<ChatMessage>() }
            air.setInRange("A", "B", false)
            await("A left the area") { b.inArea() == 0 }
            air.setInRange("A", "B", true)
            await("both in the area again") { again.area.first().inArea == 1 && b.inArea() == 1 }
            val lost = texts().first().single()
            assertTrue(lost.notSent)
            b.daos.live.forgetSeenBefore(Long.MAX_VALUE)
            assertEquals(SendResult.Committed, again.sendAgain(lost.key))
            advanceTimeBy(60_000)
            runCurrent()

            assertEquals(listOf(lost.key to false), texts().first().map { it.key to it.notSent })
            assertEquals(listOf(lost.key), b.texts().map { it.key })
        } finally {
            again?.close()
            a.repository.close()
            b.repository.close()
        }
    }

    /** What a chat screen does, and nothing but [ChatRepository], [ChatHistoryRepository] and [LiveAreaRepository] (ADR-044 §8). */
    @Test
    fun theLiveAreaAsAChatOnTwoPhones() = runTest(timeout = 2.minutes) {
        val air = SimAir(backgroundScope, seed = 6) { testScheduler.currentTime }
        val a = phone("A", "Alex", air, seed = 21)
        val b = phone("B", "Nino", air, seed = 22)
        try {
            val (atA, atB) = (a.repository as LiveAreaRepository).chat() to (b.repository as LiveAreaRepository).chat()
            suspend fun Phone.lines(id: ChatId) = history.entriesOf(id)
            suspend fun Phone.messages(id: ChatId) = history.messagesOf(id)
            assertEquals(ChatHeader(atA, ChatKind.Live, nearby = false, inArea = 0), a.chats.chat(atA).first())
            a.daos.identities.setAvatarSeed(0x100501)
            await("both in the area") { a.chats.chat(atA).first()?.inArea == 1 && b.chats.chat(atB).first()?.inArea == 1 }

            assertEquals(SendResult.Committed, a.chats.sendText(atA, "power bank?"))
            await("the text on B") { b.messages(atB).isNotEmpty() }
            val question = b.messages(atB).single()
            assertEquals(SendResult.Committed, b.chats.sendText(atB, "tent 4", question.key))
            await("the reply on A") { a.messages(atA).size == 2 }

            val alex = checkNotNull(question.author)
            assertEquals("Alex" to a.fingerprint.toHex().take(4).uppercase(), alex.name.let { it.nickname to it.code })
            assertEquals(Avatar.Emoji(5, 1), alex.avatar)
            assertTrue(b.lines(atB).any { it is ChatNote.Joined && it.peer.id == alex.id })
            val reply = a.messages(atA).last()
            assertEquals("Nino", reply.author?.name?.nickname)
            assertEquals(QuotedMessage(question.key, "power bank?", mine = true), reply.replyTo)
            val details = checkNotNull(b.chats.messageDetails(atB, question.key))
            assertEquals(a.fingerprint.copyOf(16).toHex(), details.signedBy)
            assertEquals(0, a.daos.messages.openOutbox().size + b.daos.messages.openOutbox().size, "never in the Outbox")

            air.setInRange("A", "B", false)
            await("A left the area") { a.chats.chat(atA).first()?.inArea == 0 }
            assertIs<ChatNote.YouLeft>(a.lines(atA).last())
            assertEquals(SendResult.OutOfArea, a.chats.sendText(atA, "lost?"))
            val lost = a.messages(atA).single { it.text == "lost?" }
            assertTrue(lost.notSent)
            advanceTimeBy(10_000)
            assertEquals(SendResult.OutOfArea, a.chats.sendAgain(atA, lost.key))
            assertEquals(lost, a.messages(atA).last())

            air.setInRange("A", "B", true)
            await("both in the area again") { a.chats.chat(atA).first()?.inArea == 1 && b.chats.chat(atB).first()?.inArea == 1 }
            advanceTimeBy(60_000)
            runCurrent()
            assertTrue(b.messages(atB).none { it.text == "lost?" }, "it does not go by itself")
            assertEquals(SendResult.Committed, a.chats.sendAgain(atA, lost.key))
            await("the message on B") { b.messages(atB).any { it.key == lost.key } }
            assertEquals("lost?", b.messages(atB).last().text)
            val again = a.messages(atA).last()
            assertEquals(lost.key to false, again.key to again.notSent)
            assertTrue(again.at > lost.at)
            advanceTimeBy(60_000)
            runCurrent()
            assertEquals(1, b.messages(atB).count { it.text == "lost?" })
        } finally {
            a.repository.close()
            b.repository.close()
        }
    }

    /** ADR-060: what is here is not shown while its author is blocked, and nothing new of them is stored. */
    @Test
    fun aBlockedAuthorIsNotShownAndTheirNewTextsAreNotStored() = runTest(timeout = 2.minutes) {
        val air = SimAir(backgroundScope, seed = 8) { testScheduler.currentTime }
        val a = phone("A", "Alex", air, seed = 41)
        val b = phone("B", "Nino", air, seed = 42)
        try {
            val (atA, atB) = (a.repository as LiveAreaRepository).chat() to (b.repository as LiveAreaRepository).chat()
            suspend fun shown() = b.history.messagesOf(atB).map { it.text }
            suspend fun found(text: String) = b.history.search(atB, text).first().size
            await("both in the area") { a.inArea() == 1 && b.inArea() == 1 }
            assertEquals(SendResult.Committed, b.chats.sendText(atB, "mine"))
            await("on A") { a.texts().size == 1 }
            assertEquals(SendResult.Committed, a.chats.sendText(atA, "before"))
            await("on B") { shown() == listOf("mine", "before") }
            assertEquals(1, found("before"))

            val alex = TransportPeerId.of(a.fingerprint.copyOf(8))
            b.daos.blocks.block(alex.toBytes(), nowMs = 1)
            assertEquals(listOf("mine"), shown())
            assertEquals(0, found("before"))
            assertTrue(b.history.entriesOf(atB).none { it is ChatNote.Joined })
            assertEquals(SendResult.Committed, a.chats.sendText(atA, "during"))
            advanceTimeBy(30_000)
            runCurrent()

            b.daos.blocks.unblock(alex.toBytes())
            assertEquals(listOf("mine", "before"), shown(), "what came during the block was not stored")
            assertEquals(SendResult.Committed, a.chats.sendText(atA, "after"))
            await("the next one") { shown() == listOf("mine", "before", "after") }
        } finally {
            a.repository.close()
            b.repository.close()
        }
    }

    /** "Message privately" (ADR-046 §10) to somebody this phone never had a session with. */
    @Test
    fun aFirstPrivateMessageWaitsForASession() = runTest(timeout = 2.minutes) {
        val air = SimAir(backgroundScope, seed = 7) { testScheduler.currentTime }
        air.setInRange("A", "B", false)
        val a = phone("A", "Alex", air, seed = 21)
        val b = phone("B", "Nino", air, seed = 22)
        try {
            val nino = TransportPeerId.of(b.fingerprint.copyOf(TransportPeerId.SIZE)).toDomain()
            val chat = checkNotNull(a.chats.privateChat(nino))
            assertEquals(emptyList(), a.chats.chats().first())
            assertEquals(SendResult.Committed, a.chats.sendText(chat, "hello"))
            advanceTimeBy(60_000)
            runCurrent()
            assertEquals(DeliveryStatus.Queued, a.history.messagesOf(chat).single().status)
            assertEquals(1, a.daos.messages.openOutbox().size)
            assertEquals(listOf(chat), a.chats.chats().first().map { it.id }, "it has a message now")

            air.setInRange("A", "B", true)
            await("the message arrived") { a.history.messagesOf(chat).single().status == DeliveryStatus.Delivered }
            val atB = b.chats.chats().first().single()
            assertEquals("hello", b.history.messagesOf(atB.id).single().text)
            assertEquals(chat, a.chats.privateChat(nino), "the session made no second chat")
            assertEquals(1, a.chats.chats().first().size)
            assertEquals(0, a.daos.messages.openOutbox().size)
        } finally {
            a.repository.close()
            b.repository.close()
        }
    }
}
