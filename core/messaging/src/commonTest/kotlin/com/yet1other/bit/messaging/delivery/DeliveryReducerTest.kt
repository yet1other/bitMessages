package com.yet1other.bit.messaging.delivery

import com.yet1other.bit.messaging.MessageId
import com.yet1other.bit.protocol.SessionSendResult
import com.yet1other.bit.transport.LinkId
import com.yet1other.bit.transport.PeerId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DeliveryReducerTest {

    private val sam = PeerId(7)
    private val other = PeerId(8)
    private val linkA = LinkId(1)
    private val linkB = LinkId(2)
    private val reducer = DeliveryReducer()
    private fun id(n: Int) = MessageId(0, n.toLong())
    private fun sent(vararg packets: Long, link: LinkId = linkA, epoch: Int = 0) = SessionSendResult.Sent(packets.toList(), link, epoch)

    private class Run(val reducer: DeliveryReducer, var state: DeliveryState) {
        val effects = mutableListOf<DeliveryEffect>()
        fun on(vararg events: DeliveryEvent) = apply {
            events.forEach { e -> reducer.reduce(state, e).also { state = it.state; effects += it.effects } }
        }
        fun take() = effects.toList().also { effects.clear() }
        fun status(id: MessageId) = state.entries[id]?.status
    }

    private fun run() = Run(reducer, DeliveryState())

    /** Reachable, enqueued, transmitted on [linkA] as packet [packet] and out of the queue; effects cleared. */
    private fun written(n: Int = 1, packet: Long = 100L + n) = run().on(
        DeliveryEvent.Reachable(setOf(sam)),
        DeliveryEvent.Enqueued(id(n), sam),
        DeliveryEvent.Transmitted(id(n), sent(packet)),
        DeliveryEvent.Written(packet),
    ).also { it.take() }

    @Test
    fun enqueuedWithoutAPathIsQueued() {
        val r = run().on(DeliveryEvent.Enqueued(id(1), sam))

        assertEquals(DeliveryStatus.Queued, r.status(id(1)))
        assertEquals(listOf(DeliveryEffect.Persist(id(1), DeliveryStatus.Queued)), r.take())
    }

    @Test
    fun enqueuedWithAPathIsSendingAndTransmitted() {
        val r = run().on(DeliveryEvent.Reachable(setOf(sam)), DeliveryEvent.Enqueued(id(1), sam))

        assertEquals(DeliveryStatus.Sending, r.status(id(1)))
        assertTrue(DeliveryEffect.Transmit(id(1), sam) in r.take())
    }

    @Test
    fun writtenStaysSendingUntilTheHopAckThenSentThenDelivered() {
        val r = run().on(DeliveryEvent.Reachable(setOf(sam)), DeliveryEvent.Enqueued(id(1), sam)).also { it.take() }

        r.on(DeliveryEvent.Transmitted(id(1), sent(99)))
        assertEquals(DeliveryStatus.Sending, r.status(id(1)), "written is not Sent (ADR-028)")
        assertEquals(listOf(DeliveryEffect.Persist(id(1), DeliveryStatus.Sending, 99)), r.take(), "no timer while queued")

        r.on(DeliveryEvent.Written(99))
        assertEquals(listOf(DeliveryEffect.StartTimer(DeliveryTimer.HopAckTimeout(id(1)), 5_000)), r.take())

        r.on(DeliveryEvent.HopAcked(listOf(99)))
        assertEquals(DeliveryStatus.Sent, r.status(id(1)))
        assertEquals(
            listOf(
                DeliveryEffect.CancelTimer(DeliveryTimer.HopAckTimeout(id(1))),
                DeliveryEffect.Persist(id(1), DeliveryStatus.Sent),
                DeliveryEffect.StartTimer(DeliveryTimer.AckTimeout(id(1)), 30_000),
            ),
            r.take(),
        )

        r.on(DeliveryEvent.Acked(listOf(id(1)), from = sam))
        assertTrue(r.state.entries.isEmpty(), "Delivered is terminal")
        assertTrue(DeliveryEffect.Persist(id(1), DeliveryStatus.Delivered) in r.take())
    }

    @Test
    fun aStopPutsWhatHasNoHopAckBackToQueuedAndIsTheLastWordOfTheRun() {
        val r = written(1)
        r.on(DeliveryEvent.Enqueued(id(2), sam), DeliveryEvent.Transmitted(id(2), sent(102)), DeliveryEvent.HopAcked(listOf(102))).take()
        assertEquals(DeliveryStatus.Sent, r.status(id(2)))

        r.on(DeliveryEvent.Stopped)
        assertEquals(
            listOf(DeliveryEffect.Persist(id(1), DeliveryStatus.Queued), DeliveryEffect.Finish),
            r.take(),
            "a Sent one stays Sent",
        )
        r.on(DeliveryEvent.Timer(DeliveryTimer.HopAckTimeout(id(1))), DeliveryEvent.Transmitted(id(1), sent(5)), DeliveryEvent.LinkDropped(linkA))
        assertEquals(emptyList(), r.take())
    }

    @Test
    fun aFragmentedMessageIsSentOnlyWhenEveryPacketIsHopAcked() {
        val r = run().on(DeliveryEvent.Reachable(setOf(sam)), DeliveryEvent.Enqueued(id(1), sam))
        r.on(DeliveryEvent.Transmitted(id(1), sent(1, 2, 3))).take()

        r.on(DeliveryEvent.HopAcked(listOf(1, 3)))
        assertEquals(DeliveryStatus.Sending, r.status(id(1)))
        assertEquals(setOf(2L), r.state.entries.getValue(id(1)).unacked)

        r.on(DeliveryEvent.HopAcked(listOf(2)))
        assertEquals(DeliveryStatus.Sent, r.status(id(1)))
    }

    @Test
    fun aLinkDropRequeuesUnackedMessagesAtOnceAndKeepsHopAckedOnesSent() {
        val r = run().on(DeliveryEvent.Reachable(setOf(sam)))
        (1..3).forEach { r.on(DeliveryEvent.Enqueued(id(it), sam)) }
        r.on(
            DeliveryEvent.Transmitted(id(1), sent(11)),
            DeliveryEvent.Transmitted(id(2), sent(12)),
            DeliveryEvent.Transmitted(id(3), sent(13, link = linkB)),
            DeliveryEvent.HopAcked(listOf(11)),
        ).take()

        r.on(DeliveryEvent.LinkDropped(linkA))

        assertEquals(DeliveryStatus.Sent, r.status(id(1)), "the next phone has it")
        assertEquals(DeliveryStatus.Queued, r.status(id(2)), "requeued at once; it waits for a route")
        assertEquals(DeliveryStatus.Sending, r.status(id(3)), "another link")
        assertEquals(linkB, r.state.entries.getValue(id(3)).link)
        val effects = r.take()
        assertTrue(DeliveryEffect.Persist(id(2), DeliveryStatus.Queued) in effects)
        assertTrue(effects.none { it is DeliveryEffect.Transmit }, "not into a session that is about to close")
        assertTrue(effects.none { it is DeliveryEffect.StartTimer }, "no retry timer (3.6): a wake-up")
        assertTrue(DeliveryEffect.CancelTimer(DeliveryTimer.HopAckTimeout(id(2))) in effects)
        assertEquals(1, r.state.requeuedOnLinkDrop)

        r.on(DeliveryEvent.RouteChanged)
        assertTrue(DeliveryEffect.Transmit(id(2), sam) in r.take(), "the peer is still reachable: sent on the wake-up")
        r.on(DeliveryEvent.RouteChanged)
        assertTrue(r.take().none { it is DeliveryEffect.Transmit }, "once")
    }

    @Test
    fun aLinkDropWithoutAPathLeavesItQueued() {
        val r = written()
        r.on(DeliveryEvent.Reachable(emptySet()))
        assertEquals(DeliveryStatus.Sending, r.status(id(1)), "written: waits for the hop ack or the link drop")

        r.on(DeliveryEvent.LinkDropped(linkA))

        assertEquals(DeliveryStatus.Queued, r.status(id(1)))
        assertTrue(r.take().none { it is DeliveryEffect.Transmit })
    }

    @Test
    fun aNewSessionLeavesSentMessagesSent() {
        // ADR-028: a hop ack now comes after the recipient opened the packet, so Sent survives a session change.
        val r = written()
        r.on(DeliveryEvent.HopAcked(listOf(101))).take()

        r.on(DeliveryEvent.SessionEstablished(sam, epoch = 9))

        assertEquals(DeliveryStatus.Sent, r.status(id(1)))
        assertTrue(r.take().none { it is DeliveryEffect.Transmit })
    }

    @Test
    fun aNewSessionResealsOnlyAttemptsOfAnotherEpoch() {
        val r = run().on(DeliveryEvent.Reachable(setOf(sam)), DeliveryEvent.Enqueued(id(1), sam), DeliveryEvent.Enqueued(id(2), sam))
        r.on(
            DeliveryEvent.Transmitted(id(1), sent(7, epoch = 1)),
            DeliveryEvent.Transmitted(id(2), sent(8, epoch = 2)),
        ).take()

        r.on(DeliveryEvent.SessionEstablished(sam, epoch = 2))

        assertEquals(listOf(DeliveryEffect.Transmit(id(1), sam)), r.take().filterIsInstance<DeliveryEffect.Transmit>(), "only the epoch-1 attempt")
        r.on(DeliveryEvent.SessionEstablished(other, epoch = 5))
        assertTrue(r.take().isEmpty(), "another peer's session changes nothing")
    }

    @Test
    fun aHopAckOfAnotherEpochIsDroppedByItsField() {
        val r = run().on(DeliveryEvent.Reachable(setOf(sam)), DeliveryEvent.Enqueued(id(1), sam))
        r.on(DeliveryEvent.Transmitted(id(1), sent(7, epoch = 3))).take()

        r.on(DeliveryEvent.HopAcked(listOf(7), epoch = 4))
        assertEquals(DeliveryStatus.Sending, r.status(id(1)), "opened in another session: not this attempt")

        r.on(DeliveryEvent.HopAcked(listOf(7), epoch = 3))
        assertEquals(DeliveryStatus.Sent, r.status(id(1)))
    }

    @Test
    fun aRelaysCustodyAckCountsOnlyForAnAttemptOverRelaysAndShowsSentNotDelivered() {
        // ADR-028 amendment 2026-12-13.
        val direct = run().on(DeliveryEvent.Reachable(setOf(sam)), DeliveryEvent.Enqueued(id(1), sam))
        direct.on(DeliveryEvent.Transmitted(id(1), sent(7, epoch = 3)), DeliveryEvent.Written(7)).take()
        direct.on(DeliveryEvent.HopAcked(listOf(7), epoch = 0))
        assertEquals(DeliveryStatus.Sending, direct.status(id(1)), "sent to the recipient's own link: epoch 0 is no ack")

        val relayed = run().on(DeliveryEvent.Reachable(setOf(sam)), DeliveryEvent.Enqueued(id(1), sam))
        relayed.on(DeliveryEvent.Transmitted(id(1), SessionSendResult.Sent(listOf(7), linkA, 3, direct = false)), DeliveryEvent.Written(7)).take()
        relayed.on(DeliveryEvent.HopAcked(listOf(7), epoch = 0))
        assertEquals(DeliveryStatus.Sent, relayed.status(id(1)), "a relay has it")
        assertEquals(DeliveryEffect.StartTimer(DeliveryTimer.AckTimeout(id(1)), 30_000), relayed.take().last(), "the end-to-end timeout runs on")
        assertTrue(DeliveryEffect.Persist(id(1), DeliveryStatus.Delivered) !in relayed.effects)

        // The recipient never opened it: a new session seals it again; a Sent that the recipient opened stays.
        val opened = run().on(DeliveryEvent.Reachable(setOf(sam)), DeliveryEvent.Enqueued(id(2), sam))
        opened.on(DeliveryEvent.Transmitted(id(2), sent(8, epoch = 3)), DeliveryEvent.HopAcked(listOf(8), epoch = 3)).take()
        relayed.on(DeliveryEvent.SessionEstablished(sam, epoch = 4))
        assertTrue(DeliveryEffect.CancelTimer(DeliveryTimer.AckTimeout(id(1))) in relayed.take())
        assertEquals(DeliveryStatus.Sending, relayed.status(id(1)), "transmitted again")
        opened.on(DeliveryEvent.SessionEstablished(sam, epoch = 4))
        assertEquals(DeliveryStatus.Sent, opened.status(id(2)))
    }

    @Test
    fun anAttemptOverSeveralLinksGoesBackToQueuedOnlyWhenTheLastOneDrops() {
        // 3.6: toward relays an attempt goes on every Ready link; one of those neighbors may still have it.
        val r = run().on(DeliveryEvent.Reachable(setOf(sam)), DeliveryEvent.Enqueued(id(1), sam))
        r.on(DeliveryEvent.Transmitted(id(1), SessionSendResult.Sent(listOf(7), linkA, 3, links = listOf(linkA, linkB), direct = false)), DeliveryEvent.Written(7))
        r.take()
        r.on(DeliveryEvent.LinkDropped(linkA))
        assertEquals(DeliveryStatus.Sending, r.status(id(1)), "linkB still carries it")
        assertEquals(setOf(linkB), r.state.entries.getValue(id(1)).links)
        assertTrue(r.take().none { it is DeliveryEffect.Persist }, "nothing written")
        assertEquals(0, r.state.requeuedOnLinkDrop)
        r.on(DeliveryEvent.LinkDropped(linkB))
        assertEquals(1, r.state.requeuedOnLinkDrop, "the last one")
        assertTrue(DeliveryEffect.Persist(id(1), DeliveryStatus.Queued) in r.take())

        // The hop ack from either link ends it.
        val s = run().on(DeliveryEvent.Reachable(setOf(sam)), DeliveryEvent.Enqueued(id(2), sam))
        s.on(DeliveryEvent.Transmitted(id(2), SessionSendResult.Sent(listOf(8), linkA, 3, links = listOf(linkA, linkB), direct = false)), DeliveryEvent.Written(8))
        s.on(DeliveryEvent.LinkDropped(linkA), DeliveryEvent.HopAcked(listOf(8), epoch = 0, link = linkB))
        assertEquals(DeliveryStatus.Sent, s.status(id(2)))
    }

    @Test
    fun retryTimesGrowWithTheRelaysOnTheRouteUpToTheirCaps() {
        // 3.6: end-to-end timeout 30 s + 10 s per relay, at most 120 s; backoff + 10 s per relay, at most 5 min.
        assertEquals(listOf(30_000L, 40_000L, 90_000L), listOf(0, 1, 6).map(DeliveryLimits::ackTimeoutMs))
        assertEquals(listOf(5_000L, 15_000L, 65_000L, 120_000L), listOf(0, 1, 6).map { DeliveryLimits.retryMs(1, it) } + DeliveryLimits.retryMs(3, 6))
        assertEquals(300_000L, DeliveryLimits.retryMs(4, 6))

        val r = run().on(DeliveryEvent.Reachable(setOf(sam), relays = mapOf(sam to 6)), DeliveryEvent.Enqueued(id(1), sam))
        r.on(DeliveryEvent.Transmitted(id(1), SessionSendResult.Sent(listOf(7), linkA, 3, direct = false)), DeliveryEvent.Written(7)).take()
        r.on(DeliveryEvent.HopAcked(listOf(7), epoch = 0))
        assertTrue(DeliveryEffect.StartTimer(DeliveryTimer.AckTimeout(id(1)), 90_000) in r.take(), "6 relays")
        r.on(DeliveryEvent.Timer(DeliveryTimer.AckTimeout(id(1))))
        assertTrue(DeliveryEffect.StartTimer(DeliveryTimer.Retry(id(1)), 65_000) in r.take(), "first backoff, 6 relays")
    }

    @Test
    fun aForgedRelayCountGivesTheSameTimesAsTheLongestRoute() {
        // Review 3.6 finding 5: a route has at most MAX_TTL - 1 = 6 relays; a count of 30 is forged.
        assertEquals(6, DeliveryLimits.MAX_RELAYS)
        for (forged in listOf(7, 30, 1_000, Int.MAX_VALUE)) {
            assertEquals(DeliveryLimits.ackTimeoutMs(6), DeliveryLimits.ackTimeoutMs(forged), "ack timeout, $forged")
            for (attempts in 0..4) assertEquals(DeliveryLimits.retryMs(attempts, 6), DeliveryLimits.retryMs(attempts, forged), "retry $attempts, $forged")
        }
        assertEquals(DeliveryLimits.ackTimeoutMs(0), DeliveryLimits.ackTimeoutMs(-30))
        assertEquals(DeliveryLimits.retryMs(1, 0), DeliveryLimits.retryMs(1, Int.MIN_VALUE))

        // Through the reducer: the timers of a peer announced at 30 relays are those of 6.
        val r = run().on(DeliveryEvent.Reachable(setOf(sam), relays = mapOf(sam to 30)), DeliveryEvent.Enqueued(id(1), sam))
        r.on(DeliveryEvent.Transmitted(id(1), SessionSendResult.Sent(listOf(7), linkA, 3, direct = false)), DeliveryEvent.Written(7)).take()
        r.on(DeliveryEvent.HopAcked(listOf(7), epoch = 0))
        assertTrue(DeliveryEffect.StartTimer(DeliveryTimer.AckTimeout(id(1)), 90_000) in r.take(), "ack timeout of 6 relays")
        r.on(DeliveryEvent.Timer(DeliveryTimer.AckTimeout(id(1))))
        assertTrue(DeliveryEffect.StartTimer(DeliveryTimer.Retry(id(1)), 65_000) in r.take(), "backoff of 6 relays")
    }

    @Test
    fun aTransmitResultForALinkThatDroppedMeanwhileIsNotAnAttempt() {
        // Review 3.6 finding 3: LinkDropped(L1) comes between the Transmit effect and its Transmitted result.
        val r = run().on(DeliveryEvent.Reachable(setOf(sam)), DeliveryEvent.Enqueued(id(1), sam))
        assertTrue(DeliveryEffect.Transmit(id(1), sam) in r.take())
        r.on(DeliveryEvent.LinkDropped(linkA), DeliveryEvent.RouteChanged, DeliveryEvent.Transmitted(id(1), sent(7)))
        val effects = r.take()
        assertTrue(r.state.entries.getValue(id(1)).link == null, "no attempt recorded on the dead link")
        assertTrue(DeliveryEffect.Persist(id(1), DeliveryStatus.Queued) in effects || DeliveryEffect.Transmit(id(1), sam) in effects, "requeued: $effects")

        // Over two links, one of them already gone: the attempt stays on the live one only.
        val s = run().on(DeliveryEvent.Reachable(setOf(sam)), DeliveryEvent.Enqueued(id(2), sam)).also { it.take() }
        s.on(DeliveryEvent.LinkDropped(linkA), DeliveryEvent.Transmitted(id(2), SessionSendResult.Sent(listOf(8), linkA, 3, links = listOf(linkA, linkB), direct = false)))
        assertEquals(setOf(linkB), s.state.entries.getValue(id(2)).links)
        assertEquals(linkB, s.state.entries.getValue(id(2)).link)
        s.on(DeliveryEvent.LinkDropped(linkB))
        assertEquals(DeliveryStatus.Queued, s.status(id(2)), "its last live link dropped")
    }

    @Test
    fun theTimerStartsWhenTheLastPacketLeavesTheQueue() {
        val r = run().on(DeliveryEvent.Reachable(setOf(sam)), DeliveryEvent.Enqueued(id(1), sam))
        r.on(DeliveryEvent.Transmitted(id(1), sent(1, 2, 3))).take()

        r.on(DeliveryEvent.Written(1), DeliveryEvent.Written(2))
        assertTrue(r.take().isEmpty(), "packet 3 is still queued behind other data")
        r.on(DeliveryEvent.Written(3))
        assertEquals(listOf(DeliveryEffect.StartTimer(DeliveryTimer.HopAckTimeout(id(1)), 5_000)), r.take())
    }

    @Test
    fun repeatedHopAckTimeoutsBackOffAndAHopAckResetsThem() {
        val r = written(packet = 1)
        r.on(DeliveryEvent.Timer(DeliveryTimer.HopAckTimeout(id(1))), DeliveryEvent.Transmitted(id(1), sent(2)), DeliveryEvent.Written(2))
        assertTrue(DeliveryEffect.StartTimer(DeliveryTimer.HopAckTimeout(id(1)), 10_000) in r.take())
        r.on(DeliveryEvent.Timer(DeliveryTimer.HopAckTimeout(id(1))), DeliveryEvent.Transmitted(id(1), sent(3)), DeliveryEvent.Written(3))
        assertTrue(DeliveryEffect.StartTimer(DeliveryTimer.HopAckTimeout(id(1)), 20_000) in r.take())
        r.on(DeliveryEvent.Timer(DeliveryTimer.HopAckTimeout(id(1))), DeliveryEvent.Transmitted(id(1), sent(4)), DeliveryEvent.Written(4))
        assertTrue(DeliveryEffect.StartTimer(DeliveryTimer.HopAckTimeout(id(1)), 20_000) in r.take(), "capped at 20 s")

        r.on(DeliveryEvent.HopAcked(listOf(4)))
        assertEquals(0, r.state.entries.getValue(id(1)).hopTimeouts)
    }

    @Test
    fun noHopAckIn5SecondsSendsAgain() {
        val r = written()

        r.on(DeliveryEvent.Timer(DeliveryTimer.HopAckTimeout(id(1))))

        assertEquals(DeliveryStatus.Sending, r.status(id(1)))
        assertTrue(DeliveryEffect.Transmit(id(1), sam) in r.take())
        assertEquals(1, r.state.hopAckTimeouts)
    }

    @Test
    fun aDeliveryAckBeforeTheHopAckDelivers() {
        val r = written()

        r.on(DeliveryEvent.Acked(listOf(id(1)), sam))

        assertTrue(r.state.entries.isEmpty())
        val effects = r.take()
        assertTrue(DeliveryEffect.CancelTimer(DeliveryTimer.HopAckTimeout(id(1))) in effects)
        assertTrue(DeliveryEffect.Persist(id(1), DeliveryStatus.Delivered) in effects)
    }

    @Test
    fun aLateHopAckForAnOlderAttemptDoesNothing() {
        val r = written(packet = 1)
        r.on(DeliveryEvent.Timer(DeliveryTimer.HopAckTimeout(id(1))), DeliveryEvent.Transmitted(id(1), sent(2))).take()

        r.on(DeliveryEvent.HopAcked(listOf(1)))

        assertEquals(DeliveryStatus.Sending, r.status(id(1)), "packet ids are per attempt")
        assertTrue(r.take().isEmpty())
    }

    @Test
    fun noAckIn30SecondsSendsAgainWithBackoffWhileThePathExists() {
        val r = written()
        r.on(DeliveryEvent.HopAcked(listOf(101))).take()

        for (wait in listOf(5_000L, 15_000L, 60_000L, 300_000L, 300_000L)) {
            r.on(DeliveryEvent.Timer(DeliveryTimer.AckTimeout(id(1))))
            assertEquals(DeliveryStatus.Queued, r.status(id(1)))
            assertEquals(
                listOf(
                    DeliveryEffect.Persist(id(1), DeliveryStatus.Queued),
                    DeliveryEffect.Doubt(sam), // the session layer decides whether a handshake goes beside the session
                    DeliveryEffect.StartTimer(DeliveryTimer.Retry(id(1)), wait),
                ),
                r.take(),
            )
            r.resend(1)
        }

        // A reachability change starts the backoff again, also for an entry that is Sent at that moment.
        r.on(DeliveryEvent.Reachable(emptySet()), DeliveryEvent.Reachable(setOf(sam))).take()
        r.on(DeliveryEvent.Timer(DeliveryTimer.AckTimeout(id(1))))
        assertTrue(DeliveryEffect.StartTimer(DeliveryTimer.Retry(id(1)), 5_000) in r.take())
        // And it releases one that waits for its backoff.
        r.on(DeliveryEvent.Reachable(emptySet()), DeliveryEvent.Reachable(setOf(sam)))
        assertTrue(DeliveryEffect.Transmit(id(1), sam) in r.take())
    }

    /** The retry timer of entry [n] fires, and the peer hop-acks the new attempt. */
    private fun Run.resend(n: Int) {
        on(DeliveryEvent.Timer(DeliveryTimer.Retry(id(n))))
        assertTrue(DeliveryEffect.Transmit(id(n), sam) in take(), "entry $n goes again")
        hopAck(n)
    }

    private fun Run.hopAck(n: Int) {
        val packet = 1_000L * n + state.entries.getValue(id(n)).attempts
        on(DeliveryEvent.Transmitted(id(n), sent(packet)), DeliveryEvent.HopAcked(listOf(packet)))
        take()
    }

    private fun Run.transmits() = take().filterIsInstance<DeliveryEffect.Transmit>().map { it.id }

    @Test
    fun entriesThePeerNeverAcksLeaveMostOfTheWindowToNewerOnes() {
        val r = run().on(DeliveryEvent.Reachable(setOf(sam)))
        (1..16).forEach { r.on(DeliveryEvent.Enqueued(id(it), sam)); r.hopAck(it) }
        (17..40).forEach { r.on(DeliveryEvent.Enqueued(id(it), sam)) }
        assertEquals(emptyList(), r.transmits(), "the window is full")

        val sentInOrder = (1..16).flatMap { r.on(DeliveryEvent.Timer(DeliveryTimer.AckTimeout(id(it)))).transmits() }
        assertEquals((17..32).map(::id), sentInOrder, "every slot goes to the next text, in their order")
        (17..32).forEach { r.hopAck(it) }
        (1..16).forEach { r.on(DeliveryEvent.Timer(DeliveryTimer.Retry(id(it)))) }
        assertEquals(emptyList(), r.transmits())

        r.on(DeliveryEvent.Acked((17..32).map(::id), sam))
        assertEquals((1..4).map(::id) + (33..40).map(::id), r.transmits(), "four overdue entries and every newer one")

        r.on(DeliveryEvent.Enqueued(id(41), sam))
        assertEquals(listOf(id(41)), r.transmits(), "at once")

        r.on(DeliveryEvent.SessionEstablished(sam, epoch = 0), DeliveryEvent.Reachable(emptySet()), DeliveryEvent.Reachable(setOf(sam)))
        assertEquals(emptyList(), r.transmits(), "a new session does not give them the whole window again")

        r.hopAck(1)
        r.on(DeliveryEvent.Timer(DeliveryTimer.AckTimeout(id(1))))
        assertEquals(listOf(id(5)), r.transmits(), "the slot of one that waits goes to the next overdue entry")
    }

    @Test
    fun aSentMessageWaitsForTheEndToEndTimeoutAfterALinkDrop() {
        val r = written()
        r.on(DeliveryEvent.HopAcked(listOf(101)), DeliveryEvent.LinkDropped(linkA), DeliveryEvent.Reachable(emptySet())).take()
        assertEquals(DeliveryStatus.Sent, r.status(id(1)), "the ack may still come")

        r.on(DeliveryEvent.Timer(DeliveryTimer.AckTimeout(id(1))))

        assertEquals(DeliveryStatus.Queued, r.status(id(1)))
        assertEquals(listOf(DeliveryEffect.Persist(id(1), DeliveryStatus.Queued)), r.take())

        r.on(DeliveryEvent.Reachable(setOf(sam)))
        assertTrue(DeliveryEffect.Transmit(id(1), sam) in r.take(), "no backoff: no path explains the missing ack")
        assertEquals(false, r.state.entries.getValue(id(1)).overdue)
    }

    /**
     * Review 2026-12-13, finding 1: [stuck] older entries are never acked, the peer reconnects every [everyMs] (which
     * restarts each backoff), and a text misses its first ack. Runs the reducer with its timers; a hop ack takes
     * 100 ms, the text's second ack 1 s. Returns how long the text took, or null after 2 h.
     */
    private fun deliveryTime(stuck: Int, everyMs: Long, offsetMs: Long): Long? {
        val text = id(1_000)
        var state = DeliveryState()
        var now = 0L
        var packet = 0L
        var textSends = 0
        val timers = mutableMapOf<DeliveryTimer, Long>()
        val later = mutableListOf<kotlin.Pair<Long, DeliveryEvent>>()
        fun offer(event: DeliveryEvent) {
            val queue = ArrayDeque(listOf(event))
            while (queue.isNotEmpty()) {
                val next = reducer.reduce(state, queue.removeFirst())
                state = next.state
                for (effect in next.effects) when (effect) {
                    is DeliveryEffect.StartTimer -> timers[effect.timer] = now + effect.delayMs
                    is DeliveryEffect.CancelTimer -> timers.remove(effect.timer)
                    is DeliveryEffect.Transmit -> {
                        val sent = ++packet
                        queue += DeliveryEvent.Transmitted(effect.id, sent(sent))
                        later += now + 100 to DeliveryEvent.HopAcked(listOf(sent))
                        if (effect.id == text && ++textSends == 2) later += now + 1_000 to DeliveryEvent.Acked(listOf(text), sam)
                    }
                    is DeliveryEffect.Persist, is DeliveryEffect.Doubt, DeliveryEffect.Finish -> Unit
                }
            }
        }
        offer(DeliveryEvent.Reachable(setOf(sam)))
        (1..stuck).forEach { offer(DeliveryEvent.Enqueued(id(it), sam)) }
        val enqueuedAt = 2 * everyMs + offsetMs
        while (now < enqueuedAt + 2 * 3_600_000L) {
            now += 100
            if (now == enqueuedAt) offer(DeliveryEvent.Enqueued(text, sam))
            later.filter { it.first <= now }.also { later -= it.toSet() }.forEach { offer(it.second) }
            timers.filterValues { it <= now }.keys.forEach { timers -= it; offer(DeliveryEvent.Timer(it)) }
            if (now % everyMs == 0L) {
                offer(DeliveryEvent.Reachable(emptySet()))
                offer(DeliveryEvent.Reachable(setOf(sam)))
            }
            if (now > enqueuedAt && text !in state.entries) return now - enqueuedAt
        }
        return null
    }

    @Test
    fun aTextThatMissedOneAckIsNotStarvedByOlderEntriesThatAreNeverAcked() {
        for (stuck in listOf(8, 12, 16)) for (everyMs in listOf(60_000L, 120_000L)) {
            val times = (0 until everyMs step 10_000).map { deliveryTime(stuck, everyMs, it) }
            assertTrue(times.all { it != null && it <= 120_000 }, "$stuck stuck, reconnect every $everyMs ms: $times")
        }
    }

    @Test
    fun aQueuedMessageGoesWhenThePeerBecomesReachable() {
        val r = run().on(DeliveryEvent.Enqueued(id(1), sam)).also { it.take() }

        r.on(DeliveryEvent.Reachable(setOf(other)))
        assertEquals(DeliveryStatus.Queued, r.status(id(1)), "another peer is not a path")

        r.on(DeliveryEvent.Reachable(setOf(other, sam)))
        assertEquals(DeliveryStatus.Sending, r.status(id(1)))
        assertTrue(DeliveryEffect.Transmit(id(1), sam) in r.take())
    }

    @Test
    fun noSessionOrNoRouteQueuesWithBackoffAndDoesNotSpin() {
        for (result in listOf(SessionSendResult.NoRoute, SessionSendResult.NoSession)) {
            val r = run().on(DeliveryEvent.Reachable(setOf(sam)), DeliveryEvent.Enqueued(id(1), sam)).also { it.take() }

            r.on(DeliveryEvent.Transmitted(id(1), result))

            assertEquals(DeliveryStatus.Queued, r.status(id(1)))
            val effects = r.take()
            assertTrue(DeliveryEffect.StartTimer(DeliveryTimer.Retry(id(1)), 5_000) in effects)
            assertTrue(effects.none { it is DeliveryEffect.Transmit }, "the stale reachability must not resend at once")

            r.on(DeliveryEvent.Timer(DeliveryTimer.Retry(id(1))))
            assertTrue(DeliveryEffect.Transmit(id(1), sam) in r.take(), "the backoff timer retries")
        }
    }

    @Test
    fun anEventThePeerDoesNotTakeWaitsForItsNextSessionWithNoTimerOrWrite() {
        val r = run().on(DeliveryEvent.Reachable(setOf(sam)), DeliveryEvent.Enqueued(id(1), sam)).also { it.take() }

        r.on(DeliveryEvent.Parked(id(1)))
        assertEquals(emptyList(), r.take(), "no retry timer, no Persist")
        assertEquals(false, r.state.entries.getValue(id(1)).transmitting)

        r.on(DeliveryEvent.Reachable(emptySet()), DeliveryEvent.Reachable(setOf(sam)))
        assertEquals(emptyList(), r.take(), "a reachability change is not a new handshake")

        r.on(DeliveryEvent.Enqueued(id(2), sam))
        assertTrue(DeliveryEffect.Transmit(id(2), sam) in r.take(), "it holds no window slot")

        r.on(DeliveryEvent.SessionEstablished(sam, epoch = 1))
        assertEquals(listOf(DeliveryEffect.Transmit(id(1), sam)), r.take(), "the next session may announce the feature")
    }

    @Test
    fun aParkedEventGoesWhenThePeersNewSessionComesBeforeItsPath() {
        val r = run().on(DeliveryEvent.Reachable(setOf(sam)), DeliveryEvent.Enqueued(id(1), sam), DeliveryEvent.Parked(id(1)))
        r.on(DeliveryEvent.Reachable(emptySet())).also { it.take() }

        r.on(DeliveryEvent.SessionEstablished(sam, epoch = 1))
        assertTrue(r.take().none { it is DeliveryEffect.Transmit }, "no path yet")

        r.on(DeliveryEvent.Reachable(setOf(sam)))
        assertTrue(DeliveryEffect.Transmit(id(1), sam) in r.take())
    }

    @Test
    fun backpressureKeepsSendingAndRetriesAfterASecond() {
        val r = run().on(DeliveryEvent.Reachable(setOf(sam)), DeliveryEvent.Enqueued(id(1), sam)).also { it.take() }

        r.on(DeliveryEvent.Transmitted(id(1), SessionSendResult.Backpressure))
        assertEquals(DeliveryStatus.Sending, r.status(id(1)))
        assertEquals(listOf(DeliveryEffect.StartTimer(DeliveryTimer.Retry(id(1)), 1_000)), r.take())

        r.on(DeliveryEvent.Timer(DeliveryTimer.Retry(id(1))))
        assertEquals(listOf(DeliveryEffect.Transmit(id(1), sam)), r.take())
    }

    @Test
    fun theWindowCountsWrittenSentAndTransmittingMessagesPerPeer() {
        val r = run().on(DeliveryEvent.Reachable(setOf(sam)))
        (1..20).forEach { r.on(DeliveryEvent.Enqueued(id(it), sam)) }

        assertEquals(DeliveryLimits.WINDOW, r.take().count { it is DeliveryEffect.Transmit })
        assertTrue(r.state.entries.values.all { it.status == DeliveryStatus.Sending })

        r.on(DeliveryEvent.Transmitted(id(1), sent(1)), DeliveryEvent.HopAcked(listOf(1)))
        assertTrue(r.take().none { it is DeliveryEffect.Transmit }, "written and Sent still count")

        r.on(DeliveryEvent.Acked(listOf(id(1)), sam))
        assertEquals(listOf(DeliveryEffect.Transmit(id(17), sam)), r.take().filterIsInstance<DeliveryEffect.Transmit>())
    }

    private fun Run.sentNow() = take().filterIsInstance<DeliveryEffect.Transmit>().map { it.id }

    @Test
    fun partsTakeAFewSlotsAndATextGoesAtOnceBesideThem() {
        val parts = (1..20).map { id(it) }
        val r = run().on(DeliveryEvent.Reachable(setOf(sam)), DeliveryEvent.SendNow(listOf(id(50)) + parts, sam, parts.toSet()))
        assertEquals(listOf(id(50)) + parts.take(DeliveryLimits.PART_WINDOW), r.sentNow())

        r.on(DeliveryEvent.Enqueued(id(60), sam))
        assertEquals(listOf(id(60)), r.sentNow())

        r.on(DeliveryEvent.Acked(listOf(id(1), id(50)), sam))
        assertEquals(listOf(id(5)), r.sentNow(), "one part for one part")
    }

    @Test
    fun aRestoredTextGoesBeforeThePartsThatWereThereFirst() {
        val r = run().on(
            DeliveryEvent.Restored((1..20).map { RestoredEntry(id(it), sam, sent = false, part = true) } + RestoredEntry(id(60), sam, sent = false)),
        )
        r.take()
        r.on(DeliveryEvent.Reachable(setOf(sam)))
        assertEquals(listOf(id(60)) + (1..DeliveryLimits.PART_WINDOW).map { id(it) }, r.sentNow())
    }

    /** The peer deleted the photo, say: its parts are never acked. They keep out neither the parts of another one nor an overdue text. */
    @Test
    fun partsThatAreNeverAckedTakeHalfOfTheirSlots() {
        val r = run().on(DeliveryEvent.Reachable(setOf(sam)))
        val lost = (1..4).map { id(it) }
        r.on(DeliveryEvent.SendNow(lost, sam, lost.toSet()))
        lost.forEachIndexed { n, part ->
            r.on(DeliveryEvent.Transmitted(part, sent(n + 1L)), DeliveryEvent.HopAcked(listOf(n + 1L)), DeliveryEvent.Timer(DeliveryTimer.AckTimeout(part)))
        }
        r.take()
        val next = (11..14).map { id(it) }
        lost.forEach { r.on(DeliveryEvent.Timer(DeliveryTimer.Retry(it))) }
        assertEquals(DeliveryLimits.OVERDUE_PART_WINDOW, r.sentNow().size)

        r.on(DeliveryEvent.SendNow(next, sam, next.toSet()))
        assertEquals(next.take(DeliveryLimits.PART_WINDOW - DeliveryLimits.OVERDUE_PART_WINDOW), r.sentNow())
    }

    @Test
    fun restoredEntriesResumeAfterARestart() {
        val r = run().on(
            DeliveryEvent.Restored(listOf(RestoredEntry(id(1), sam, sent = false), RestoredEntry(id(2), sam, sent = true))),
        )
        assertEquals(DeliveryStatus.Queued, r.status(id(1)), "unwritten or written without a hop ack: send again")
        assertEquals(DeliveryStatus.Sent, r.status(id(2)), "hop-acked before the restart: wait for the end-to-end ack")
        val effects = r.take()
        assertTrue(DeliveryEffect.StartTimer(DeliveryTimer.AckTimeout(id(2)), 30_000) in effects)
        assertTrue(DeliveryEffect.Persist(id(1), DeliveryStatus.Queued) in effects)

        r.on(DeliveryEvent.Reachable(setOf(sam)))
        assertEquals(listOf(DeliveryEffect.Transmit(id(1), sam)), r.take().filterIsInstance<DeliveryEffect.Transmit>())
    }

    @Test
    fun anAckFromAnotherPeerOrForAnUnknownIdChangesNothing() {
        val r = written()

        r.on(DeliveryEvent.Acked(listOf(id(1)), from = other), DeliveryEvent.Acked(listOf(id(5)), from = sam))

        assertEquals(DeliveryStatus.Sending, r.status(id(1)))
        assertTrue(r.take().isEmpty())
    }

    @Test
    fun anAckWhileASecondWriteIsOutDeliversAndTheLateResultIsIgnored() {
        val r = written()
        r.on(DeliveryEvent.Timer(DeliveryTimer.HopAckTimeout(id(1)))).take()

        r.on(DeliveryEvent.Acked(listOf(id(1)), sam), DeliveryEvent.Transmitted(id(1), sent(2)))

        assertTrue(r.state.entries.isEmpty())
        assertEquals(0, r.state.unexpectedEvents)
        assertEquals(1, r.take().count { it == DeliveryEffect.Persist(id(1), DeliveryStatus.Delivered) })
    }

    @Test
    fun aDuplicateEnqueueIsCountedNotApplied() {
        val r = run().on(DeliveryEvent.Enqueued(id(1), sam), DeliveryEvent.Enqueued(id(1), sam))

        assertEquals(1, r.state.unexpectedEvents)
        assertEquals(1, r.state.entries.size)
    }

    @Test
    fun replayGivesTheSameStateAndEffects() {
        val events = listOf(
            DeliveryEvent.Restored(listOf(RestoredEntry(id(9), sam, sent = true))),
            DeliveryEvent.Reachable(setOf(sam)), DeliveryEvent.Enqueued(id(1), sam),
            DeliveryEvent.Transmitted(id(1), sent(3)), DeliveryEvent.HopAcked(listOf(3)),
            DeliveryEvent.Timer(DeliveryTimer.AckTimeout(id(9))), DeliveryEvent.LinkDropped(linkA),
            DeliveryEvent.Acked(listOf(id(1)), sam),
        )
        val a = run().on(*events.toTypedArray())
        val b = run().on(*events.toTypedArray())

        assertEquals(a.state, b.state)
        assertEquals(a.take(), b.take())
    }

    // --- ADR-031 item 3: hop-ack timeouts on a link with no hop ack -----------------------------------------

    @Test
    fun aCancelledEntryLeavesWithItsTimersAndFreesItsWindowSlot() {
        val r = written(1)
        repeat(DeliveryLimits.WINDOW - 1) { r.on(DeliveryEvent.Enqueued(id(10 + it), sam)) }
        r.on(DeliveryEvent.Enqueued(id(99), sam)).take()
        assertTrue(DeliveryEffect.Transmit(id(99), sam) !in r.take(), "the window is full")

        r.on(DeliveryEvent.Cancelled(listOf(id(1))))

        assertEquals(null, r.status(id(1)))
        val effects = r.take()
        assertTrue(DeliveryEffect.CancelTimer(DeliveryTimer.HopAckTimeout(id(1))) in effects)
        assertTrue(DeliveryEffect.CancelTimer(DeliveryTimer.Retry(id(1))) in effects)
        assertTrue(DeliveryEffect.Transmit(id(99), sam) in effects, "the freed slot goes to the next entry")
        assertTrue(effects.none { it is DeliveryEffect.Persist && it.id == id(1) }, "the Outbox entry is already DONE")
        // The transmit of a cancelled entry that was still out changes nothing.
        val before = r.state
        r.on(DeliveryEvent.Transmitted(id(1), sent(500)))
        assertEquals(before, r.state)
    }

    private fun Run.timeOut(n: Int) = on(DeliveryEvent.Timer(DeliveryTimer.HopAckTimeout(id(n))))

    /** After a timeout the entry is requeued and transmitted again: write it again on [link] as [packet]. */
    private fun Run.rewrite(n: Int, packet: Long, link: LinkId = linkA) =
        on(DeliveryEvent.Transmitted(id(n), sent(packet, link = link)), DeliveryEvent.Written(packet))

    @Test
    fun aLinkWithHopAcksCountsNoTimeouts() {
        val r = written(1, packet = 101).on(DeliveryEvent.HopAcked(listOf(101), link = linkA))
        r.on(DeliveryEvent.Enqueued(id(2), sam), DeliveryEvent.Transmitted(id(2), sent(102)), DeliveryEvent.Written(102))

        r.timeOut(2).rewrite(2, 103).timeOut(2)

        assertEquals(2, r.state.hopAckTimeouts, "the timeouts happened")
        val acks = r.state.linkAcks
        assertEquals(LinkAcks(hopAcks = 1, timeoutsWithoutHopAck = 0, timeoutsInARow = 2), acks.recent[linkA])
        assertEquals(0, acks.maxTimeoutsWithoutHopAck)
        assertEquals(0, acks.openMaxTimeoutsWithoutHopAck)

        r.on(DeliveryEvent.LinkDropped(linkA))
        assertEquals(0, r.state.linkAcks.linksEndedWithoutHopAck)
    }

    @Test
    fun aLinkWithTimeoutsAndNoHopAckCountsThem() {
        val r = written(1, packet = 101)
        r.timeOut(1).rewrite(1, 102).timeOut(1).rewrite(1, 103).timeOut(1)

        val acks = r.state.linkAcks
        assertEquals(LinkAcks(hopAcks = 0, timeoutsWithoutHopAck = 3, timeoutsInARow = 3), acks.recent[linkA])
        assertEquals(3, acks.openMaxTimeoutsWithoutHopAck)
        assertEquals(3, acks.maxTimeoutsWithoutHopAck)
        assertEquals(0, acks.linksEndedWithoutHopAck, "not ended yet")

        // The link ends; the next one hop-acks at once.
        r.on(DeliveryEvent.LinkDropped(linkA))
        r.on(DeliveryEvent.Reachable(setOf(sam))).rewrite(1, 104, link = linkB)
        r.on(DeliveryEvent.HopAcked(listOf(104), link = linkB))

        val after = r.state.linkAcks
        assertEquals(1, after.linksEndedWithoutHopAck)
        assertEquals(0, after.openMaxTimeoutsWithoutHopAck, "linkB has its hop ack; linkA has ended")
        assertEquals(3, after.maxTimeoutsWithoutHopAck, "the maximum stays")
        assertEquals(DeliveryStatus.Sent, r.status(id(1)), "counting changes no delivery behavior")
    }

    @Test
    fun aTimeoutAfterTheFirstHopAckOfTheLinkIsNotCounted() {
        val r = written(1, packet = 101).timeOut(1) // 1 counted: no hop ack yet
        r.on(DeliveryEvent.HopAcked(listOf(999), link = linkA)) // any hop ack on the link, even for another packet
        r.rewrite(1, 102).timeOut(1)

        assertEquals(LinkAcks(hopAcks = 1, timeoutsWithoutHopAck = 1, timeoutsInARow = 1), r.state.linkAcks.recent[linkA])
        r.on(DeliveryEvent.LinkDropped(linkA))
        assertEquals(0, r.state.linkAcks.linksEndedWithoutHopAck, "it had a hop ack")
    }

    @Test
    fun onlyRecentLinksAreKept() {
        var stats = LinkAckStats()
        repeat(LinkAckStats.RECENT + 10) { stats = stats.timedOut(LinkId(it.toLong() + 1)) }

        assertEquals(LinkAckStats.RECENT, stats.recent.size)
        assertEquals(LinkId(11), stats.recent.keys.first(), "the least recently updated went")
        assertEquals(LinkId(LinkAckStats.RECENT + 10L), stats.recent.keys.last())
        assertEquals(1, stats.maxTimeoutsWithoutHopAck)
    }

    @Test
    fun aLinkThatStopsHopAckingAfterWorkingCountsTimeoutsInARow() {
        // The M3 case of check C: hop acks came, then they stop. "Without any hop ack" stays 0; "in a row" counts.
        val r = written(1, packet = 101).on(DeliveryEvent.HopAcked(listOf(101), link = linkA))
        r.on(DeliveryEvent.Enqueued(id(2), sam), DeliveryEvent.Transmitted(id(2), sent(102)), DeliveryEvent.Written(102))
        r.timeOut(2).rewrite(2, 103).timeOut(2).rewrite(2, 104).timeOut(2)

        var acks = r.state.linkAcks
        assertEquals(0, acks.openMaxTimeoutsWithoutHopAck)
        assertEquals(3, acks.openMaxTimeoutsInARow)
        assertEquals(3, acks.maxTimeoutsInARow)

        // A hop ack on the link ends the run; the maximum stays.
        r.rewrite(2, 105).on(DeliveryEvent.HopAcked(listOf(105), link = linkA))
        acks = r.state.linkAcks
        assertEquals(0, acks.openMaxTimeoutsInARow)
        assertEquals(3, acks.maxTimeoutsInARow)
        assertEquals(DeliveryStatus.Sent, r.status(id(2)), "counting changes no delivery behavior")
    }

    @Test
    fun aHealthyLinkHasNoTimeoutsInARow() {
        val r = run().on(DeliveryEvent.Reachable(setOf(sam)))
        for (n in 1..5) {
            val packet = 200L + n
            r.on(
                DeliveryEvent.Enqueued(id(n), sam),
                DeliveryEvent.Transmitted(id(n), sent(packet)),
                DeliveryEvent.Written(packet, atMs = n * 1_000L),
                DeliveryEvent.HopAcked(listOf(packet), link = linkA, atMs = n * 1_000L + 150),
            )
        }
        val acks = r.state.linkAcks
        assertEquals(LinkAcks(hopAcks = 5), acks.recent[linkA])
        assertEquals(listOf(0L, 0L, 0L, 0L), listOf(acks.openMaxTimeoutsInARow, acks.maxTimeoutsInARow, acks.openMaxTimeoutsWithoutHopAck, acks.maxTimeoutsWithoutHopAck))
        val latency = r.state.hopAckLatency
        assertEquals(150, latency.maxMs)
        assertEquals(5, latency.under1s)
        assertEquals(emptyMap(), latency.pending)
    }

    @Test
    fun hopAckLatencyGoesFromTheWriteToTheHopAckIntoItsBucket() {
        var l = HopAckLatency()
        l = l.written(1, atMs = 0).written(2, atMs = 0).written(3, atMs = 0).written(4, atMs = 0).written(5, atMs = 0)
        l = l.written(1, atMs = 500) // a second Written of the same packet keeps the first time
        l = l.hopAcked(listOf(1), atMs = 999)
            .hopAcked(listOf(2), atMs = 1_000)
            .hopAcked(listOf(3, 99), atMs = 7_000) // 99: never written here (another packet), ignored
            .hopAcked(listOf(4), atMs = 12_500)
            .hopAcked(listOf(4), atMs = 13_000) // a repeated hop ack counts once

        assertEquals(listOf(1L, 1L, 1L, 1L), listOf(l.under1s, l.from1to5s, l.from5to10s, l.over10s))
        assertEquals(12_500, l.maxMs)
        assertEquals(mapOf(5L to 0L), l.pending, "5 is still waiting")
    }

    @Test
    fun aLateHopAckOfARequeuedAttemptIsStillMeasured() {
        // The hop-ack timeout requeued the attempt at 5 s; its hop ack comes at 6 s: 6 s, not lost from the data.
        val r = run().on(
            DeliveryEvent.Reachable(setOf(sam)),
            DeliveryEvent.Enqueued(id(1), sam),
            DeliveryEvent.Transmitted(id(1), sent(301)),
            DeliveryEvent.Written(301, atMs = 0),
        )
        r.timeOut(1)
        r.on(DeliveryEvent.HopAcked(listOf(301), link = linkA, atMs = 6_000))

        assertEquals(6_000, r.state.hopAckLatency.maxMs)
        assertEquals(1, r.state.hopAckLatency.from5to10s)
    }

    @Test
    fun theLatencyKeepsOnlyRecentPacketsWithoutAHopAck() {
        var l = HopAckLatency()
        repeat(HopAckLatency.PENDING + 20) { l = l.written(it.toLong(), atMs = 0) }

        assertEquals(HopAckLatency.PENDING, l.pending.size)
        assertEquals(20L, l.pending.keys.first())
        assertEquals(20, l.unmeasured, "every evicted write time is counted")
        val acked = l.hopAcked(listOf(0), atMs = 100)
        assertEquals(l.copy(ackedEarly = acked.ackedEarly), acked, "an evicted packet is not measured")
    }

    @Test
    fun aLongLivedActiveLinkIsNotEvictedByNewerLinks() {
        // P3 review finding 1: L1 stays Ready while 32 other links come and get hop acks.
        var stats = LinkAckStats().timedOut(LinkId(1))
        (2L..33L).forEach { stats = stats.hopAcked(LinkId(it)) }
        repeat(3) { stats = stats.timedOut(LinkId(1)) }

        assertEquals(4, stats.recent[LinkId(1)]?.timeoutsInARow)
        assertEquals(4, stats.maxTimeoutsInARow)
        assertEquals(LinkAckStats.RECENT, stats.recent.size)
        assertTrue(LinkId(2) !in stats.recent, "the least recently updated link went instead")
    }

    @Test
    fun endedLinksAreEvictedFirst() {
        var stats = LinkAckStats()
        (1L..LinkAckStats.RECENT.toLong()).forEach { stats = stats.hopAcked(LinkId(it)) }
        stats = stats.ended(LinkId(20))
        stats = stats.hopAcked(LinkId(100))

        assertTrue(LinkId(20) !in stats.recent, "the ended link went")
        assertTrue(LinkId(1) in stats.recent, "the oldest live link stays")
    }

    @Test
    fun aPendingWriteEvictedBeforeItsHopAckIsCountedAsUnmeasured() {
        var l = HopAckLatency()
        repeat(HopAckLatency.PENDING + 1) { l = l.written(it.toLong(), atMs = 0) }
        l = l.hopAcked(listOf(0), atMs = 30_000) // packet 0 was evicted by the 513th write

        assertEquals(1, l.unmeasured)
        assertEquals(0, l.over10s, "not measured")
    }

    @Test
    fun aHopAckCollectedBeforeItsWrittenIsUnmeasuredAndLeavesNothingPending() {
        // P3 review finding 3: mesh.written and mesh.hopAcks are collected by two coroutines.
        val l = HopAckLatency().hopAcked(listOf(7), atMs = 100).written(7, atMs = 0)

        assertEquals(1, l.unmeasured)
        assertEquals(emptyMap(), l.pending, "no stale write time")
        assertEquals(0, l.under1s)
    }

    @Test
    fun theStatisticsInputsChangeNoDeliveryEffect() {
        // Replay equivalence: the same events with and without link and atMs give the same entries and effects.
        fun events(stats: Boolean): List<DeliveryEvent> {
            fun t(ms: Long) = if (stats) ms else null
            val l = if (stats) linkA else null
            return listOf(
                DeliveryEvent.Reachable(setOf(sam)),
                DeliveryEvent.Enqueued(id(1), sam),
                DeliveryEvent.Enqueued(id(2), sam),
                DeliveryEvent.Transmitted(id(1), sent(101)),
                DeliveryEvent.Transmitted(id(2), sent(102)),
                DeliveryEvent.Written(101, atMs = t(0)),
                DeliveryEvent.Written(102, atMs = t(5)),
                DeliveryEvent.HopAcked(listOf(101), link = l, atMs = t(300)),
                DeliveryEvent.Timer(DeliveryTimer.HopAckTimeout(id(2))),
                DeliveryEvent.Transmitted(id(2), sent(103)),
                DeliveryEvent.HopAcked(listOf(102), link = l, atMs = t(6_000)),
                DeliveryEvent.Written(103, atMs = t(6_100)),
                DeliveryEvent.HopAcked(listOf(103), link = l, atMs = t(6_400)),
                DeliveryEvent.LinkDropped(linkA),
                DeliveryEvent.Acked(listOf(id(1)), sam),
            )
        }
        val with = run().on(*events(true).toTypedArray())
        val without = run().on(*events(false).toTypedArray())

        assertEquals(without.take(), with.take())
        assertEquals(without.state.entries, with.state.entries)
        assertEquals(without.state.copy(linkAcks = LinkAckStats(), hopAckLatency = HopAckLatency()), with.state.copy(linkAcks = LinkAckStats(), hopAckLatency = HopAckLatency()))
        assertTrue(with.state.hopAckLatency.maxMs > 0, "the stats did see the events")
    }

    // Send again (OutboxRepository.sendAgain).

    private fun retry(n: Int) = DeliveryEvent.Timer(DeliveryTimer.Retry(id(n)))
    private fun now(vararg n: Int) = DeliveryEvent.SendNow(n.map(::id), sam)

    @Test
    fun oneThatIsNotHereStartsAsNewAndASecondTapSendsNothingMore() {
        val r = run().on(DeliveryEvent.Reachable(setOf(sam)), now(1, 2))
        assertEquals(listOf(id(1), id(2)), r.take().filterIsInstance<DeliveryEffect.Transmit>().map { it.id })
        assertEquals(0, r.state.entries.getValue(id(1)).attempts)

        r.on(now(1, 2), DeliveryEvent.Transmitted(id(1), sent(100)), now(1))
        assertEquals(emptyList(), r.take().filterIsInstance<DeliveryEffect.Transmit>(), "it is being written, then written")
        assertEquals(0, r.state.unexpectedEvents)

        val away = run().on(now(1))
        assertEquals(listOf<DeliveryEffect>(DeliveryEffect.Persist(id(1), DeliveryStatus.Queued)), away.take())
    }

    @Test
    fun oneThatWaitsForItsRetryGoesNow() {
        val r = run().on(DeliveryEvent.Reachable(setOf(sam)), DeliveryEvent.Enqueued(id(1), sam), DeliveryEvent.Transmitted(id(1), SessionSendResult.NoRoute))
        r.take()
        r.on(now(1))
        val effects = r.take()
        assertTrue(DeliveryEffect.Transmit(id(1), sam) in effects)
        assertTrue(DeliveryEffect.CancelTimer(DeliveryTimer.Retry(id(1))) in effects)
    }

    @Test
    fun oneTheNextPhoneHasGoesNowWithoutItsBackoff() {
        val r = written().on(DeliveryEvent.HopAcked(listOf(101)), DeliveryEvent.Timer(DeliveryTimer.AckTimeout(id(1))))
        r.on(retry(1), DeliveryEvent.Transmitted(id(1), sent(102)), DeliveryEvent.Written(102), DeliveryEvent.HopAcked(listOf(102)))
        assertEquals(DeliveryStatus.Sent, r.status(id(1)))
        assertTrue(r.state.entries.getValue(id(1)).overdue)
        r.take()

        r.on(now(1))
        val effects = r.take()
        assertTrue(DeliveryEffect.Transmit(id(1), sam) in effects)
        assertTrue(DeliveryEffect.CancelTimer(DeliveryTimer.AckTimeout(id(1))) in effects)
        val entry = r.state.entries.getValue(id(1))
        assertEquals(0 to false, entry.ackTimeouts to entry.overdue)
    }

    @Test
    fun oneThePeerDoesNotTakeStaysParked() {
        val r = run().on(DeliveryEvent.Reachable(setOf(sam)), DeliveryEvent.Enqueued(id(1), sam), DeliveryEvent.Parked(id(1)))
        r.take()
        r.on(now(1))
        assertEquals(emptyList(), r.take().filterIsInstance<DeliveryEffect.Transmit>())
    }
}
