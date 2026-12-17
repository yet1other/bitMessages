package com.yet1other.bit.service

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MeshServiceControllerTest {
    private var starts = 0
    private var stops = 0
    private var refusal: RuntimeException? = null
    private val controller = MeshServiceController(
        start = {
            starts++
            refusal?.let { throw it }
        },
        stop = { stops++ },
    )

    private fun update(running: Boolean = true, foreground: Boolean = true, permitted: Boolean = true) =
        controller.update(running, foreground, permitted)

    @Test
    fun startsOnlyWithAllThreeConditions() {
        for (running in listOf(false, true)) for (foreground in listOf(false, true)) for (permitted in listOf(false, true)) {
            if (running && foreground && permitted) continue
            update(running, foreground, permitted)
            assertEquals(0, starts, "running=$running foreground=$foreground permitted=$permitted")
            assertFalse(controller.wanted)
        }
        update()
        assertEquals(1, starts)
        assertTrue(controller.wanted)
        assertEquals(0, stops)
    }

    @Test
    fun aMeshThatStartedInTheBackgroundGetsItsServiceOnTheReturnToTheForeground() {
        update(foreground = false)
        assertEquals(0, starts)
        update()
        assertEquals(1, starts)
    }

    @Test
    fun startsWhenThePermissionIsGrantedWhileTheMeshRuns() {
        update(permitted = false)
        assertEquals(0, starts)
        update()
        assertEquals(1, starts)
    }

    @Test
    fun staysUpInTheBackgroundAndIsNotStartedAgainOnTheReturn() {
        update()
        update(foreground = false)
        update(foreground = false, permitted = false)
        update()
        assertEquals(1, starts)
        assertEquals(0, stops)
        assertTrue(controller.wanted)
    }

    @Test
    fun stopsOnceWhenTheMeshStopsAlsoInTheBackgroundAndStartsWithTheNextRun() {
        update()
        update(foreground = false)
        update(running = false, foreground = false)
        update(running = false)
        assertEquals(1, stops)
        assertFalse(controller.wanted)
        update()
        assertEquals(2, starts)
    }

    @Test
    fun aRefusedStartIsTriedAgainOnlyAtTheNextForeground() {
        // ForegroundServiceStartNotAllowedException is an IllegalStateException.
        for (cause in listOf(IllegalStateException("not allowed"), SecurityException("no permission"))) {
            starts = 0
            refusal = cause
            update()
            assertFalse(controller.wanted)
            update()
            assertEquals(1, starts, "no retry in the same foreground")

            refusal = null
            update(foreground = false)
            assertEquals(1, starts, "no retry in the background")
            update()
            assertEquals(2, starts)
            assertTrue(controller.wanted)
            update(running = false)
        }
    }

    @Test
    fun aRefusalInsideTheServiceIsTriedAgainAtTheNextForeground() {
        update()
        assertFalse(controller.attempt { throw SecurityException("type") })
        assertFalse(controller.wanted)
        update()
        assertEquals(1, starts)
        update(foreground = false)
        update()
        assertEquals(2, starts)
    }

    @Test
    fun aStartFromTheBackgroundKeepsTheServiceUntilTheMeshStops() {
        controller.startFromBackground()
        assertEquals(1, starts)
        assertTrue(controller.wanted)

        // No activity: the mesh running in the background keeps the service, and so does opening the app.
        update(foreground = false)
        update()
        assertEquals(1, starts)
        assertEquals(0, stops)

        update(running = false)
        assertEquals(1, stops)
    }

    @Test
    fun aRefusedStartFromTheBackgroundIsNotRetriedThere() {
        refusal = IllegalStateException("not allowed")
        controller.startFromBackground()
        assertFalse(controller.wanted)

        refusal = null
        update(foreground = false)
        assertEquals(1, starts, "no retry in the background")
        update()
        assertEquals(2, starts, "the next time the app opens, it starts as usual")
    }

    @Test
    fun anAdoptedStickyRestartIsKeptAndStoppedWithTheMesh() {
        controller.adopt()
        assertTrue(controller.wanted)
        update(foreground = false)
        assertEquals(0, starts)
        assertEquals(0, stops)

        update(running = false, foreground = false)
        assertEquals(1, stops)
    }
}
