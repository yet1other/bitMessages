package com.yet1other.bit.transport.link

import com.yet1other.bit.common.state.MonotonicClock
import com.yet1other.bit.common.state.RandomBytes
import com.yet1other.bit.transport.BulkSendResult
import com.yet1other.bit.transport.Channel
import com.yet1other.bit.transport.PeerId
import com.yet1other.bit.transport.SendResult
import com.yet1other.bit.transport.TrafficClass
import com.yet1other.bit.transport.frame.CloseReason
import com.yet1other.bit.transport.radio.BleRadio
import com.yet1other.bit.transport.radio.RadioDeviceRef
import com.yet1other.bit.transport.radio.WriteResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A close ends within 2 s of the moment it was asked for, however slow the link is (review M8 step 5, finding 1). */
@OptIn(ExperimentalCoroutinesApi::class)
class LinkDrainTest {

    /** The central's radio, with every write and hang-up it was asked for. */
    private inner class Recorder(private val test: TestScope, private val real: BleRadio) : BleRadio by real {
        val writes = mutableListOf<Long>()
        val hangUps = mutableListOf<Long>()
        var onWrite: suspend () -> Unit = {}

        override suspend fun write(ref: RadioDeviceRef, segment: ByteArray): WriteResult {
            writes += test.currentTime
            onWrite()
            return real.write(ref, segment)
        }

        override fun disconnect(ref: RadioDeviceRef) {
            hangUps += test.currentTime
            real.disconnect(ref)
        }
    }

    private inner class Pair(private val test: TestScope) {
        // No delay: a hang-up loses what is still on its way, as on a phone, where only the hop ack says that a frame arrived.
        val air = PairAir(test.backgroundScope) { test.currentTime }.apply { latencyMs = 0 }
        val radio = Recorder(test, air.central)
        private var nonce = 0
        val links = DefaultLinkManager(
            PeerId(1), radio, test.backgroundScope, MonotonicClock { test.currentTime },
            RandomBytes { size -> ByteArray(size) { (nonce + it).toByte() }.also { nonce++ } },
        ).also { it.start() }
        val to = air.Phone(air.peripheral, PeerId(2))
        val written = mutableListOf<Int>()

        init {
            while (links.links.value.isEmpty() || to.ready() == null) test.advanceTimeBy(10)
            test.advanceTimeBy(1_000)
        }

        /** [count] texts of [size] bytes; a segment carries 182. */
        fun send(count: Int, size: Int = 400, cls: TrafficClass = TrafficClass.Directed) = repeat(count) { n ->
            assertEquals(SendResult.Queued, links.send(links.links.value.keys.single(), Channel.Mesh, PairAir.frame(n, size), cls) { written += n })
        }

        fun got() = to.inbound.map { (_, f) -> f.bytes[0].toInt() and 0xFF }

        /** Stops now, checks the deadline, and returns when the link was hung up, counted from the stop. */
        fun stop(): Long {
            val at = test.currentTime
            links.stop()
            test.advanceTimeBy(2_000)
            test.runCurrent()
            assertEquals(emptyMap(), links.state.value.links, "still open after 2 s")
            assertEquals(1, radio.hangUps.size)
            val before = radio.writes.size
            test.advanceTimeBy(120_000)
            assertEquals(before, radio.writes.size, "written after the hang-up")
            assertEquals(1, radio.hangUps.size)
            return radio.hangUps.single() - at
        }
    }

    private fun slowLink(writeMs: Long) = runTest {
        val p = Pair(this)
        p.air.central.writeMs = writeMs
        p.send(40)
        advanceTimeBy(100)
        p.stop()
        assertEquals(p.written, p.got().take(p.written.size), "reported as written, and arrived")
        assertTrue(p.got().size - p.written.size in 0..1, "at most the frame whose last write was under way: ${p.written.size} of ${p.got().size}")
        if (writeMs >= 60) assertTrue(p.written.size < 40, "the rest was not sent")
    }

    @Test
    fun aWriteOf20MsEndsInTime() = slowLink(20)

    @Test
    fun aWriteOf60MsEndsInTime() = slowLink(60)

    @Test
    fun aWriteOf200MsEndsInTime() = slowLink(200)

    @Test
    fun aWriteOfOneSecondEndsInTime() = slowLink(1_000)

    @Test
    fun aWriteThatNeverEndsIsCutOff() = runTest {
        val p = Pair(this)
        p.radio.onWrite = { awaitCancellation() }
        p.send(5)
        advanceTimeBy(100)
        assertEquals(2_000, p.stop())
        assertEquals(emptyList(), p.written)
    }

    @Test
    fun aWriteThatCannotBeCancelledAndEndsLateReportsNothing() = runTest {
        val p = Pair(this)
        p.radio.onWrite = { withContext(NonCancellable) { delay(10_000) } }
        p.send(5, size = 100)
        advanceTimeBy(100)
        assertEquals(2_000, p.stop())
        assertEquals(emptyList(), p.written, "it ended after the hang-up: nobody knows whether it arrived")
    }

    @Test
    fun theGoodbyeStillGoesOnASlowLink() = runTest {
        for (writeMs in listOf(20L, 60L, 200L)) {
            val p = Pair(this)
            p.air.central.writeMs = writeMs
            var reason: CloseReason? = null
            backgroundScope.launch { p.to.links.state.collect { s -> s.links.values.forEach { l -> l.closeReason?.let { reason = it } } } }
            p.send(40)
            advanceTimeBy(100)
            p.stop()
            assertEquals(CloseReason.Shutdown, reason, "$writeMs ms a write")
        }
    }

    @Test
    fun aQuickLinkSendsEverythingAndClosesWithoutWaiting() = runTest {
        val p = Pair(this)
        p.send(10)
        assertTrue(p.stop() < 500)
        assertEquals(List(10) { it }, p.got())
        assertEquals(List(10) { it }, p.written)
    }

    @Test
    fun anIdleLinkClosesAtOnce() = runTest {
        assertTrue(Pair(this).stop() < 100)
    }

    // --- a file on the link (ADR-049) ---------------------------------------------------------------------------

    /** A file on its way to [Pair.to], with credit for all of it: each written frame brings the next. Its frames' numbers. */
    private fun Pair.stream(): List<Int> {
        val link = links.links.value.keys.single()
        val went = mutableListOf<Int>()
        var next = 0
        fun fill() {
            while (true) {
                val n = next
                if (links.sendBulk(link, PairAir.frame(n, 2_048)) { went += n; fill() } != BulkSendResult.Queued) return
                next++
            }
        }
        fill()
        return went
    }

    @Test
    fun aRunningFileDoesNotHoldTheClose() = runTest {
        for (writeMs in listOf(8L, 60L, 200L, 1_000L)) {
            val p = Pair(this)
            p.air.central.writeMs = writeMs
            var arrived = 0
            backgroundScope.launch { p.to.links.bulk.collect { arrived++ } }
            p.to.links.grantBulk(p.to.ready()!!, 1_000_000)
            advanceTimeBy(100)
            val went = p.stream()
            advanceTimeBy(1_000) // in the middle of a frame of 12 segments: 2.4 s at 200 ms each
            val before = went.size
            p.stop()
            assertTrue(went.size - before <= 1, "at most the frame being written: $before, then ${went.size}, at $writeMs ms")
            assertEquals(went.size, arrived, "reported as written, and arrived")
            p.air.central.writeMs = 8
        }
    }

    @Test
    fun aFileWhoseWriteNeverEndsIsCutOff() = runTest {
        for (stuck in listOf<suspend () -> Unit>({ awaitCancellation() }, { withContext(NonCancellable) { delay(10_000) } })) {
            val p = Pair(this)
            p.to.links.grantBulk(p.to.ready()!!, 1_000_000)
            advanceTimeBy(100)
            p.radio.onWrite = stuck
            val went = p.stream()
            advanceTimeBy(100)
            assertEquals(2_000, p.stop())
            assertEquals(emptyList(), went)
        }
    }

    @Test
    fun aFileThatWaitsForCreditDoesNotHoldTheClose() = runTest {
        val p = Pair(this)
        val went = p.stream()
        advanceTimeBy(1_000)
        assertTrue(p.stop() < 100)
        assertEquals(emptyList(), went)
    }

    @Test
    fun thePhoneThatReceivesAFileClosesInTimeToo() = runTest {
        val p = Pair(this)
        var arrived = 0
        backgroundScope.launch { p.to.links.bulk.collect { arrived++ } }
        p.to.links.grantBulk(p.to.ready()!!, 1_000_000)
        advanceTimeBy(100)
        p.stream()
        advanceTimeBy(300)
        assertTrue(arrived > 0)
        p.air.peripheral.writeMs = 1_000
        p.to.links.stop()
        runCurrent()
        val before = arrived
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(emptyMap(), p.to.links.state.value.links)
        assertEquals(before, arrived, "a closing link takes no more of the file")
    }

    @Test
    fun aPhotoOnItsWayDoesNotHoldTheClose() = runTest {
        val p = Pair(this)
        p.air.central.writeMs = 200
        val link = p.links.links.value.keys.single()
        repeat(3) { p.links.sendWhole(link, List(9) { PairAir.frame(it, 1_000) }, awaitedPacketId = null) { n -> p.written += n } }
        repeat(9) { p.send(1, 1_000, TrafficClass.RelayedParts) }
        advanceTimeBy(300)
        p.stop()
        assertTrue(p.written.size <= 1, "the rest is not drained: ${p.written}")
    }
}
