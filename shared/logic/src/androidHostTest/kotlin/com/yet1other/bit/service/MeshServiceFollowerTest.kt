package com.yet1other.bit.service

import com.yet1other.bit.service.MeshServiceFollower.Inputs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MeshServiceFollowerTest {
    private var starts = 0
    private var stops = 0
    private var inputsBuilt = 0
    private val controller = MeshServiceController(start = { starts++ }, stop = { stops++ })
    private val state = MutableStateFlow(Inputs(meshRunning = false, inForeground = true, permitted = true))
    private val scope = TestScope(UnconfinedTestDispatcher())
    private val follower = MeshServiceFollower(scope, controller) {
        inputsBuilt++
        state
    }

    private fun mesh(running: Boolean) {
        state.value = Inputs(meshRunning = running, inForeground = true, permitted = true)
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
