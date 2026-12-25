package com.yet1other.bit.messaging.inbox

import com.yet1other.bit.common.state.RandomBytes
import com.yet1other.bit.media.file.DefaultFileStore
import com.yet1other.bit.messaging.file.FileOffers
import com.yet1other.bit.messaging.sim.SimDisk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import com.yet1other.bit.messaging.messagesOf
import com.yet1other.bit.messaging.reactionsOf
import com.yet1other.bit.messaging.readAll
import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.common.bytes.Decoded
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.database.AppDatabase
import com.yet1other.bit.database.di.DatabaseDaos
import com.yet1other.bit.database.driver.DriverResult
import com.yet1other.bit.database.message.MessageDao
import com.yet1other.bit.database.message.MessageStatus
import com.yet1other.bit.database.message.NewOutgoing
import com.yet1other.bit.mesh.wire.Tlv
import com.yet1other.bit.messaging.MessageId
import com.yet1other.bit.messaging.delivery.DeliveryEngine
import com.yet1other.bit.messaging.delivery.DeliveryEvent
import com.yet1other.bit.messaging.inner.InnerPayload
import com.yet1other.bit.messaging.sim.FailingDriver
import com.yet1other.bit.protocol.EstablishedPeer
import com.yet1other.bit.protocol.InboundPayload
import com.yet1other.bit.protocol.PeerCapabilities
import com.yet1other.bit.protocol.SessionCounters
import com.yet1other.bit.protocol.SessionLayer
import com.yet1other.bit.protocol.SessionSendResult
import com.yet1other.bit.testing.inMemoryDatabaseDriverFactory
import com.yet1other.bit.transport.LinkId
import com.yet1other.bit.transport.PeerId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertNotNull

/**
 * Owed DELIVERY_ACKs and link losses (P2): sent again when the link that carried them is gone, rows kept until
 * the hop ack (ADR-028), refusals counted.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class InboxTest {

    private val peer = PeerId(0x1111)
    private val message = MessageId(1, 2)

    /**
     * Hands out packet ids 1, 2, ... on [link]; [gate] holds a send as if the session owner were busy. Like the
     * mesh, it picks only a Ready link ([ready]) and says NoRoute otherwise.
     */
    private class FakeSession(private val ready: () -> Set<LinkId>) : SessionLayer {
        val inbound = MutableSharedFlow<InboundPayload>()
        val sentAcks = mutableListOf<List<MessageId>>()
        val sentReads = mutableListOf<MessageId>()
        /** The read mark each DELIVERY_ACK carried, in [sentAcks] order. */
        val sentAckReads = mutableListOf<MessageId?>()
        var epoch = 1
        var link = LinkId(1)
        var refuse: SessionSendResult? = null

        /** Sends that still go out; then Backpressure. */
        var room: Int? = null
        var tries = 0
        var gate: CompletableDeferred<Unit>? = null
        var failure: Exception? = null
        private var nextPacket = 1L

        override fun close() = Unit

        override suspend fun send(to: PeerId, inner: ByteArray): SessionSendResult {
            val sealedIn = epoch
            val on = link // the mesh picks the link when the send is queued
            if (on !in ready()) return SessionSendResult.NoRoute
            gate?.await()
            tries++
            failure?.let { throw it }
            refuse?.let { return it }
            room?.let { if (it == 0) return SessionSendResult.Backpressure else room = it - 1 }
            val payload = (InnerPayload.decode(inner) as Decoded.Ok).value
            if (payload is InnerPayload.Read) {
                sentReads += payload.readUpTo
                return SessionSendResult.Sent(listOf(nextPacket++), on, sealedIn)
            }
            val ack = payload as InnerPayload.DeliveryAck
            sentAcks += ack.messageIds
            sentAckReads += ack.readUpTo
            return SessionSendResult.Sent(listOf(nextPacket++), on, sealedIn)
        }

        override val received = inbound
        override val established: StateFlow<Set<PeerId>> = MutableStateFlow(emptySet())
        override fun establishedPeer(peer: PeerId) =
            EstablishedPeer(peer, ByteArray(32), ByteArray(32), ByteArray(32), epoch, PeerCapabilities.SUPPORTED)
        override val capabilities = MutableStateFlow(emptyMap<PeerId, PeerCapabilities>())
        override val peers = emptyFlow<EstablishedPeer>()
        override val counters: StateFlow<SessionCounters> = MutableStateFlow(SessionCounters())
    }

    private class Fixture(
        val test: TestScope,
        context: CoroutineContext = EmptyCoroutineContext,
        val wall: WallClock = WallClock { 1_800_000_000_000L + test.testScheduler.currentTime },
    ) {
        var toDelivery: (DeliveryEvent) -> Unit = {}
        val dispatcher = StandardTestDispatcher(test.testScheduler)
        val driver = FailingDriver((inMemoryDatabaseDriverFactory().create(null) as DriverResult.Ok).driver)
        val daos = DatabaseDaos.create(
            AppDatabase(driver),
            AppDispatchers(default = dispatcher, io = dispatcher, unconfined = dispatcher),
        )

        /** Full reads of the owed rows. */
        var reads = 0
        private val counted = object : MessageDao by daos.messages {
            override suspend fun pendingAcks(peer: ByteArray) = daos.messages.pendingAcks(peer).also { reads++ }
        }

        /** `LinkManager.links.value.keys`. */
        var ready = setOf(LinkId(1))
        val session = FakeSession { ready }
        val inbox = Inbox(
            CoroutineScope(test.backgroundScope.coroutineContext + dispatcher + context),
            session,
            daos.chats,
            counted,
            wall,
            readyLinks = { ready },
            applyRead = { from, mark, at -> daos.messages.applyPeerRead(from.toBytes(), mark.toBytes(), at) },
            files = noFiles(daos, wall),
        ) { toDelivery(it) }
    }

    private suspend fun TestScope.deliver(f: Fixture) {
        val inner = InnerPayload.encode(InnerPayload.PrivateMessage(message, senderSeq = 1, sentAtMs = 1_800_000_000_000L, text = "hi"))
        f.session.inbound.emit(InboundPayload(peer, hops = 0, ingress = LinkId(1), inner = inner))
        advanceTimeBy(300) // the ack batch is flushed after 200 ms
        runCurrent()
    }

    /** The peer's message arrives and its ack goes out on link 1 (packet 1). */
    private suspend fun TestScope.received(context: CoroutineContext = EmptyCoroutineContext): Fixture {
        val f = Fixture(this, context)
        runCurrent()
        deliver(f)
        assertEquals(listOf(listOf(message)), f.session.sentAcks)
        return f
    }

    /** §6.3: min(sent_at, received_at), never before an earlier message of the same sender. */
    @Test
    fun aLaterMessageWithAnEarlierClockStaysAfterTheOneBeforeIt() = runTest {
        val f = Fixture(this)
        runCurrent()
        val sent = listOf("first" to 1_800_000_000_000L, "clock went back" to 1_799_999_000_000L, "clock ahead" to 1_900_000_000_000L)
        sent.forEachIndexed { i, (text, at) ->
            val inner = InnerPayload.encode(InnerPayload.PrivateMessage(MessageId(1, i + 1L), senderSeq = i + 1L, sentAtMs = at, text = text))
            f.session.inbound.emit(InboundPayload(peer, hops = 0, ingress = LinkId(1), inner = inner))
            runCurrent()
        }

        val rows = f.daos.messagesOf(f.daos.chats.ensurePrivateChat(peer.toBytes(), 0))
        assertEquals(sent.map { it.first }, rows.map { it.body })
        assertEquals(1_800_000_000_000L, rows[1].sort_key, "the sort key of the message before it")
        assertEquals(1_800_000_000_000L + testScheduler.currentTime, rows[2].sort_key, "not later than its arrival")
    }

    private suspend fun Fixture.owed() = daos.messages.pendingAcks(peer.toBytes()).size

    private val Fixture.resent get() = inbox.counters.value.acksResentOnLinkDrop

    @Test
    fun theLinkThatCarriedAnUnackedAckIsGoneSoTheAckGoesOutAgain() = runTest {
        val f = received()
        f.session.link = LinkId(2)
        f.ready = setOf(LinkId(2))

        f.inbox.linksChanged()
        runCurrent()

        assertEquals(listOf(listOf(message), listOf(message)), f.session.sentAcks)
        assertEquals(1, f.resent)
        assertEquals(1, f.owed(), "ADR-028: the row stays until a DELIVERY_ACK carrying it is hop-acked")

        f.inbox.onHopAck(listOf(2), epoch = 1)
        runCurrent()
        assertEquals(0, f.owed())
    }

    @Test
    fun anotherLinkGoingOrComingChangesNothing() = runTest {
        val f = received()
        f.ready = setOf(LinkId(1), LinkId(3))
        f.inbox.linksChanged()
        runCurrent()
        f.ready = setOf(LinkId(1))
        f.inbox.linksChanged()
        advanceTimeBy(10_000) // past the gone-link check too
        runCurrent()

        assertEquals(1, f.session.sentAcks.size)
        assertEquals(0, f.resent)
        assertEquals(1, f.owed())
    }

    @Test
    fun anAckHopAckedBeforeTheLinkWentIsNotSentAgain() = runTest {
        val f = received()
        f.inbox.onHopAck(listOf(1), epoch = 1)
        runCurrent()
        assertEquals(0, f.owed())

        f.ready = emptySet()
        f.inbox.linksChanged()
        advanceTimeBy(10_000)
        runCurrent()

        assertEquals(1, f.session.sentAcks.size)
        assertEquals(0, f.resent)
    }

    @Test
    fun aReadSealedInAReplacedSessionGoesAgainInTheNewOne() = runTest {
        val f = received()
        f.inbox.onHopAck(listOf(1), epoch = 1) // only the read mark is owed from here on
        runCurrent()
        f.session.capabilities.value = mapOf(peer to PeerCapabilities.SUPPORTED)
        f.daos.readAll(f.daos.chats.ensurePrivateChat(peer.toBytes(), 0))
        f.inbox.readMarked(peer)
        advanceTimeBy(500)
        runCurrent()
        assertEquals(listOf(message), f.session.sentReads)

        f.inbox.sessionEstablished(peer, epoch = 1)
        runCurrent()
        assertEquals(1, f.session.sentReads.size, "on the way in this session: not twice")

        // The peer lost its session and made a new one. The link stays, so no link change brings the READ back.
        f.session.epoch = 2
        f.inbox.sessionEstablished(peer, epoch = 2)
        runCurrent()
        assertEquals(listOf(message, message), f.session.sentReads)

        f.inbox.onHopAck(listOf(3), epoch = 2)
        runCurrent()
        f.inbox.sessionEstablished(peer, epoch = 3)
        runCurrent()
        assertEquals(2, f.session.sentReads.size, "hop-acked: done")
    }

    /** [message] is read, and its READ waits for the session owner until the gate opens. */
    private suspend fun TestScope.readHeld(context: CoroutineContext = EmptyCoroutineContext): Pair<Fixture, CompletableDeferred<Unit>> {
        val f = received(context)
        f.inbox.onHopAck(listOf(1), epoch = 1) // only the read mark is owed from here on
        runCurrent()
        f.session.capabilities.value = mapOf(peer to PeerCapabilities.SUPPORTED)
        runCurrent()
        val gate = CompletableDeferred<Unit>()
        f.session.gate = gate
        f.read()
        return f to gate
    }

    /** The chat is read, and the read timer fires. */
    private suspend fun Fixture.read() {
        daos.readAll(daos.chats.ensurePrivateChat(peer.toBytes(), 0))
        inbox.readMarked(peer)
        test.advanceTimeBy(500)
        test.runCurrent()
    }

    private suspend fun Fixture.owedRead() = daos.messages.owedReadMark(peer.toBytes())?.let(MessageId::of)

    @Test
    fun aReadHeldInItsSendIsNotSentTwice() = runTest {
        val (f, gate) = readHeld()
        f.inbox.readMarked(peer)
        advanceTimeBy(500)
        f.inbox.peerReachable(peer)
        runCurrent()
        f.session.gate = null
        gate.complete(Unit)
        advanceTimeBy(1_000)

        assertEquals(listOf(message), f.session.sentReads)
        f.inbox.onHopAck(listOf(2), epoch = 1)
        runCurrent()
        assertNull(f.owedRead())
    }

    /** The peer came back while the send waited, and nothing asks for the mark after it. */
    @Test
    fun aReadWhoseSendFailedAfterAPathCameGoesAtOnce() = runTest {
        val (f, gate) = readHeld()
        f.inbox.peerReachable(peer)
        runCurrent()
        f.session.gate = null
        f.session.refuse = SessionSendResult.NoSession
        backgroundScope.launch(f.dispatcher) {
            gate.await()
            f.session.refuse = null
        }
        runCurrent()
        gate.complete(Unit)
        runCurrent()
        assertEquals(1, f.inbox.counters.value.acksNotSentNoSession)
        assertEquals(listOf(message), f.session.sentReads)
    }

    @Test
    fun aReadWhoseSendFailedStaysOwedAndGoesWithTheNextPath() = runTest {
        for (refusal in listOf(SessionSendResult.Backpressure, SessionSendResult.NoRoute, SessionSendResult.NoSession)) {
            val (f, gate) = readHeld()
            f.session.refuse = refusal
            gate.complete(Unit)
            advanceTimeBy(60_000)
            // Without a session it waits for the next one. A route that refused it is tried again, less and less often.
            val tries = if (refusal == SessionSendResult.NoSession) 1L..1L else 2L..5L
            val refused = f.inbox.counters.value.let { it.acksNotSentBackpressure + it.acksNotSentNoRoute + it.acksNotSentNoSession }
            assertTrue(refused in tries, "$refusal: $refused tries in a minute")
            assertEquals(message, f.owedRead())

            f.session.refuse = null
            f.inbox.peerReachable(peer)
            runCurrent()
            assertEquals(listOf(message), f.session.sentReads, "$refusal")
        }
    }

    @Test
    fun aReadHeldWhileItsLinkOrSessionWentGoesAgainOnce() = runTest {
        for (sessionToo in listOf(false, true)) {
            val (f, gate) = readHeld()
            f.session.link = LinkId(2)
            f.ready = setOf(LinkId(2)) + if (sessionToo) setOf(LinkId(1)) else emptySet()
            if (sessionToo) {
                f.session.epoch = 2
                f.inbox.sessionEstablished(peer, epoch = 2)
            } else {
                f.inbox.linksChanged()
            }
            runCurrent()
            f.session.gate = null
            gate.complete(Unit)
            runCurrent()
            assertEquals(2, f.session.sentReads.size, "the lost one and the one after it, session: $sessionToo")
            f.inbox.onHopAck(listOf(3), epoch = f.session.epoch)
            runCurrent()
            assertNull(f.owedRead())
        }
    }

    @Test
    fun aNewerMarkDuringTheSendGoesAndIsNotTakenBackWithTheOldOne() = runTest {
        for (failed in listOf(false, true)) {
            val (f, gate) = readHeld()
            val newer = MessageId(1, 9)
            f.session.gate = null
            f.session.inbound.emit(
                InboundPayload(peer, hops = 0, ingress = LinkId(1), inner = InnerPayload.encode(InnerPayload.PrivateMessage(newer, senderSeq = 2, sentAtMs = 1_800_000_000_001L, text = "two"))),
            )
            runCurrent()
            f.read() // its mark rides on the ack or goes as a READ
            fun sentNewer() = f.session.sentReads.count { it == newer } + f.session.sentAckReads.count { it == newer }
            assertEquals(1, sentNewer(), "it does not wait for the old one")

            if (failed) f.session.refuse = SessionSendResult.NoRoute
            gate.complete(Unit)
            runCurrent()
            f.session.refuse = null
            f.inbox.readMarked(peer)
            advanceTimeBy(1_000)
            assertEquals(1, sentNewer(), "still on the way, old one failed: $failed")
            assertEquals(newer, f.owedRead())
        }
    }

    /** ADR-030 amendment 2, item 8: once in each new session, also when the old session's send was still held. */
    @Test
    fun aGivenUpReadHeldWhileANewSessionCameGoesInThatSession() = runTest {
        val f = received()
        givenUpRead(f)
        val gate = CompletableDeferred<Unit>()
        f.session.gate = gate
        f.session.epoch = 2
        f.inbox.sessionEstablished(peer, epoch = 2)
        runCurrent()
        f.session.epoch = 3
        f.inbox.sessionEstablished(peer, epoch = 3)
        runCurrent()
        f.session.gate = null
        gate.complete(Unit)
        runCurrent()
        assertEquals(5, f.session.sentReads.size, "three before, the held one, and the one of the third session")
    }

    @Test
    fun aReadWhoseSendThrewIsOwedAndGoesLater() = runTest {
        val thrown = mutableListOf<Throwable>()
        val job = SupervisorJob()
        val (f, gate) = readHeld(job + CoroutineExceptionHandler { _, e -> thrown += e })
        f.session.failure = IllegalStateException("test")
        gate.complete(Unit)
        runCurrent()
        assertEquals(1, thrown.size)
        assertEquals(message, f.owedRead())

        f.session.failure = null
        f.inbox.peerReachable(peer)
        runCurrent()
        assertEquals(listOf(message), f.session.sentReads)
        f.inbox.onHopAck(listOf(2), epoch = 1)
        runCurrent()
        job.cancel()
    }

    @Test
    fun aReadCancelledInItsSendIsOwedForTheNextRun() = runTest {
        val job = Job()
        val (f, _) = readHeld(job)
        job.cancel()
        runCurrent()
        assertEquals(message, f.owedRead())
        assertEquals(emptyList(), f.session.sentReads)

        f.session.gate = null
        val again = Inbox(
            CoroutineScope(backgroundScope.coroutineContext + f.dispatcher), f.session, f.daos.chats, f.daos.messages,
            WallClock { 1_800_000_000_000L + testScheduler.currentTime }, readyLinks = { f.ready }, applyRead = { _, _, _ -> error("no mark comes") },
            files = noFiles(f.daos, f.wall),
        ) {}
        again.peerReachable(peer)
        runCurrent()
        assertEquals(listOf(message), f.session.sentReads)
    }

    @Test
    fun anAckWhoseSessionWasReplacedWhileItWaitedGoesAgain() = runTest {
        val f = Fixture(this)
        runCurrent()
        val gate = CompletableDeferred<Unit>()
        f.session.gate = gate
        deliver(f)
        f.session.epoch = 2
        f.inbox.sessionEstablished(peer, epoch = 2) // before the old send came back
        gate.complete(Unit)
        runCurrent()

        assertEquals(1, f.owed())
        assertEquals(3, f.session.sentAcks.size, "the old one, the new session's, and the one for the old result")
    }

    @Test
    fun aRelaysEpoch0HopAckNeverClearsADeliveryAckOrReadMarkWeOwe() = runTest {
        // Review 3.5 finding 7, ADR-028 amendment: the relay has the packet, the sender may still never get it.
        val f = received()
        f.inbox.onHopAck(listOf(1), epoch = 0)
        runCurrent()
        assertEquals(1, f.owed(), "the DELIVERY_ACK is still owed")
        f.session.capabilities.value = mapOf(peer to PeerCapabilities.SUPPORTED)
        f.daos.readAll(f.daos.chats.ensurePrivateChat(peer.toBytes(), 0))
        f.inbox.readMarked(peer)
        advanceTimeBy(500)
        runCurrent()
        assertEquals(listOf(message), f.session.sentReads)
        f.inbox.onHopAck(listOf(2), epoch = 0)
        runCurrent()
        assertNotNull(f.daos.messages.owedReadMark(peer.toBytes()), "the read mark is still owed")

        // Still on the way in this session's terms: a new session sends both again.
        f.session.epoch = 2
        f.inbox.sessionEstablished(peer, epoch = 2)
        runCurrent()
        assertEquals(2, f.session.sentAcks.size, "the DELIVERY_ACK again, with the read mark in it (packet 3)")
        f.inbox.onHopAck(listOf(1), epoch = 1)
        runCurrent()
        assertEquals(1, f.owed(), "an ack of another session's packet number settles nothing either")
        f.inbox.onHopAck(listOf(3), epoch = 2)
        runCurrent()
        assertEquals(0, f.owed(), "the peer's own ack in the session that sealed it")
        assertNull(f.daos.messages.owedReadMark(peer.toBytes()))
    }

    @Test
    fun aReadOnlyARelayAckedGoesAgainOnTheEndToEndTimeout() = runTest {
        // Review 3.5 finding 14: no copy of a message brings a READ back, so without this it stays "on the way".
        val f = received()
        f.inbox.onHopAck(listOf(1), epoch = 1)
        runCurrent()
        assertEquals(0, f.owed())
        f.session.capabilities.value = mapOf(peer to PeerCapabilities.SUPPORTED)
        f.daos.readAll(f.daos.chats.ensurePrivateChat(peer.toBytes(), 0))
        f.inbox.readMarked(peer)
        advanceTimeBy(500)
        runCurrent()
        assertEquals(listOf(message), f.session.sentReads)
        f.inbox.onHopAck(listOf(2), epoch = 0) // a relay took it, and lost it
        advanceTimeBy(29_000)
        runCurrent()
        assertEquals(1, f.session.sentReads.size, "not before 30 s after it went")
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(listOf(message, message), f.session.sentReads, "again at 30 s")
        assertEquals(1, f.inbox.counters.value.acksResentUnconfirmed)
        f.inbox.onHopAck(listOf(3), epoch = 1)
        runCurrent()
        assertNull(f.daos.messages.owedReadMark(peer.toBytes()), "the peer's own ack settles it")
        advanceTimeBy(120_000)
        runCurrent()
        assertEquals(2, f.session.sentReads.size, "and nothing goes again")
    }

    @Test
    fun overRelaysOnlyTwoUnconfirmedResendsGo() = runTest {
        // Review 3.5 finding 14: only custody acks ever come (the peer's own hop ack stays at the relay), so the
        // resends stop at UNCONFIRMED_RESENDS = 2, 30 s apart.
        val f = received()
        f.inbox.onHopAck(listOf(1), epoch = 1)
        f.session.capabilities.value = mapOf(peer to PeerCapabilities.SUPPORTED)
        f.daos.readAll(f.daos.chats.ensurePrivateChat(peer.toBytes(), 0))
        f.inbox.readMarked(peer)
        advanceTimeBy(500)
        runCurrent()
        f.inbox.onHopAck(listOf(2), epoch = 0)
        runCurrent()
        advanceTimeBy(30_000)
        runCurrent()
        f.inbox.onHopAck(listOf(3), epoch = 0)
        assertEquals(2, f.session.sentReads.size)
        advanceTimeBy(30_000)
        runCurrent()
        f.inbox.onHopAck(listOf(4), epoch = 0)
        assertEquals(3, f.session.sentReads.size)
        advanceTimeBy(300_000)
        runCurrent()
        assertEquals(3, f.session.sentReads.size, "no third resend")
        assertEquals(2, f.inbox.counters.value.acksResentUnconfirmed)
        assertEquals(1, f.inbox.counters.value.acksGivenUp)
        assertNotNull(f.daos.messages.owedReadMark(peer.toBytes()), "given up, still owed for the next session (item 8)")
    }

    /** A READ of [message] given up after its resends (only custody acks); returns the time of the give-up. */
    private suspend fun TestScope.givenUpRead(f: Fixture): Long {
        f.inbox.onHopAck(listOf(1), epoch = 1) // the DELIVERY_ACK is settled
        f.session.capabilities.value = mapOf(peer to PeerCapabilities.SUPPORTED)
        f.daos.readAll(f.daos.chats.ensurePrivateChat(peer.toBytes(), 0))
        f.inbox.readMarked(peer)
        var waited = 0
        while (f.inbox.counters.value.acksGivenUp == 0L) {
            advanceTimeBy(100)
            runCurrent()
            check(++waited < 2_000)
        }
        assertEquals(3, f.session.sentReads.size)
        return testScheduler.currentTime
    }

    @Test
    fun aGivenUpReadGoesOnceInEachNewSessionAndNeverOnAPathChange() = runTest {
        // ADR-030 amendment 2, item 8, limit 2.
        val f = received()
        givenUpRead(f)
        f.inbox.linksChanged()
        f.inbox.peerReachable(peer)
        advanceTimeBy(600_000)
        runCurrent()
        assertEquals(3, f.session.sentReads.size, "no timer, no path change")
        f.session.epoch = 2
        f.inbox.sessionEstablished(peer, epoch = 2)
        runCurrent()
        assertEquals(4, f.session.sentReads.size, "the first new session")
        f.inbox.linksChanged()
        f.inbox.peerReachable(peer)
        deliver(f) // the peer's message again: its DELIVERY_ACK does not carry the given-up mark
        assertEquals(null, f.session.sentAckReads.last(), "not with an ack")
        advanceTimeBy(600_000)
        runCurrent()
        assertEquals(4, f.session.sentReads.size, "nothing in between, not even a resend")
        f.session.epoch = 3
        f.inbox.sessionEstablished(peer, epoch = 3)
        runCurrent()
        assertEquals(5, f.session.sentReads.size, "the second new session")
        assertEquals(listOf(message), f.session.sentReads.distinct())
    }

    @Test
    fun onlyTheNewestGivenUpReadOfAPeerIsKept() = runTest {
        // ADR-030 amendment 2, item 8, limit 1: a newer mark replaces the older one.
        val f = received()
        givenUpRead(f)
        val newer = MessageId(1, 9)
        f.session.inbound.emit(
            InboundPayload(peer, hops = 0, ingress = LinkId(1), inner = InnerPayload.encode(InnerPayload.PrivateMessage(newer, senderSeq = 2, sentAtMs = 1_800_000_000_001L, text = "two"))),
        )
        advanceTimeBy(300)
        runCurrent()
        f.daos.readAll(f.daos.chats.ensurePrivateChat(peer.toBytes(), 0))
        f.inbox.readMarked(peer)
        var waited = 0
        while (f.inbox.counters.value.acksGivenUp < 2L) { // its READ and its two resends, given up too
            advanceTimeBy(100)
            runCurrent()
            check(++waited < 2_000)
        }
        val before = f.session.sentReads.size
        f.session.epoch = 2
        f.inbox.sessionEstablished(peer, epoch = 2)
        runCurrent()
        assertEquals(listOf(newer), f.session.sentReads.drop(before), "one READ, the newest mark only")
    }

    /** The user scrolls through 20 new messages, ten a second. */
    @Test
    fun marksOfAScrollGoAsOneReadASecondAndTheLastOneAlwaysGoes() = runTest {
        val f = received()
        f.inbox.onHopAck(listOf(1), epoch = 1)
        f.session.capabilities.value = mapOf(peer to PeerCapabilities.SUPPORTED)
        val scrolled = (2L..21L).map { MessageId(1, it) }
        scrolled.forEachIndexed { i, id ->
            val inner = InnerPayload.encode(InnerPayload.PrivateMessage(id, senderSeq = 2L + i, sentAtMs = 1_800_000_000_001L + i, text = "$i"))
            f.session.inbound.emit(InboundPayload(peer, hops = 0, ingress = LinkId(1), inner = inner))
        }
        advanceTimeBy(300)
        runCurrent()
        val chat = f.daos.chats.ensurePrivateChat(peer.toBytes(), 0)

        for (id in scrolled) {
            assertNotNull(f.daos.messages.markReadUpTo(chat, id.toBytes(), tellPeer = true))
            f.inbox.readMarked(peer)
            advanceTimeBy(100)
        }
        assertEquals(2, f.session.sentReads.size, "at 0.4 s and at 1.4 s")
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(3, f.session.sentReads.size)
        assertEquals(scrolled.last(), f.session.sentReads.last())
        assertEquals(f.session.sentReads.distinct(), f.session.sentReads)

        // After a rest the next one goes as soon as any.
        val next = MessageId(1, 99)
        val inner = InnerPayload.encode(InnerPayload.PrivateMessage(next, senderSeq = 30, sentAtMs = 1_800_000_000_900L, text = "next"))
        f.session.inbound.emit(InboundPayload(peer, hops = 0, ingress = LinkId(1), inner = inner))
        advanceTimeBy(300)
        f.daos.messages.markReadUpTo(chat, next.toBytes(), tellPeer = true)
        f.inbox.readMarked(peer)
        advanceTimeBy(500)
        runCurrent()
        assertEquals(next, f.session.sentReads.last())
    }

    /** Virtual time at which the wall clock reads [message]'s `received_at` + [minutes]. */
    private suspend fun Fixture.receivedPlus(minutes: Long): Long =
        assertNotNull(daos.messages.receivedAt(peer.toBytes(), message.toBytes())) - 1_800_000_000_000L + minutes * 60_000L

    @Test
    fun aGivenUpReadIsOwedFor7DaysFromItsMessagesReceivedAt() = runTest {
        // ADR-030 amendment 2, item 8, limit 3 (Ruslan): kept at 6 d 23 h 59 m, gone at 7 d 0 h 1 m after received_at.
        val f = received()
        givenUpRead(f)
        advanceTimeBy(f.receivedPlus(6 * 24 * 60 + 23 * 60 + 59) - testScheduler.currentTime)
        f.session.epoch = 2
        f.inbox.sessionEstablished(peer, epoch = 2)
        runCurrent()
        assertEquals(4, f.session.sentReads.size, "kept at 6 d 23 h 59 m")
        advanceTimeBy(f.receivedPlus(7 * 24 * 60 + 1) - testScheduler.currentTime)
        f.session.epoch = 3
        f.inbox.sessionEstablished(peer, epoch = 3)
        runCurrent()
        assertEquals(4, f.session.sentReads.size, "gone at 7 d 0 h 1 m")
        assertNull(f.daos.messages.owedReadMark(peer.toBytes()), "no longer owed")
    }

    @Test
    fun theLimitHoldsAcrossARestart() = runTest {
        // A new Inbox over the same database knows nothing of the give-up; the mark's message time still decides.
        for ((minutes, sent) in listOf(6L * 24 * 60 + 23 * 60 + 59 to 1, 7L * 24 * 60 + 1 to 0)) {
            val f = received()
            givenUpRead(f)
            advanceTimeBy(f.receivedPlus(minutes) - testScheduler.currentTime)
            val restarted = FakeSession { f.ready }.apply {
                capabilities.value = mapOf(peer to PeerCapabilities.SUPPORTED)
                epoch = 2
            }
            val inbox = Inbox(
                CoroutineScope(backgroundScope.coroutineContext + f.dispatcher),
                restarted,
                f.daos.chats,
                f.daos.messages,
                WallClock { 1_800_000_000_000L + testScheduler.currentTime },
                readyLinks = { f.ready },
                applyRead = { _, _, _ -> error("no mark comes") },
                files = noFiles(f.daos, f.wall),
            ) {}
            runCurrent()
            inbox.sessionEstablished(peer, epoch = 2)
            runCurrent()
            assertEquals(sent, restarted.sentReads.size, "after $minutes min")
        }
    }

    @Test
    fun aMarkWhoseMessageIsGoneIsNoLongerOwed() = runTest {
        val f = received()
        givenUpRead(f)
        f.driver.execute(null, "DELETE FROM private_message", 0)
        f.session.epoch = 2
        f.inbox.sessionEstablished(peer, epoch = 2)
        runCurrent()
        assertEquals(3, f.session.sentReads.size)
        assertNull(f.daos.messages.owedReadMark(peer.toBytes()), "counts as expired")
    }

    @Test
    fun theWipesDatabaseDeleteErasesAGivenUpRead() = runTest {
        // ADR-030 amendment 2, item 8, limit 4: it lives in chat.read_up_to / read_owed (and an in-memory note that
        // ends with the runtime). The wipe deletes the chats; the next session finds nothing to send.
        val f = received()
        givenUpRead(f)
        f.driver.execute(null, "DELETE FROM private_message", 0)
        f.driver.execute(null, "DELETE FROM chat", 0)
        f.session.epoch = 2
        f.inbox.sessionEstablished(peer, epoch = 2)
        runCurrent()
        assertEquals(3, f.session.sentReads.size)
    }

    @Test
    fun anOwedDeliveryAckIsDoneAfterItsTwoResendsAndADuplicateIsStillAcked() = runTest {
        // ADR-030 amendment 2, item 8: the row goes; the sender's next copy of the message gets a fresh ack.
        val f = received()
        f.inbox.onHopAck(listOf(1), epoch = 0)
        advanceTimeBy(30_000)
        runCurrent()
        f.inbox.onHopAck(listOf(2), epoch = 0)
        advanceTimeBy(30_000)
        runCurrent()
        f.inbox.onHopAck(listOf(3), epoch = 0)
        assertEquals(3, f.session.sentAcks.size)
        assertEquals(1, f.owed(), "still owed during the last 30 s")
        advanceTimeBy(30_000)
        runCurrent()
        assertEquals(0, f.owed(), "done after the two resends")
        assertEquals(3, f.session.sentAcks.size, "no third resend")
        deliver(f) // the sender's copy after its end-to-end timeout, same id
        assertEquals(4, f.session.sentAcks.size, "the duplicate gets a fresh DELIVERY_ACK")
        assertEquals(listOf(message), f.session.sentAcks.last())
        assertEquals(1L to 1L, f.inbox.counters.value.let { it.messagesReceived to it.duplicateMessagesReceived }, "stored once")
        // Item 8 review, point 4: bounded. The duplicate brought back exactly one row, which goes after its own two resends.
        assertEquals(1, f.owed(), "one row again")
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(6, f.session.sentAcks.size, "its two resends")
        assertEquals(1, f.owed())
        advanceTimeBy(30_000)
        runCurrent()
        assertEquals(0, f.owed(), "done again")
        advanceTimeBy(300_000)
        runCurrent()
        assertEquals(6, f.session.sentAcks.size, "and nothing more")
    }

    @Test
    fun aDuplicateThatBroughtTheRowBackKeepsItThroughItsOwnTwoResends() = runTest {
        // Item 8 review, point 2: the first ack gives up at 90 s while the duplicate's own ack (sent at 40.5 s) is
        // still on the way; the row goes only when that one gives up, after its own two resends. Only custody acks
        // (epoch 0) come, and they settle nothing, so none are injected.
        val f = received() // packet 1 at 0.2 s
        advanceTimeBy(40_000) // packet 2 (resend 1) at 30.2 s
        deliver(f) // the sender's copy: packet 3 at 40.5 s
        assertEquals(1, f.owed(), "the duplicate leaves exactly one row")
        assertEquals(3, f.session.sentAcks.size)
        // 130 s: the first chain stops at 60.2 s (the duplicate's ack carries X, point 1); resends at 70.5 and 100.5 s.
        advanceTimeBy(89_400)
        assertEquals(1, f.owed(), "the first chain left the row to the duplicate's ack")
        assertEquals(5, f.session.sentAcks.size)
        advanceTimeBy(1_000) // the duplicate's chain gives up at 130.5 s
        assertEquals(0, f.owed())
        assertEquals(3, f.inbox.counters.value.acksResentUnconfirmed, "packets 2, 4 and 5")
        advanceTimeBy(300_000)
        assertEquals(5, f.session.sentAcks.size, "nothing more")
    }

    @Test
    fun eachAckCountsItsOwnResendsNotThoseOfRowsAddedLater() = runTest {
        // Item 8 review, point 1: X's ack goes at 0.2 s, Y comes at 50 s. X's resends carry only X, and X's give-up
        // at 90.2 s leaves Y, whose own chain (50.2, 80.2, 110.2 s) gives up at 140.2 s.
        val f = received()
        advanceTimeBy(49_700) // 50 s
        val y = MessageId(1, 3)
        f.session.inbound.emit(
            InboundPayload(peer, hops = 0, ingress = LinkId(1), inner = InnerPayload.encode(InnerPayload.PrivateMessage(y, senderSeq = 2, sentAtMs = 1_800_000_000_000L, text = "y"))),
        )
        advanceTimeBy(41_000) // 91 s
        runCurrent()
        assertEquals(listOf(message), f.session.sentAcks.filter { message in it }.distinct().single(), "X never rode with Y")
        assertEquals(3, f.session.sentAcks.count { message in it }, "X: once and two resends")
        assertEquals(2, f.session.sentAcks.count { y in it }, "Y: its ack and its first resend so far")
        assertEquals(1, f.owed(), "Y's row stays")
        advanceTimeBy(48_000) // 139 s
        runCurrent()
        assertEquals(3, f.session.sentAcks.count { y in it })
        assertEquals(1, f.owed())
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(0, f.owed(), "Y's own chain gave up")
    }

    @Test
    fun aResendWithNothingLeftToSendIsNotCounted() = runTest {
        // Item 8 review, point 2: the duplicate's ack was hop-acked by the peer, so the first one's timeout finds
        // nothing owed.
        val f = received() // packet 1
        advanceTimeBy(10_000)
        deliver(f) // packet 2
        f.inbox.onHopAck(listOf(2), epoch = 1)
        runCurrent()
        assertEquals(0, f.owed())
        advanceTimeBy(30_000)
        runCurrent()
        assertEquals(2, f.session.sentAcks.size)
        assertEquals(0, f.inbox.counters.value.acksResentUnconfirmed)
    }

    @Test
    fun aHopAckForAnUnknownPacketDeletesNothing() = runTest {
        val f = received()
        f.inbox.onHopAck(listOf(99), epoch = 1)
        runCurrent()
        assertEquals(1, f.owed())
    }

    @Test
    fun aLinkThatWentWhileTheAckWaitedForTheSessionOwnerIsCaught() = runTest {
        val f = received()
        f.inbox.onHopAck(listOf(1), epoch = 1)
        runCurrent()
        // A duplicate of the message: acked again, and the send waits for the session owner.
        val gate = CompletableDeferred<Unit>()
        f.session.gate = gate
        deliver(f)
        assertEquals(1, f.owed(), "the duplicate is owed an ack again")

        f.ready = setOf(LinkId(2)) // link 1 goes while the send is held: nothing in flight on it yet
        f.inbox.linksChanged()
        runCurrent()
        f.session.link = LinkId(2)
        gate.complete(Unit) // the held send returns Sent on link 1, which is gone
        runCurrent()

        assertEquals(3, f.session.sentAcks.size, "first ack, the duplicate's ack, and that one again on link 2")
        assertEquals(1, f.resent)
        assertEquals(1L, f.inbox.counters.value.duplicateMessagesReceived)
    }

    @Test
    fun aLinkThatCameAndWentBetweenTwoSamplesIsCaughtByTheCheck() = runTest {
        // `links` is conflated: {} → {L1} → {} may reach the collector as nothing at all, so no linksChanged.
        val f = received()
        f.ready = setOf(LinkId(2))
        f.session.link = LinkId(2)
        advanceTimeBy(4_000)
        runCurrent()
        assertEquals(1, f.session.sentAcks.size, "not before the check")

        advanceTimeBy(1_500)
        runCurrent()

        assertEquals(2, f.session.sentAcks.size)
        assertEquals(1, f.resent)
        assertEquals(1, f.owed())
    }

    @Test
    fun aRefusedAckIsCountedAndItsRowKept() = runTest {
        for (refusal in listOf(SessionSendResult.Backpressure, SessionSendResult.NoRoute, SessionSendResult.NoSession)) {
            val f = Fixture(this)
            runCurrent()
            f.session.refuse = refusal
            deliver(f)

            val c = f.inbox.counters.value
            val byReason = mapOf(
                SessionSendResult.Backpressure to c.acksNotSentBackpressure,
                SessionSendResult.NoRoute to c.acksNotSentNoRoute,
                SessionSendResult.NoSession to c.acksNotSentNoSession,
            )
            assertEquals(byReason.mapValues { (reason, _) -> if (reason == refusal) 1L else 0L }, byReason, "$refusal: its own counter only")
            assertEquals(0, c.acksSent)
            assertEquals(1, f.owed())
        }
    }

    /** The sender may have this ack from an earlier copy already: then nothing of it comes to ask for another. */
    @Test
    fun anAckThatFoundNoRouteGoesWithTheNextLink() = runTest {
        val f = Fixture(this)
        runCurrent()
        f.ready = emptySet()
        deliver(f)
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(1, f.inbox.counters.value.acksNotSentNoRoute, "no tries without any link")

        f.ready = setOf(LinkId(1))
        f.inbox.linksChanged()
        runCurrent()
        assertEquals(listOf(listOf(message)), f.session.sentAcks)
        f.inbox.onHopAck(listOf(1), epoch = 1)
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(0, f.owed())
        assertEquals(1, f.session.sentAcks.size, "once")
    }

    /** The link was Ready before the refused ack was kept: no link change follows, so a check after 5 s sends it. */
    @Test
    fun anAckRefusedWhileALinkIsReadyGoesAtTheCheck() = runTest {
        for (refusal in listOf(SessionSendResult.Backpressure, SessionSendResult.NoRoute)) {
            val f = Fixture(this)
            runCurrent()
            f.session.refuse = refusal
            deliver(f)
            advanceTimeBy(10_000)
            f.session.refuse = null
            advanceTimeBy(5_000)
            runCurrent()
            assertEquals(listOf(listOf(message)), f.session.sentAcks, "$refusal")
        }
    }

    @Test
    fun withoutASessionNothingIsTriedUntilTheNextOne() = runTest {
        val f = Fixture(this)
        runCurrent()
        f.session.refuse = SessionSendResult.NoSession
        deliver(f)
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(1, f.inbox.counters.value.acksNotSentNoSession)
        f.session.refuse = null
        f.inbox.sessionEstablished(peer, epoch = 1)
        runCurrent()
        assertEquals(listOf(listOf(message)), f.session.sentAcks)
    }

    /** A resend that finds no route keeps its count: still two resends in all, then given up. */
    @Test
    fun aRefusedResendDoesNotStartTheCountAgain() = runTest {
        val f = received()
        f.session.refuse = SessionSendResult.NoRoute
        advanceTimeBy(30_000)
        f.session.refuse = null
        advanceTimeBy(300_000)
        runCurrent()
        assertEquals(3, f.session.sentAcks.size, "the ack and two resends")
        assertEquals(1, f.inbox.counters.value.acksGivenUp)
        assertEquals(0, f.owed())
    }

    private fun Fixture.owe(to: PeerId, count: Int) = repeat(count) { i ->
        driver.execute(null, "INSERT INTO pending_ack(message_id, to_peer, kind, created_at) VALUES (?, ?, 'DELIVERY', ?)", 3) {
            bindBytes(0, MessageId(to.value, i.toLong()).toBytes())
            bindBytes(1, to.toBytes())
            bindLong(2, i.toLong())
        }
    }

    /** Review 2026-12-17, finding 1: a peer that takes nothing costs little, and another peer's ack still goes. */
    @Test
    fun aPeerWith20000RefusedAcksCostsLittleAndDoesNotPushOutAnothersOnlyAck() = runTest {
        val f = Fixture(this)
        val other = PeerId(0x2222)
        f.owe(other, 1)
        f.owe(peer, 20_000)
        f.session.refuse = SessionSendResult.Backpressure
        f.inbox.peerReachable(peer)
        f.inbox.peerReachable(other)
        runCurrent()
        val (reads, tries) = f.reads to f.session.tries
        assertEquals(2 to 2, reads to tries, "one read and one try each, not one per batch")

        advanceTimeBy(10 * 60_000)
        runCurrent()
        assertEquals(reads, f.reads, "the checks read no rows")
        assertEquals(Inbox.MAX_UNSENT_IDS, f.inbox.unsentIds(peer))
        // After 5, 15, 35, 75 and 135 s, then each minute.
        assertTrue(f.session.tries - tries in 2 * 10..2 * 13, "${f.session.tries - tries} tries in 10 minutes")

        // Room for two packets in all: one each.
        f.session.refuse = null
        f.session.room = 2
        repeat(12) {
            if (f.session.sentAcks.size < 2) advanceTimeBy(5_000)
            runCurrent()
        }
        assertEquals(2, f.session.sentAcks.size)
        assertTrue(listOf(MessageId(other.value, 0)) in f.session.sentAcks, "the other peer's ack went")
        assertEquals(reads, f.reads)
    }

    @Test
    fun moreAcksThanFitInMemoryAllGoOnceTheRouteIsBack() = runTest {
        val f = Fixture(this)
        val count = 2 * Inbox.MAX_UNSENT_IDS + 50
        f.owe(peer, count)
        f.session.refuse = SessionSendResult.NoRoute
        f.inbox.peerReachable(peer)
        runCurrent()
        assertEquals(Inbox.MAX_UNSENT_IDS, f.inbox.unsentIds(peer))
        f.session.refuse = null
        f.inbox.linksChanged()
        runCurrent()
        val sent = f.session.sentAcks.flatten()
        assertEquals(count, sent.size, "each once")
        assertEquals(count, sent.toSet().size)
        assertTrue(f.reads <= 4, "${f.reads} reads: one per ${Inbox.MAX_UNSENT_IDS} ids")
        assertEquals(0, f.inbox.unsentIds(peer))
    }

    /** The check reads the rows of the acks past the first [Inbox.MAX_UNSENT_IDS]. Refused there, it goes on for everybody. */
    @Test
    fun aReadRefusedInTheCheckEndsNoCheckAndLosesNoAck() = runTest {
        val f = Fixture(this)
        val other = PeerId(0x2222)
        val count = Inbox.MAX_UNSENT_IDS + 50
        f.owe(peer, count)
        f.owe(other, 1)
        f.session.refuse = SessionSendResult.NoRoute
        f.inbox.peerReachable(peer)
        f.inbox.peerReachable(other)
        runCurrent()

        f.session.refuse = null
        f.driver.fails = { "FROM pending_ack" in it }
        advanceTimeBy(20_000)
        assertTrue(f.inbox.counters.value.databaseFailures > 0)
        assertTrue(listOf(MessageId(other.value, 0)) in f.session.sentAcks, "the other peer's ack went meanwhile")
        assertTrue(f.session.sentAcks.flatten().toSet().size < count)

        f.driver.fails = { false }
        advanceTimeBy(70_000)
        assertEquals(count + 1, f.session.sentAcks.flatten().toSet().size)
        assertEquals(0, f.inbox.unsentIds(peer))
    }

    /** Settled acks keep their rows on a full disk. Read again for the next packets, they must not go once more for each hop ack. */
    @Test
    fun aFullDiskDoesNotSendSettledAcksAgainWhenMoreAreRead() = runTest {
        val f = Fixture(this)
        val count = 2 * Inbox.MAX_UNSENT_IDS + 50
        f.owe(peer, count)
        f.session.refuse = SessionSendResult.NoRoute
        f.inbox.peerReachable(peer)
        runCurrent()

        f.driver.full()
        f.session.refuse = null
        repeat(60) {
            f.session.room = 1
            f.inbox.linksChanged()
            runCurrent()
            f.inbox.onHopAck(listOf(f.session.sentAcks.size.toLong()), epoch = 1)
            runCurrent()
        }
        val sent = f.session.sentAcks.flatten()
        assertEquals(count, sent.toSet().size)
        assertEquals(count, sent.size, "each once")

        f.driver.works()
        advanceTimeBy(130_000)
        assertEquals(0, f.owed())
    }

    /** One entry for what a busy link refused bit by bit: full packets when it goes. */
    @Test
    fun refusedAcksGoTogether() = runTest {
        val f = Fixture(this)
        runCurrent()
        f.session.refuse = SessionSendResult.Backpressure
        repeat(5) { i ->
            val inner = InnerPayload.encode(InnerPayload.PrivateMessage(MessageId(3, i.toLong()), senderSeq = i + 1L, sentAtMs = 1_800_000_000_000L, text = "hi"))
            f.session.inbound.emit(InboundPayload(peer, hops = 0, ingress = LinkId(1), inner = inner))
            advanceTimeBy(300)
            runCurrent()
        }
        f.session.refuse = null
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(listOf((0L..4L).map { MessageId(3, it) }), f.session.sentAcks)
    }

    @Test
    fun aRefusedReadGoesAtTheCheckToo() = runTest {
        val f = received()
        f.inbox.onHopAck(listOf(1), epoch = 1)
        f.session.capabilities.value = mapOf(peer to PeerCapabilities.SUPPORTED)
        f.daos.readAll(f.daos.chats.ensurePrivateChat(peer.toBytes(), 0))
        f.session.refuse = SessionSendResult.Backpressure
        f.inbox.readMarked(peer)
        advanceTimeBy(500)
        runCurrent()
        assertEquals(emptyList(), f.session.sentReads)
        f.session.refuse = null
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(listOf(message), f.session.sentReads)
    }

    @Test
    fun aGivenUpReadRefusedInTheNewSessionStillGoesOnceInIt() = runTest {
        val f = received()
        givenUpRead(f)
        f.session.epoch = 2
        f.session.refuse = SessionSendResult.Backpressure
        f.inbox.sessionEstablished(peer, epoch = 2)
        runCurrent()
        assertEquals(3, f.session.sentReads.size)
        f.session.refuse = null
        advanceTimeBy(600_000)
        runCurrent()
        assertEquals(4, f.session.sentReads.size, "once, with no resend")

        // Refused in one session, sent in the next: what waited from the old one does not send it twice there.
        f.session.epoch = 3
        f.session.refuse = SessionSendResult.Backpressure
        f.inbox.sessionEstablished(peer, epoch = 3)
        runCurrent()
        f.session.refuse = null
        f.session.epoch = 4
        f.inbox.sessionEstablished(peer, epoch = 4)
        advanceTimeBy(600_000)
        runCurrent()
        assertEquals(5, f.session.sentReads.size, "once")
    }

    @Test
    fun aKeptAckStartsItsCountAgainInANewSession() = runTest {
        val f = received()
        advanceTimeBy(35_000) // one resend went
        f.session.refuse = SessionSendResult.Backpressure
        advanceTimeBy(30_000) // the second is refused and kept
        runCurrent()
        assertEquals(2, f.session.sentAcks.size)
        f.session.epoch = 2
        f.inbox.sessionEstablished(peer, epoch = 2)
        runCurrent()
        f.session.refuse = null
        advanceTimeBy(300_000)
        runCurrent()
        assertEquals(2 + 3, f.session.sentAcks.size, "the ack and two resends in the new session")
        assertEquals(0, f.owed())
    }

    /** Nothing that is not stored is acked, and the copy that comes later is. */
    @Test
    fun anEditIsAckedOnceItIsStoredAndNeverWhenItIsBroken() = runTest {
        val f = received()
        val event = MessageId(8, 1)
        suspend fun edit(inner: ByteArray) {
            f.session.inbound.emit(InboundPayload(peer, 0, LinkId(1), inner))
            advanceTimeBy(300)
            runCurrent()
        }
        val chat = f.daos.chats.ensurePrivateChat(peer.toBytes(), 0)
        suspend fun text() = f.daos.messagesOf(chat).single().body
        val good = InnerPayload.encode(InnerPayload.Edit(event, message, version = 7, text = "new"))

        edit(good.copyOf(good.size - 1))
        assertEquals(1, f.inbox.counters.value.malformedPayloads)
        f.driver.full()
        edit(good)
        assertEquals("hi", text())
        assertEquals(1, f.session.sentAcks.size, "only the message")
        assertEquals(1, f.inbox.counters.value.payloadsNotStored)

        f.driver.works()
        edit(good)
        assertEquals("new", text())
        edit(good)
        assertEquals(listOf(listOf(event), listOf(event)), f.session.sentAcks.drop(1), "a copy too")
        assertEquals(1L to 1L, f.inbox.counters.value.let { it.editsApplied to it.editsIgnored })
    }

    /** A peer's reaction set on [message] with any strings, as a newer build may send, and [trailing] bytes too many. */
    private fun set(event: Long, version: Byte, vararg emoji: String, trailing: Int = 0): ByteArray {
        val list = emoji.map { it.encodeToByteArray() }.fold(byteArrayOf(emoji.size.toByte())) { all, e -> all + e.size.toByte() + e }
        return byteArrayOf(InnerPayload.REACTIONS.toByte()) + Tlv.Writer()
            .put(0x81, MessageId(9, event).toBytes()).put(0x82, message.toBytes())
            .put(0x83, ByteArray(7) + version).put(0x84, list + ByteArray(trailing)).toByteArray()
    }

    /** A set with an emoji this build does not know: acked, the resend too, and applied once; a broken one is neither. */
    @Test
    fun aSetWithAnUnknownEmojiIsAppliedOnceAndAckedEachTime() = runTest {
        val f = received()
        suspend fun receive(inner: ByteArray) {
            f.session.sentAcks.clear()
            f.session.inbound.emit(InboundPayload(peer, hops = 0, ingress = LinkId(1), inner = inner))
            advanceTimeBy(300)
            runCurrent()
        }
        val chat = f.daos.chats.ensurePrivateChat(peer.toBytes(), 0)
        suspend fun shown() = f.daos.reactionsOf(chat).map { it.emoji }

        repeat(2) {
            receive(set(event = 1, version = 5, "👍", "unknown"))
            assertEquals(listOf(listOf(MessageId(9, 1))), f.session.sentAcks, "acked, time ${it + 1}")
            assertEquals(listOf("👍"), shown())
        }
        receive(set(event = 2, version = 4, "unknown"))
        assertEquals(listOf(listOf(MessageId(9, 2))), f.session.sentAcks, "an older set is acked")
        assertEquals(listOf("👍"), shown(), "and not applied")
        receive(set(event = 3, version = 6, "unknown"))
        assertEquals(listOf(listOf(MessageId(9, 3))), f.session.sentAcks)
        assertEquals(emptyList(), shown(), "the peer no longer has the older set")
        assertEquals(4, f.inbox.counters.value.unknownReactionsSkipped)
        assertEquals(0, f.inbox.counters.value.malformedPayloads)

        receive(set(event = 4, version = 7, "👍", trailing = 1))
        assertEquals(emptyList(), f.session.sentAcks, "a broken payload is not acked")
        assertEquals(emptyList(), shown())
        assertEquals(1, f.inbox.counters.value.malformedPayloads)
    }

    @Test
    fun aSetHeldForItsMessageLeavesOutTheUnknownEmojiToo() = runTest {
        for (newer in listOf(false, true)) {
            val f = Fixture(this)
            runCurrent()
            suspend fun receive(inner: ByteArray) = f.session.inbound.emit(InboundPayload(peer, hops = 0, ingress = LinkId(1), inner = inner))
            receive(set(event = 1, version = 5, "👍", "unknown"))
            if (newer) receive(set(event = 2, version = 6, "unknown"))
            advanceTimeBy(300)
            runCurrent()
            val events = if (newer) listOf(MessageId(9, 1), MessageId(9, 2)) else listOf(MessageId(9, 1))
            assertEquals(events, f.session.sentAcks.flatten(), "acked before the message is here")
            assertEquals(1, f.inbox.counters.value.earlyReactionsHeld)

            deliver(f)
            val shown = f.daos.reactionsOf(f.daos.chats.ensurePrivateChat(peer.toBytes(), 0)).map { it.emoji }
            assertEquals(if (newer) emptyList() else listOf("👍"), shown, "newer all-unknown set: $newer")
            assertEquals(1, f.inbox.counters.value.earlyReactionsApplied)
        }
    }

    /** The hop ack comes once, and the mark on it is not on the way any more: both are settled later, with no packet more. */
    @Test
    fun anAckWithAMarkWhoseHopAckCannotBeStoredIsSettledLater() = runTest {
        val f = received()
        f.session.capabilities.value = mapOf(peer to PeerCapabilities.SUPPORTED)
        f.daos.readAll(f.daos.chats.ensurePrivateChat(peer.toBytes(), 0))
        f.inbox.peerReachable(peer)
        runCurrent()
        assertEquals(listOf(null, message), f.session.sentAckReads)

        f.driver.fails = { "DELETE FROM pending_ack" in it || "SET read_owed = 0" in it }
        f.inbox.onHopAck(listOf(2), epoch = 1)
        advanceTimeBy(5_000)
        assertEquals(1, f.owed())
        assertEquals(message, f.owedRead())

        f.driver.works()
        advanceTimeBy(60_000)
        assertEquals(0, f.owed())
        assertNull(f.owedRead())
        assertEquals(2, f.session.sentAckReads.size)
    }

    /** The peer sent a message again, so an ack is owed anew: the write that is still to come belongs to the acks before it. */
    @Test
    fun aRowADuplicateBroughtBackStaysUntilItsOwnHopAck() = runTest {
        for (refused in listOf("SET read_owed = 0", "DELETE FROM pending_ack")) {
            val f = received()
            f.session.capabilities.value = mapOf(peer to PeerCapabilities.SUPPORTED)
            f.daos.readAll(f.daos.chats.ensurePrivateChat(peer.toBytes(), 0))
            f.inbox.peerReachable(peer)
            runCurrent()
            f.driver.fails = { refused in it }
            f.inbox.onHopAck(listOf(2), epoch = 1)
            runCurrent()
            val second = MessageId(1, 3)
            val inner = InnerPayload.encode(InnerPayload.PrivateMessage(second, senderSeq = 2, sentAtMs = 1_800_000_000_000L, text = "two"))
            f.session.inbound.emit(InboundPayload(peer, hops = 0, ingress = LinkId(1), inner = inner))
            advanceTimeBy(300)
            f.inbox.onHopAck(listOf(3), epoch = 1)
            runCurrent()

            deliver(f)
            assertEquals(listOf(listOf(message), listOf(message), listOf(second), listOf(message)), f.session.sentAcks)
            f.driver.works()
            advanceTimeBy(5_000)
            assertNull(f.owedRead(), refused)
            assertEquals(1, f.owed(), "$refused: the copy's ack is on the way")

            f.inbox.onHopAck(listOf(4), epoch = 1)
            runCurrent()
            assertEquals(0, f.owed(), refused)
            assertEquals(0, f.inbox.settlingIds(peer), "$refused: nothing is kept of what is written")
        }
    }

    /** Review of the full disk, finding 1: each hop ack brought the next copy, one a second. */
    @Test
    fun aFullDiskSendsNoAckAgainForItsHopAck() = runTest {
        val f = received()
        f.driver.full()
        var hopAcked = 0
        repeat(600) {
            while (hopAcked < f.session.sentAcks.size) f.inbox.onHopAck(listOf((++hopAcked).toLong()), epoch = 1)
            advanceTimeBy(1_000)
        }
        assertEquals(1, f.session.sentAcks.size)
        assertTrue(f.inbox.counters.value.databaseFailures in 10..16, "1 s, 2 s ... 60 s: ${f.inbox.counters.value.databaseFailures}")

        f.driver.works()
        advanceTimeBy(60_000)
        assertEquals(0, f.owed())
    }

    /** A hostile peer sends its messages again in ever new batches: what waits for the disk stays one write for that peer. */
    @Test
    fun aFullDiskKeepsOneWritePerPeerHoweverItsAcksAreBatched() = runTest {
        val f = received()
        val ids = (1L..4L).map { MessageId(5, it) }
        f.driver.fails = { "DELETE FROM pending_ack" in it }
        var hopAcked = 0
        for (batch in 1..15) {
            for (id in ids.filterIndexed { i, _ -> batch shr i and 1 == 1 }) {
                val inner = InnerPayload.encode(InnerPayload.PrivateMessage(id, senderSeq = id.toBytes().last() + 1L, sentAtMs = 1_800_000_000_000L, text = "hi"))
                f.session.inbound.emit(InboundPayload(peer, hops = 0, ingress = LinkId(1), inner = inner))
            }
            advanceTimeBy(300)
            while (hopAcked < f.session.sentAcks.size) f.inbox.onHopAck(listOf((++hopAcked).toLong()), epoch = 1)
            runCurrent()
        }
        assertTrue(f.session.sentAcks.map { it.toSet() }.toSet().size > 10, "many batches: ${f.session.sentAcks.size}")
        advanceTimeBy(10 * 60_000) // the pause is a minute now
        val before = f.inbox.counters.value.databaseFailures
        advanceTimeBy(5 * 60_000)
        assertEquals(5, f.inbox.counters.value.databaseFailures - before, "one try a minute")

        f.driver.works()
        advanceTimeBy(61_000)
        assertEquals(0, f.owed())
    }

    /** The same over a relay, where no hop ack of the peer comes: two resends (ADR-030 amendment 2, item 8), also when their rows cannot go. */
    @Test
    fun aFullDiskDoesNotStartTheResendsOverARelayAnew() = runTest {
        val f = received()
        f.driver.full()
        advanceTimeBy(10 * 60_000)
        assertEquals(3, f.session.sentAcks.size)
        assertEquals(1, f.inbox.counters.value.acksGivenUp)

        f.driver.works()
        advanceTimeBy(60_000)
        assertEquals(0, f.owed())
        assertEquals(3, f.session.sentAcks.size)
    }

    /** A mark older than 7 days is dropped by a write, inside the look for what an ack can carry. */
    @Test
    fun anOldMarkThatCannotBeDroppedHoldsNoAckUp() = runTest {
        val f = received()
        f.inbox.onHopAck(listOf(1), epoch = 1)
        f.session.capabilities.value = mapOf(peer to PeerCapabilities.SUPPORTED)
        f.session.refuse = SessionSendResult.NoRoute
        f.read()
        advanceTimeBy(Inbox.GIVEN_UP_READ_KEPT_MS)
        f.session.refuse = null
        f.driver.fails = { "SET read_owed = 0" in it }
        deliver(f)
        advanceTimeBy(1_000)
        assertEquals(listOf<MessageId?>(null, null), f.session.sentAckReads)
        assertEquals(1, f.inbox.counters.value.databaseFailures)
    }

    /**
     * The mark rides on the ack of "one" and is stored first. The clock runs, as a real one: each look at it is 1 ms later. Two
     * looks, one here and one in delivery, made "one" delivered after the reading, and it stayed Delivered for good.
     */
    @Test
    fun aMarkInTheAckOfAnEarlierTextIsNotOlderThanTheAck() = runTest {
        var looks = 0
        val f = Fixture(this, wall = { 1_800_000_000_000L + testScheduler.currentTime + looks++ })
        val engine = DeliveryEngine(
            CoroutineScope(backgroundScope.coroutineContext + f.dispatcher), f.session, f.daos.messages,
            { testScheduler.currentTime }, f.wall,
        )
        f.toDelivery = { engine.offer(it) }
        f.session.refuse = SessionSendResult.NoRoute // delivery sends nothing here
        val chat = f.daos.chats.ensurePrivateChat(peer.toBytes(), 1)
        val (one, two) = listOf(MessageId(5, 1), MessageId(5, 2))
        for (id in listOf(one, two)) {
            f.daos.messages.insertOutgoing(NewOutgoing(id.toBytes(), chat, peer.toBytes(), "a", 1, Long.MAX_VALUE, MessageStatus.SENDING))
            engine.offer(DeliveryEvent.Enqueued(id, peer))
        }
        runCurrent()
        suspend fun status(id: MessageId) = f.daos.messagesOf(chat).single { it.message_id.contentEquals(id.toBytes()) }.status

        f.driver.fails = { "UPDATE outbox SET state = 'DONE'" in it }
        f.session.inbound.emit(InboundPayload(peer, 0, LinkId(1), InnerPayload.encode(InnerPayload.DeliveryAck(listOf(one), readUpTo = two))))
        runCurrent()
        assertEquals("READ", status(two), "the mark came first")
        assertTrue(status(one) != "READ")

        f.driver.fails = { false }
        advanceTimeBy(5_000)
        assertEquals("READ", status(one))
    }

    /** Reads that fail bring everything again once they work, also a given-up READ, which only a new session asks for. */
    @Test
    fun aGivenUpReadOfANewSessionGoesOnceTheRowsCanBeRead() = runTest {
        val f = received()
        givenUpRead(f)
        val sent = f.session.sentReads.size
        f.driver.fails = { it.trimStart().startsWith("SELECT") }
        f.session.epoch = 2
        f.inbox.sessionEstablished(peer, epoch = 2)
        advanceTimeBy(5_000)
        assertEquals(sent, f.session.sentReads.size)

        f.driver.works()
        advanceTimeBy(5_000)
        assertEquals(sent + 1, f.session.sentReads.size)
    }

    /** It was acked when it came, so the peer does not send it again. */
    @Test
    fun aHeldSetThatCannotBeStoredWithItsMessageIsStoredLater() = runTest {
        val f = Fixture(this)
        runCurrent()
        f.session.inbound.emit(InboundPayload(peer, hops = 0, ingress = LinkId(1), inner = set(event = 1, version = 5, "👍")))
        advanceTimeBy(300)
        f.driver.fails = { "INSERT INTO reaction" in it }
        deliver(f)
        advanceTimeBy(60_000)
        suspend fun shown() = f.daos.reactionsOf(f.daos.chats.ensurePrivateChat(peer.toBytes(), 0)).map { it.emoji }
        assertEquals(emptyList(), shown())
        assertTrue(f.inbox.counters.value.databaseFailures > 1)

        f.driver.works()
        advanceTimeBy(60_000)
        assertEquals(listOf("👍"), shown())
        assertEquals(1, f.inbox.counters.value.earlyReactionsApplied)
    }

    @Test
    fun typingThatCameOverARelayIsDropped() = runTest {
        val f = Fixture(this)
        runCurrent()
        val start = InnerPayload.encode(InnerPayload.Typing(true))

        f.session.inbound.emit(InboundPayload(peer, hops = 1, ingress = LinkId(1), inner = start))
        runCurrent()
        assertEquals(emptySet(), f.inbox.typing.value, "typing is told only over a direct link")

        f.session.inbound.emit(InboundPayload(peer, hops = 0, ingress = LinkId(1), inner = start))
        runCurrent()
        assertEquals(setOf(peer), f.inbox.typing.value)
    }
}

/** No file comes here: FileSimTest has them. */
private fun noFiles(daos: DatabaseDaos, wall: WallClock): FileOffers {
    val random = RandomBytes { error("no file") }
    return FileOffers(daos.files, DefaultFileStore(SimDisk(), random, wall, Dispatchers.Unconfined), { true }, wall, random, Mutex()) { error("no file") }
}
