package com.yet1other.bit.messaging.sim

import com.yet1other.bit.testing.Impairment
import com.yet1other.bit.testing.SimAir
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * First contact on a slow link (40 and 60 ms per write): one message as soon as the session is up. Both phones connect as
 * central, so for a moment there are two links; the receiver's DELIVERY_ACK may go out on the one that then
 * closes as a duplicate while the session stays. Before P2 nothing sent it again until the sender's 30 s
 * end-to-end ack timeout (Delivered at ~31 s in 183-228 of each 600 seeds, seeds 1-1800), and in about 1 of 6 runs
 * the pending_ack row stayed (only the LINK_ACK was lost). Now the gone link sends the owed acks again.
 *
 * Deterministic: `SimNode` derives the identity keys from the seed, so the PeerIds, and with them the duplicate
 * link that wins, are the same on every run.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FirstContactAckTest {

    /** [rowKept]: the receiver still owed the ack 60 s after Delivered. */
    private class Run(val rowKept: Boolean, val deliveredAfterMs: Long, val acksResentOnLinkDrop: Long, val duplicatesShown: Int)

    private suspend fun TestScope.firstContact(seed: Long, writeDelayMs: Long): Run {
        val air = SimAir(backgroundScope, seed) { testScheduler.currentTime }
            .also { it.impairment = Impairment(writeDelayMs = writeDelayMs) }
        val a = SimNode("A", air, this, seed * 31 + 1).also { it.start() }
        val b = SimNode("B", air, this, seed * 31 + 2).also { it.start() }
        awaitUntil("session", maxMs = 60_000, stepMs = 50) { a.runtime.nearby.value.isNotEmpty() }
        a.send(a.chatWith(b), "hello")
        runCurrent()
        val sentAt = testScheduler.currentTime
        awaitUntil("delivered", maxMs = 120_000, stepMs = 50) { a.sentStatus()["hello"] == "DELIVERED" }
        val deliveredAfter = testScheduler.currentTime - sentAt
        // ADR-028: the pending_ack row goes only once a DELIVERY_ACK carrying it was hop-acked.
        var waited = 0L
        while (b.owedAcks(a) != 0 && waited < 60_000) {
            advanceTimeBy(50)
            runCurrent()
            waited += 50
        }
        assertEquals(0, a.runtime.diagnostics().deliveryUnexpectedEvents)
        return Run(
            rowKept = b.owedAcks(a) != 0,
            deliveredAfterMs = deliveredAfter,
            acksResentOnLinkDrop = b.runtime.diagnostics().inbox.acksResentOnLinkDrop,
            duplicatesShown = b.received().count { it == "hello" },
        )
    }

    @Test
    fun anAckLostWithAClosedDuplicateLinkGoesOutAgainAtOnce() {
        // Seed 4 (fixed keys): without the fix, Delivered after 30.85 s.
        var run: Run? = null
        runTest(timeout = 5.minutes) { run = firstContact(seed = 4, writeDelayMs = SLOW_MS) }
        val r = run!!
        // Under 3 s: the link-loss trigger, not the 5 s gone-link check, must have sent it.
        assertTrue(r.deliveredAfterMs < FAST_MS, "Delivered after ${r.deliveredAfterMs} ms")
        assertTrue(r.acksResentOnLinkDrop >= 1, "the ack was on the duplicate link that closed")
        assertEquals(1, r.duplicatesShown, "shown once")
        assertTrue(!r.rowKept, "pending_ack row deleted after the hop ack")
    }

    @Test
    fun firstContactOnASlowLinkIsDeliveredWithinThreeSeconds() {
        // At 60 ms the first DELIVERY_ACK, one packet later since LINK_BIND, misses the duplicate link: there only the time counts.
        firstContacts(writeDelayMs = 60)
        assertTrue(firstContacts(SLOW_MS) > 0, "some runs put the ack on the duplicate link that closed")
    }

    /** Gives in how many runs the ack went again. */
    private fun firstContacts(writeDelayMs: Long): Int {
        val runs = (1L..RUNS).map { seed ->
            var run: Run? = null
            runTest(timeout = 5.minutes) { run = firstContact(seed, writeDelayMs) }
            seed to run!!
        }
        val slow = runs.filter { it.second.deliveredAfterMs > FAST_MS }.map { it.first }
        val resent = runs.count { it.second.acksResentOnLinkDrop > 0 }
        println(
            "first contact, $writeDelayMs ms writes: runs=$RUNS acks resent on a link drop in $resent, " +
                "over 3 s: ${slow.size}, max ${runs.maxOf { it.second.deliveredAfterMs }} ms",
        )
        assertEquals(emptyList(), slow, "seeds with Delivered after more than 3 s")
        assertTrue(runs.all { it.second.duplicatesShown == 1 }, "each message shown once")
        assertEquals(emptyList(), runs.filter { it.second.rowKept }.map { it.first }, "seeds that kept a pending_ack row")
        return resent
    }

    private companion object {
        /** 3 x 600 in the P2 measurement (before: 183-228 over 30 s per 600; after: 0 over 10 s, max 0.7 s). */
        const val RUNS = 200L

        /** A write takes so long that the first DELIVERY_ACK, behind LINK_BIND, is on a duplicate link as it closes. */
        const val SLOW_MS = 40L

        /** Well below the 5 s gone-link check of the Inbox and the 30 s ack timeout; the sim's max is 0.7 s. */
        const val FAST_MS = 3_000L
    }
}
