package com.yet1other.bit.service

import com.yet1other.bit.messaging.RuntimeMode
import com.yet1other.bit.service.MeshServiceFollower.Inputs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class MeshServiceFollowerTest {
    private var starts = 0
    private var stops = 0
    private var inputsBuilt = 0
    private val controller = MeshServiceController(start = { starts++ }, stop = { stops++ })
    private val state = MutableStateFlow(Inputs(RuntimeMode.Stopped, inForeground = true, permitted = true, comingUp = true))
    private val scope = TestScope(UnconfinedTestDispatcher())
    private val follower = MeshServiceFollower(scope, controller) {
        inputsBuilt++
        state
    }

    private fun mesh(running: Boolean) {
        state.value = Inputs(if (running) RuntimeMode.Foreground else RuntimeMode.Stopped, inForeground = true, permitted = true, comingUp = true)
    }

    @Test
    fun aResumedWipeThenOnboardingGetsTheService() {
        // The launch finishes an interrupted wipe: the wipe stops the service on the way, then the launch is Ready.
        follower.stopForWipe()
        follower.launchReady()

        // The activity starts on onboarding (no identity, no mesh), then onboarding finishes and the mesh runs.
        follower.follow()
        assertFalse(controller.wanted)
        mesh(running = true)

        assertTrue(controller.wanted)
        assertEquals(1, starts)
    }

    @Test
    fun aWipeInARunningProcessKeepsTheServiceOff() {
        follower.follow()
        mesh(running = true)
        assertEquals(1, starts)

        follower.stopForWipe()
        assertEquals(1, stops)
        assertFalse(controller.wanted)

        // Nothing brings it back before the process ends: not a new activity, not the mesh.
        follower.follow()
        mesh(running = false)
        mesh(running = true)
        assertEquals(1, starts)
        assertTrue(follower.stoppedForWipe)
    }

    private fun mode(mode: RuntimeMode, inForeground: Boolean = true, permitted: Boolean = true, comingUp: Boolean = true) {
        state.value = Inputs(mode, inForeground, permitted, comingUp)
    }

    @Test
    fun aLeaveWhileTheMeshStartsLeavesItWithItsService() {
        follower.follow()
        mode(RuntimeMode.Starting)
        assertEquals(1, starts)

        mode(RuntimeMode.Starting, inForeground = false)
        mode(RuntimeMode.Foreground, inForeground = false)
        assertEquals(1 to 0, starts to stops)

        mode(RuntimeMode.Stopped, inForeground = false)
        assertEquals(1 to 1, starts to stops)
    }

    @Test
    fun aLeaveBeforeTheMeshBeginsAsksForTheServiceWhichThenFollowsTheMesh() {
        follower.follow()
        assertEquals(0, starts, "an opening alone asks for nothing")

        follower.leaves()
        mode(RuntimeMode.Stopped, inForeground = false)
        assertEquals(1 to 0, starts to stops)
        mode(RuntimeMode.Starting, inForeground = false)
        mode(RuntimeMode.Foreground, inForeground = false)
        scope.advanceTimeBy(60_000)
        assertEquals(1 to 0, starts to stops)

        mode(RuntimeMode.Stopped, inForeground = false)
        assertEquals(1 to 1, starts to stops)
    }

    @Test
    fun aMeshThatDoesNotComeEndsTheService() {
        follower.follow()
        follower.leaves()
        mode(RuntimeMode.Stopped, inForeground = false, comingUp = false)
        assertEquals(1 to 1, starts to stops, "no identity")

        mode(RuntimeMode.Stopped)
        follower.leaves()
        mode(RuntimeMode.Stopped, inForeground = false)
        scope.advanceTimeBy(MeshServiceFollower.COMING_UP_MILLIS + 1)
        assertEquals(2 to 2, starts to stops, "nothing came in time")
    }

    @Test
    fun aLeaveWithoutIdentityPermissionOrAfterAWipeAsksForNothing() {
        follower.follow()
        mode(RuntimeMode.Stopped, comingUp = false)
        follower.leaves()
        mode(RuntimeMode.Stopped, permitted = false)
        follower.leaves()
        mode(RuntimeMode.Stopped)
        follower.stopForWipe()
        follower.leaves()

        assertEquals(0, starts)
    }

    @Test
    fun aMeshThatStartsWithoutAnActivityOrThePermissionGetsNoService() {
        follower.follow()

        mode(RuntimeMode.Starting, inForeground = false)
        mode(RuntimeMode.Starting, permitted = false)

        assertEquals(0, starts)
    }

    @Test
    fun aStartThatEndsWithoutAMeshEndsTheService() {
        follower.follow()

        listOf(RuntimeMode.NoIdentity, RuntimeMode.Locked, RuntimeMode.Failed).forEachIndexed { index, end ->
            mode(end)
            assertEquals(index, starts)
            mode(RuntimeMode.Starting)
            mode(end)
            assertEquals(index + 1 to index + 1, starts to stops)
        }
    }

    @Test
    fun followsOncePerLaunch() {
        follower.follow()
        follower.follow()
        mesh(running = true)

        assertEquals(1, inputsBuilt)
        assertEquals(1, starts)
    }

    @Test
    fun nothingIsBuiltUntilTheFirstFollow() {
        follower.launchReady()

        assertEquals(0, inputsBuilt)
    }
}
