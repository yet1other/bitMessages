package com.yet1other.bit.messaging.inbox

import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.common.bytes.Decoded
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.database.AppDatabase
import com.yet1other.bit.database.di.DatabaseDaos
import com.yet1other.bit.database.driver.DriverResult
import com.yet1other.bit.mesh.wire.Tlv
import com.yet1other.bit.messaging.MessageId
import com.yet1other.bit.messaging.inner.InnerPayload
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertNotNull
import kotlinx.coroutines.flow.first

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
        var gate: CompletableDeferred<Unit>? = null
        private var nextPacket = 1L

        override fun close() = Unit

        override suspend fun send(to: PeerId, inner: ByteArray): SessionSendResult {
            val sealedIn = epoch
            val on = link // the mesh picks the link when the send is queued
            if (on !in ready()) return SessionSendResult.NoRoute
            gate?.await()
            refuse?.let { return it }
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

    private class Fixture(test: TestScope) {
        val dispatcher = StandardTestDispatcher(test.testScheduler)
        val driver = (inMemoryDatabaseDriverFactory().create(null) as DriverResult.Ok).driver
        val daos = DatabaseDaos.create(
            AppDatabase(driver),
            AppDispatchers(default = dispatcher, io = dispatcher, unconfined = dispatcher),
        )
        /** `LinkManager.links.value.keys`. */
        var ready = setOf(LinkId(1))
        val session = FakeSession { ready }
        val inbox = Inbox(
            CoroutineScope(test.backgroundScope.coroutineContext + dispatcher),
            session,
            daos.chats,
            daos.messages,
            WallClock { 1_800_000_000_000L + test.testScheduler.currentTime },
            readyLinks = { ready },
        ) {}
    }

    private suspend fun TestScope.deliver(f: Fixture) {
        val inner = InnerPayload.encode(InnerPayload.PrivateMessage(message, senderSeq = 1, sentAtMs = 1_800_000_000_000L, text = "hi"))
        f.session.inbound.emit(InboundPayload(peer, hops = 0, ingress = LinkId(1), inner = inner))
        advanceTimeBy(300) // the ack batch is flushed after 200 ms
        runCurrent()
    }

    /** The peer's message arrives and its ack goes out on link 1 (packet 1). */
    private suspend fun TestScope.received(): Fixture {
        val f = Fixture(this)
        runCurrent()
        deliver(f)
        assertEquals(listOf(listOf(message)), f.session.sentAcks)
        return f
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
        f.daos.messages.markChatRead(f.daos.chats.ensurePrivateChat(peer.toBytes(), 0))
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
        f.daos.messages.markChatRead(f.daos.chats.ensurePrivateChat(peer.toBytes(), 0))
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
        f.daos.messages.markChatRead(f.daos.chats.ensurePrivateChat(peer.toBytes(), 0))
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
        f.daos.messages.markChatRead(f.daos.chats.ensurePrivateChat(peer.toBytes(), 0))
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
        f.daos.messages.markChatRead(f.daos.chats.ensurePrivateChat(peer.toBytes(), 0))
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
        f.daos.messages.markChatRead(f.daos.chats.ensurePrivateChat(peer.toBytes(), 0))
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
        f.driver.execute(null, "DELETE FROM message", 0)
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
            advanceTimeBy(10_000)
            runCurrent()

            val c = f.inbox.counters.value
            val byReason = mapOf(
                SessionSendResult.Backpressure to c.acksNotSentBackpressure,
                SessionSendResult.NoRoute to c.acksNotSentNoRoute,
                SessionSendResult.NoSession to c.acksNotSentNoSession,
            )
            assertEquals(byReason.mapValues { (reason, _) -> if (reason == refusal) 1L else 0L }, byReason, "$refusal: its own counter only")
            assertEquals(0, c.acksSent)
            assertEquals(0, f.resent, "no retry before M3")
            assertEquals(1, f.owed())
        }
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
        suspend fun shown() = f.daos.messages.reactions(chat).first().map { it.emoji }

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
            val shown = f.daos.messages.reactions(f.daos.chats.ensurePrivateChat(peer.toBytes(), 0)).first().map { it.emoji }
            assertEquals(if (newer) emptyList() else listOf("👍"), shown, "newer all-unknown set: $newer")
            assertEquals(1, f.inbox.counters.value.earlyReactionsApplied)
        }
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
