package com.yet1other.bit.transport.ble

import com.yet1other.bit.common.state.MonotonicClock
import com.yet1other.bit.common.state.RandomBytes
import com.yet1other.bit.transport.Channel
import com.yet1other.bit.transport.PeerId
import com.yet1other.bit.transport.frame.ControlFrame
import com.yet1other.bit.transport.frame.Segments
import com.yet1other.bit.transport.link.DefaultLinkManager
import com.yet1other.bit.transport.link.LinkEvent
import com.yet1other.bit.transport.radio.BleRadio
import com.yet1other.bit.transport.radio.RadioDeviceRef
import dev.bluefalcon.core.BluetoothManagerState
import dev.bluefalcon.peripheral.GattCharacteristicId
import dev.bluefalcon.peripheral.GattCharacteristicWriteRequest
import dev.bluefalcon.peripheral.GattServiceId
import dev.bluefalcon.peripheral.PeripheralManagerState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The GATT server around a stop of the mesh. Same Blue Falcon model as [RelaunchRecoveryTest]. */
@OptIn(ExperimentalCoroutinesApi::class)
class StopAdvertisingTest {

    /** Dispatchers.Default keeps no order between two launches: while [holding], this one runs the last one first. */
    private class Reordering(private val real: CoroutineDispatcher) : CoroutineDispatcher() {
        var holding = false
        private val held = ArrayList<Pair<CoroutineContext, Runnable>>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            if (holding) held += context to block else real.dispatch(context, block)
        }

        fun release() {
            holding = false
            held.reversed().forEach { (context, block) -> real.dispatch(context, block) }
            held.clear()
        }
    }

    private fun TestScope.radio(server: FakeServer, scope: CoroutineScope = backgroundScope): BleRadio =
        BlueFalconRadio(FakeEngine(scope) { currentTime }, server, scope, engineDiscoversOnConnect = true, clock = { currentTime })

    @Test
    fun aQuickStopAndStartLeavesAdvertisingOnWhicheverRunsFirst() = runTest {
        for (reversed in listOf(false, true)) {
            val order = Reordering(StandardTestDispatcher(testScheduler))
            val server = FakeServer()
            val radio = radio(server, CoroutineScope(backgroundScope.coroutineContext + order))
            radio.startAdvertising()
            runCurrent()

            order.holding = reversed
            radio.stopAdvertising()
            radio.startAdvertising()
            order.release()
            advanceTimeBy(10_000)

            assertEquals(PeripheralManagerState.Running, server.state.value, "reversed: $reversed")
        }
    }

    @Test
    fun aQuickStartAndStopLeavesAdvertisingOffWhicheverRunsFirst() = runTest {
        for (reversed in listOf(false, true)) {
            val order = Reordering(StandardTestDispatcher(testScheduler))
            val server = FakeServer()
            val radio = radio(server, CoroutineScope(backgroundScope.coroutineContext + order))
            runCurrent()

            order.holding = reversed
            radio.startAdvertising()
            radio.stopAdvertising()
            order.release()
            advanceTimeBy(10_000)

            assertEquals(PeripheralManagerState.Stopped, server.state.value, "reversed: $reversed")
        }
    }

    // Blue Falcon's stop() closes the GATT server but not its connections (3.8.2: closeCurrentGattServer has no
    // cancelConnection). A central left on it can neither talk to us nor see that we are gone.

    private class Phone(test: TestScope) {
        val server = FakeServer()
        val links = DefaultLinkManager(
            PeerId(1),
            BlueFalconRadio(
                FakeEngine(test.backgroundScope) { test.currentTime }.apply { peripherals.value = emptySet() },
                server, test.backgroundScope, engineDiscoversOnConnect = true, clock = { test.currentTime },
            ),
            test.backgroundScope, MonotonicClock { test.currentTime }, RandomBytes { ByteArray(it) { 0x40 } },
        )

        init {
            test.runCurrent()
            links.start()
            test.runCurrent()
        }

        suspend fun helloFrom(session: FakeServer.Session) {
            session.subscriptions.value = setOf(GattCharacteristicId(GattProfile.TX))
            val hello = ControlFrame.Hello(1, 1, PeerId(2), ByteArray(ControlFrame.NONCE_SIZE) { 1 }, 0, Segments.MAX_FRAME)
            Segments.split(Channel.Control, ControlFrame.encode(hello), 182, 0).forEach {
                server.requests.emit(
                    GattCharacteristicWriteRequest(session, GattServiceId(GattProfile.SERVICE), GattCharacteristicId(GattProfile.RX), 0, it, false, null),
                )
            }
        }
    }

    @Test
    fun aStopHangsUpTheCentralOfAReadyLink() = runTest {
        val phone = Phone(this)
        val session = phone.server.accept("A")
        runCurrent()
        phone.helloFrom(session)
        advanceTimeBy(1_000)
        assertEquals(1, phone.links.links.value.size)

        phone.links.stop()
        advanceTimeBy(2_000)

        assertFalse(session.connected, "it would keep a dead Ready link until its 45 s silence timeout")
        assertEquals(PeripheralManagerState.Stopped, phone.server.state.value)
        assertEquals(emptyMap(), phone.links.state.value.links)
    }

    @Test
    fun aStopHangsUpACentralThatIsStillSettingUp() = runTest {
        val phone = Phone(this)
        val session = phone.server.accept("A") // connected, not subscribed: the link manager does not know of it
        runCurrent()

        phone.links.stop()
        advanceTimeBy(2_000)

        assertFalse(session.connected)
        assertEquals(PeripheralManagerState.Stopped, phone.server.state.value)
    }

    @Test
    fun aCentralThatComesWhileTheServerIsStoppingIsHungUpToo() = runTest {
        val phone = Phone(this)
        phone.server.cancelConnectionHolds = true // the first one keeps the stop waiting
        phone.server.accept("A")
        runCurrent()
        phone.links.stop()
        advanceTimeBy(100)
        phone.server.cancelConnectionHolds = false
        val late = phone.server.accept("B")
        advanceTimeBy(2_000)

        assertFalse(late.connected)
        assertEquals(PeripheralManagerState.Stopped, phone.server.state.value)
    }

    @Test
    fun aHeldOrImpossibleHangUpDoesNotHoldTheStop() = runTest {
        for (ios in listOf(true, false)) {
            val phone = Phone(this)
            if (ios) phone.server.canDisconnect = false else phone.server.cancelConnectionHolds = true
            phone.server.accept("A")
            runCurrent()
            phone.links.stop()
            advanceTimeBy(1_000)
            assertEquals(PeripheralManagerState.Stopped, phone.server.state.value, "ios: $ios")
        }
    }

    @Test
    fun aStartDuringTheHangUpsKeepsTheServer() = runTest {
        val phone = Phone(this)
        phone.server.cancelConnectionHolds = true
        phone.server.accept("A")
        runCurrent()
        phone.links.stop()
        advanceTimeBy(100)
        phone.links.start()
        advanceTimeBy(10_000)
        assertEquals(PeripheralManagerState.Running, phone.server.state.value)
        assertEquals(1, phone.server.starts)
        assertTrue(phone.links.state.value.running)
    }

    @Test
    fun aRestartPlannedBeforeAStopDoesNotEndTheLinksAfterTheNextStart() = runTest {
        val server = FakeServer()
        val radio = radio(server)
        backgroundScope.launch { radio.events.collect { } }
        radio.startAdvertising()
        advanceTimeBy(1_000)
        // Two stuck lanes: the first restarts the server, the second plans a restart for 10 s after that one.
        for (n in 1..2) {
            server.accept("A$n").subscriptions.value = setOf(GattCharacteristicId(GattProfile.TX))
            advanceTimeBy(100)
            server.failNextNotify = strandedLaneFailure()
            radio.write(RadioDeviceRef.Session("A$n"), byteArrayOf(1))
            advanceTimeBy(1_000)
        }
        assertEquals(1, server.stops)

        // Mesh off and on again: a new server, on which no lane is stuck.
        radio.stopAdvertising()
        advanceTimeBy(1_000)
        radio.startAdvertising()
        advanceTimeBy(1_000)
        assertEquals(2, server.stops)
        val fresh = server.accept("B")
        advanceTimeBy(20_000)

        assertTrue(fresh.connected, "the planned restart hung it up")
        assertEquals(2, server.stops)
        assertEquals(PeripheralManagerState.Running, server.state.value)
    }

    @Test
    fun aStopWhileBluetoothIsOffStillLetsTheNextStartMakeAServer() = runTest {
        val server = FakeServer()
        val engine = FakeEngine(backgroundScope) { currentTime }
        val radio = BlueFalconRadio(engine, server, backgroundScope, engineDiscoversOnConnect = true, clock = { currentTime })
        backgroundScope.launch { radio.events.collect { } }
        radio.startAdvertising()
        advanceTimeBy(1_000)
        engine.managerState.value = BluetoothManagerState.NotReady
        advanceTimeBy(1_000)
        radio.stopAdvertising()
        advanceTimeBy(1_000)
        engine.managerState.value = BluetoothManagerState.Ready
        advanceTimeBy(60_000)
        assertEquals(1, server.starts, "Bluetooth on starts nothing that was stopped")

        radio.startAdvertising()
        advanceTimeBy(1_000)
        assertEquals(2, server.starts)
        assertEquals(PeripheralManagerState.Running, server.state.value)
    }

    // Our own connection as the central: a hang-up that runs before it is up finds nothing to end.

    @Test
    fun aConnectionThatComesUpAfterItsHangUpIsHungUp() = runTest {
        val engine = FakeEngine(backgroundScope) { currentTime }.apply { appRunning = true }
        val radio = BlueFalconRadio(engine, FakeServer(), backgroundScope, engineDiscoversOnConnect = true, clock = { currentTime })
        runCurrent()

        radio.connect(REMOTE)
        advanceTimeBy(FakeEngine.CONNECT_MS / 2)
        radio.disconnect(REMOTE)
        advanceTimeBy(1_000)

        assertEquals(1, engine.connections.size, "the connection did not come up: the test shows nothing")
        assertEquals(listOf(engine.connections.single().first), engine.connections.map { it.second }, "nobody hung it up")
    }

    @Test
    fun aStopHangsUpOurConnectionWhicheverCommandRunsFirst() = runTest {
        for (reversed in listOf(false, true)) {
            val order = Reordering(StandardTestDispatcher(testScheduler))
            val radioScope = CoroutineScope(backgroundScope.coroutineContext + order)
            val engine = FakeEngine(backgroundScope) { currentTime }.apply { appRunning = true }
            val radio = BlueFalconRadio(engine, FakeServer(), radioScope, engineDiscoversOnConnect = true, clock = { currentTime })
            val links = DefaultLinkManager(PeerId(1), radio, backgroundScope, MonotonicClock { currentTime }, RandomBytes { ByteArray(it) { 0x40 } })
            links.start()
            runCurrent()

            order.holding = reversed // the hang-up then runs before the connect it is for
            links.offer(LinkEvent.Discovered(REMOTE, currentTime))
            links.stop()
            runCurrent()
            order.release()
            advanceTimeBy(1_000)

            assertFalse(links.state.value.running)
            assertTrue(engine.connections.none { it.second == null }, "reversed: $reversed, still connected: ${engine.connections}")
            if (reversed) assertEquals(1, engine.connections.size, "the connection did not come up: the test shows nothing")
        }
    }

    private companion object {
        val REMOTE = RadioDeviceRef.Remote(FakeEngine.REMOTE)
    }
}
