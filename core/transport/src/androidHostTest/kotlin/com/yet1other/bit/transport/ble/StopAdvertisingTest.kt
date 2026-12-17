package com.yet1other.bit.transport.ble

import com.yet1other.bit.transport.radio.BleRadio
import dev.bluefalcon.peripheral.PeripheralManagerState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals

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
}
