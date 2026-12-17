package com.yet1other.bit.messaging.sim

import com.yet1other.bit.messaging.LiveStreamEvent
import com.yet1other.bit.messaging.RuntimeMode
import com.yet1other.bit.testing.Impairment
import com.yet1other.bit.testing.SimAir
import com.yet1other.bit.transport.radio.BleRadio
import com.yet1other.bit.transport.radio.RadioDeviceRef
import com.yet1other.bit.transport.radio.WriteResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** `MeshRuntime.stop()` and a second `start()` in one process: the real stack of two phones on the simulated air. */
@OptIn(ExperimentalCoroutinesApi::class)
class StopStartSimTest {

    /** Every command the runtime gave the radio of A, over all its runs. */
    private val commands = mutableListOf<String>()

    private inner class Recorder(private val real: BleRadio) : BleRadio by real {
        override fun startScan() = real.startScan().also { commands += "scan" }
        override fun stopScan() = real.stopScan().also { commands += "stop scan" }
        override fun startAdvertising() = real.startAdvertising().also { commands += "advertise" }
        override fun stopAdvertising() = real.stopAdvertising().also { commands += "stop advertising" }
        override fun connect(ref: RadioDeviceRef.Remote) = real.connect(ref).also { commands += "connect" }
        override fun disconnect(ref: RadioDeviceRef) = real.disconnect(ref).also { commands += "hang up" }
        override suspend fun write(ref: RadioDeviceRef, segment: ByteArray): WriteResult {
            commands += "write"
            return real.write(ref, segment)
        }
    }

    private class Phones(val a: SimNode, val b: SimNode, val air: SimAir)

    private fun TestScope.phones(seed: Long, impairment: Impairment = Impairment()): Phones {
        val air = SimAir(backgroundScope, seed) { testScheduler.currentTime }.also { it.impairment = impairment }
        val a = SimNode("A", air, this, seed * 31 + 1, wrapRadio = ::Recorder).also { it.start() }
        val b = SimNode("B", air, this, seed * 31 + 2).also { it.start() }
        return Phones(a, b, air)
    }

    private suspend fun TestScope.linked(p: Phones) = awaitUntil("a session both ways", maxMs = 60_000) {
        p.a.runtime.nearby.value.isNotEmpty() && p.b.runtime.nearby.value.isNotEmpty()
    }

    private suspend fun TestScope.delivered(from: SimNode, to: SimNode, vararg texts: String) {
        awaitUntil("delivered from ${from.name}", maxMs = 5 * 60_000L) { from.sentStatus().let { all -> texts.all { all[it] == "DELIVERED" } } }
        assertEquals(texts.toList(), to.received().filter { it in texts }, "each text once on ${to.name}")
    }

    private fun TestScope.advance(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun noTextStaysSendingWhileStoppedWheneverTheStopComes() = runTest(timeout = 5.minutes) {
        val p = phones(5)
        val chat = p.a.let { a -> linked(p); a.chatWith(p.b) }
        val texts = (0..80).map { "text $it" }
        for ((yields, text) in texts.withIndex()) {
            linked(p)
            val send = launch { p.a.send(chat, text) }
            repeat(yields) { yield() }
            p.a.runtime.stop()
            send.join()
            assertEquals(emptyMap(), p.a.sentStatus().filterValues { it == "SENDING" }, "after $yields yields")
            p.a.runtime.start()
        }
        awaitUntil("all delivered", maxMs = 5 * 60_000L) { p.a.sentStatus().let { all -> texts.all { all[it] == "DELIVERED" } } }
        assertEquals(texts.sorted(), p.b.received().sorted(), "each text once")
    }

    @Test
    fun textsQueuedWhileStoppedArriveOnceAfterTheStart() = runTest(timeout = 2.minutes) {
        val p = phones(1)
        linked(p)
        val (toB, toA) = p.a.chatWith(p.b) to p.b.chatWith(p.a)
        p.a.send(toB, "before")
        delivered(p.a, p.b, "before")
        advance(5_000)

        val before = testScheduler.currentTime
        assertEquals(1, p.a.sessions.established.value.size)
        p.a.runtime.stop()

        assertTrue(testScheduler.currentTime - before <= 2_000, "took ${testScheduler.currentTime - before} ms")
        assertEquals(RuntimeMode.Stopped, p.a.runtime.mode.value)
        assertEquals(emptySet(), p.a.runtime.nearby.value)
        assertEquals(emptySet(), p.a.runtime.typing.value)
        assertEquals(emptyMap(), p.a.links.state.value.links)
        // Still the old layer: without its close() this would stay as it was, with the keys.
        assertEquals(emptySet(), p.a.sessions.established.value)
        advance(1) // the radio was told to hang up; it has no answer to wait for
        assertEquals(0, p.air.openConnections())

        p.a.send(toB, "while off")
        assertEquals("QUEUED", p.a.sentStatus()["while off"])
        advance(1_000)
        assertEquals(emptySet(), p.b.runtime.nearby.value, "the peer saw the link end")
        p.b.send(toA, "to a phone that is off")
        advance(60_000)
        assertEquals("QUEUED", p.a.sentStatus()["while off"])
        assertEquals(listOf("before"), p.b.received())

        p.a.runtime.start()
        linked(p)
        delivered(p.a, p.b, "while off")
        delivered(p.b, p.a, "to a phone that is off")
        // A second copy is dropped by its message id: count the copies, the rows cannot show them.
        assertEquals(0, p.b.runtime.diagnostics().inbox.duplicateMessagesReceived + p.a.runtime.diagnostics().inbox.duplicateMessagesReceived)
    }

    @Test
    fun theRadioHearsNothingAfterStopReturned() = runTest(timeout = 2.minutes) {
        val p = phones(2)
        linked(p)
        val chat = p.a.chatWith(p.b)
        repeat(10) { p.a.send(chat, "text $it") }
        p.a.sendLive("live")
        p.a.runtime.stop()

        assertTrue("stop scan" in commands && "stop advertising" in commands)
        val told = commands.size
        p.a.send(chat, "later")
        p.a.runtime.setTyping(chat, true)
        assertFalse(p.a.sendLive("nobody hears this"))
        advance(10 * 60_000)

        assertEquals(emptyList(), commands.drop(told))
    }

    @Test
    fun nothingShowsAsBeingSentWhileStopped() = runTest(timeout = 2.minutes) {
        val p = phones(3, Impairment(writeDelayMs = 60))
        linked(p)
        val chat = p.a.chatWith(p.b)
        val texts = (1..30).map { "text $it" }
        texts.forEach { p.a.send(chat, it) }
        advance(300)
        assertTrue("SENDING" in p.a.sentStatus().values, "the stop comes in the middle of it")

        p.a.runtime.stop()
        assertFalse("SENDING" in p.a.sentStatus().values, "${p.a.sentStatus().values.groupingBy { it }.eachCount()}")

        p.a.runtime.start()
        delivered(p.a, p.b, *texts.toTypedArray())
    }

    /** A link that cannot drain in time: stop() still returns, the link hangs up later, and a start works. */
    @Test
    fun aSlowLinkDoesNotHoldTheStopPastItsLimit() = runTest(timeout = 2.minutes) {
        val p = phones(4)
        linked(p)
        advance(5_000)
        p.air.impairment = Impairment(writeDelayMs = 1_000)
        val chat = p.a.chatWith(p.b)
        repeat(10) { p.a.send(chat, "text $it") }
        advance(100)

        val before = testScheduler.currentTime
        p.a.runtime.stop()
        assertTrue(testScheduler.currentTime - before <= 2_000, "took ${testScheduler.currentTime - before} ms")
        assertEquals(RuntimeMode.Stopped, p.a.runtime.mode.value)
        assertTrue(p.air.openConnections() > 0, "the link did not drain in time, or this test shows nothing")
        awaitUntil("the link ends by itself", maxMs = 60_000) { p.air.openConnections() == 0 }

        p.air.impairment = Impairment()
        p.a.runtime.start()
        delivered(p.a, p.b, *Array(10) { "text $it" })
    }

    @Test
    fun aStopAtAnyMomentOfALinkUpEndsItAndTheNextStartWorks() = runTest(timeout = 5.minutes) {
        var inHandshake = 0
        for (ms in 0L..700L step 20) {
            val p = phones(100 + ms)
            advance(ms)
            val sessions = p.a.runtime.diagnostics().sessions
            val links = p.a.links.links.value
            if (links.isNotEmpty() && sessions.handshakesCompleted == 0L) inHandshake++

            p.a.runtime.stop()
            assertEquals(RuntimeMode.Stopped, p.a.runtime.mode.value)
            assertEquals(emptySet(), p.a.runtime.nearby.value)
            // A connection that was still being made can come up now; the stopped phone or the hello timeout ends it.
            advance(10_000)
            assertEquals(0, p.air.openConnections(), "stopped after $ms ms")

            p.a.runtime.start()
            linked(p)
            p.a.send(p.a.chatWith(p.b), "after $ms")
            delivered(p.a, p.b, "after $ms")
            p.a.kill()
            p.b.kill()
        }
        assertTrue(inHandshake >= 2, "only $inHandshake stops hit a handshake")
    }

    @Test
    fun aStopAtAnyMomentOfAStartEndsIt() = runTest(timeout = 2.minutes) {
        val p = phones(5)
        linked(p)
        val idle = p.a.run { runtime.stop(); coroutines() }
        val modes = mutableSetOf<RuntimeMode>()
        for (slices in 0..60) {
            p.a.runtime.start()
            repeat(slices) { yield() }
            modes += p.a.runtime.mode.value
            p.a.runtime.stop()
            assertEquals(RuntimeMode.Stopped, p.a.runtime.mode.value)
            runCurrent()
            assertEquals(RuntimeMode.Stopped, p.a.runtime.mode.value, "a start in progress came back after $slices slices")
            assertEquals(idle, p.a.coroutines(), "after $slices slices")
        }
        assertTrue(modes.containsAll(setOf(RuntimeMode.Stopped, RuntimeMode.Starting, RuntimeMode.Foreground)), "$modes")

        p.a.runtime.start()
        linked(p)
    }

    @Test
    fun theLastCallWins() = runTest(timeout = 2.minutes) {
        val p = phones(6)
        linked(p)
        // A start while the stop waits for the link is kept.
        val stopping = launch(start = CoroutineStart.UNDISPATCHED) { p.a.runtime.stop() }
        p.a.runtime.start()
        stopping.join()
        runCurrent()
        assertEquals(RuntimeMode.Foreground, p.a.runtime.mode.value)
        advance(1_000)
        linked(p)

        // Stop, start, stop: stopped.
        val first = launch(start = CoroutineStart.UNDISPATCHED) { p.a.runtime.stop() }
        p.a.runtime.start()
        p.a.runtime.stop()
        first.join()
        advance(10_000)
        assertEquals(RuntimeMode.Stopped, p.a.runtime.mode.value)
        assertEquals(0, p.air.openConnections())

        // A caller that gives up does not leave it half stopped.
        p.a.runtime.start()
        linked(p)
        val gone = launch(start = CoroutineStart.UNDISPATCHED) { p.a.runtime.stop() }
        gone.cancelAndJoin()
        advance(2_000)
        assertEquals(RuntimeMode.Stopped, p.a.runtime.mode.value)
        assertEquals(0, p.air.openConnections())
    }

    @Test
    fun aSecondStopDoesNothingAndAStartWhileRunningNeither() = runTest(timeout = 2.minutes) {
        val p = phones(7)
        linked(p)
        p.a.runtime.start()
        advance(5_000)
        assertEquals(1, commands.count { it == "scan" })
        assertEquals(1, p.air.openConnections())

        val other = launch { p.a.runtime.stop() }
        p.a.runtime.stop()
        other.join()
        val told = commands.size
        p.a.runtime.stop()
        assertEquals(told, commands.size)
        assertEquals(RuntimeMode.Stopped, p.a.runtime.mode.value)
    }

    @Test
    fun twentyRoundsLeaveNoCoroutineBehind() = runTest(timeout = 5.minutes) {
        val p = phones(8)
        linked(p)
        val chat = p.a.chatWith(p.b)
        p.a.runtime.stop()
        advance(60_000)
        val stopped = p.a.coroutines()
        repeat(20) { round ->
            p.a.runtime.start()
            linked(p)
            p.a.send(chat, "round $round")
            delivered(p.a, p.b, "round $round")
            p.a.runtime.stop()
            advance(1) // the reader of the link ends with the radio's hang-up
            assertEquals(stopped, p.a.coroutines(), "after stop $round")
        }
        println("coroutines left while stopped: $stopped")
        assertEquals((0 until 20).map { "round $it" }, p.b.received())
    }

    @Test
    fun theLiveAreaHearsThatNobodyIsNearAndThatThePeerIsBack() = runTest(timeout = 2.minutes) {
        val p = phones(9)
        linked(p)
        advance(2_000)
        fun area() = p.a.live.filterIsInstance<LiveStreamEvent.AreaChanged>().map { it.inArea }
        assertEquals(listOf(1), area())

        p.a.runtime.stop()
        runCurrent()
        assertEquals(listOf(1, 0), area(), "at once, with no grace")

        p.a.runtime.start()
        linked(p)
        advance(2_000)
        assertEquals(listOf(1, 0, 1), area())
        assertEquals(2, p.a.live.filterIsInstance<LiveStreamEvent.Joined>().size)
        assertTrue(p.b.sendLive("hello again"))
        advance(2_000)
        assertEquals(listOf("hello again"), p.a.liveTexts())
    }

    /** A collector that hangs holds up neither the stop nor, once it goes on, the news. */
    @Test
    fun aBusyLiveCollectorDoesNotHoldTheStop() = runTest(timeout = 2.minutes) {
        val p = phones(10)
        linked(p)
        advance(2_000)
        val gate = CompletableDeferred<Unit>()
        p.a.onLive = { gate.await() }
        repeat(3) { p.b.sendLive("text $it") }
        advance(2_000)
        withTimeout(2_000) { p.a.runtime.stop() }

        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf("text 0", "text 1", "text 2"), p.a.liveTexts())
        assertEquals(0, p.a.live.filterIsInstance<LiveStreamEvent.AreaChanged>().last().inArea)
    }

    /** The radio says whether Bluetooth is on only when that changes, also while the mesh is stopped. */
    @Test
    fun bluetoothSwitchedWhileStoppedIsKnownAtTheStart() = runTest(timeout = 2.minutes) {
        val p = phones(11)
        linked(p)
        p.a.runtime.stop()
        p.a.radio.setAdapter(false)
        advance(1_000)
        val told = commands.size
        p.a.runtime.start()
        advance(5_000)
        assertEquals(emptyList(), commands.drop(told), "Bluetooth is off")

        p.a.radio.setAdapter(true)
        linked(p)

        p.a.radio.setAdapter(false)
        p.a.runtime.stop()
        p.a.radio.setAdapter(true)
        advance(1_000)
        p.a.runtime.start()
        linked(p)
    }
}
