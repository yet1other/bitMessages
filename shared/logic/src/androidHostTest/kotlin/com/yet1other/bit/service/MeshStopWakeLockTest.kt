package com.yet1other.bit.service

import com.yet1other.bit.messaging.RuntimeMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class MeshStopWakeLockTest {
    private val calls = mutableListOf<String>()
    private val lock = MeshStopWakeLock(acquire = { calls += "acquire" }, release = { calls += "release" })
    private val inFront = MutableStateFlow(true)
    private val background = MutableStateFlow(false)
    private val mode = MutableStateFlow(RuntimeMode.Foreground)

    private fun TestScope.follow() = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
        lock.follow(inFront, background, mode)
    }

    @Test
    fun heldFromTheLeaveUntilTheMeshIsStopped() = runTest {
        follow()
        assertEquals(emptyList(), calls)

        inFront.value = false
        assertEquals(listOf("acquire"), calls)
        mode.value = RuntimeMode.Stopped

        assertEquals(listOf("acquire", "release"), calls)
    }

    @Test
    fun theReturnLetsGoAndTheNextLeaveTakesItAgain() = runTest {
        follow()

        inFront.value = false
        inFront.value = true
        assertEquals(listOf("acquire", "release"), calls)

        inFront.value = false
        assertEquals(listOf("acquire", "release", "acquire"), calls)
    }

    @Test
    fun aMeshThatWorksInTheBackgroundNeedsNoneUntilTheUserTurnsItOff() = runTest {
        background.value = true
        follow()
        inFront.value = false
        assertEquals(emptyList(), calls)

        background.value = false
        assertEquals(listOf("acquire"), calls)
        background.value = true
        assertEquals(listOf("acquire", "release"), calls)
    }

    @Test
    fun aLeaveWhileTheMeshStartsHoldsItOnce() = runTest {
        mode.value = RuntimeMode.Starting
        follow()

        inFront.value = false
        mode.value = RuntimeMode.Foreground

        assertEquals(listOf("acquire"), calls)
    }

    @Test
    fun withoutAMeshThereIsNothingToWaitFor() = runTest {
        listOf(RuntimeMode.Stopped, RuntimeMode.NoIdentity, RuntimeMode.Locked, RuntimeMode.Failed).forEach { mode.value = it }
        follow()

        inFront.value = false

        assertEquals(emptyList(), calls)
    }

    @Test
    fun aWipeLetsGo() = runTest {
        val following = follow()
        inFront.value = false

        following.cancelAndJoin()

        assertEquals(listOf("acquire", "release"), calls)
    }
}
