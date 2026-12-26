package com.yet1other.bit.wipe

import com.yet1other.bit.messaging.MeshRuntime
import com.yet1other.bit.messaging.RuntimeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class MeshSwitchTest {
    private var stops = 0

    /** Its stop hangs. */
    private val mesh = object : MeshRuntime {
        override val mode = MutableStateFlow(RuntimeMode.Foreground)
        override fun start() = Unit
        override suspend fun stop() {
            stops++
            awaitCancellation()
        }
    }

    @Test
    fun theWipedMeshIsStoppedOnceAndNobodyWaitsForIt() = runTest {
        val switch = MeshSwitch(this)
        switch.end()
        switch.attach(mesh)

        switch.end()
        assertEquals(0, stops, "it goes on beside the wipe")
        runCurrent()
        switch.end()
        assertEquals(1, stops)

        // It never ends by itself.
        advanceUntilIdle()
        assertEquals(3_000, currentTime)
        assertEquals(1, stops)
    }
}
