package com.yet1other.bit.service

import com.yet1other.bit.service.MeshSystemStart.Result
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The starts the system makes without an activity: the sticky restart after a kill, the boot after the first unlock
 * and the update of the app all go through [MeshSystemStart]; the cases are the ones the lead named.
 */
class MeshSystemStartTest {
    private val asked = mutableListOf<String>()
    private var unlocked = true
    private var appReady = true
    private var wiping = false
    private var permitted = true
    private var meshOn = true
    private var identityReady = true
    private var meshRunning = true
    private var meshNeverStarts = false

    private fun check() = MeshSystemStart(
        unlocked = { asked += "unlocked"; unlocked },
        appReady = { asked += "app"; appReady },
        wiping = { asked += "wipe"; wiping },
        permitted = { asked += "permission"; permitted },
        meshOn = { asked += "meshOn"; meshOn },
        identityReady = { asked += "identity"; identityReady },
        meshRunning = {
            asked += "mode"
            if (meshNeverStarts) awaitCancellation()
            meshRunning
        },
        timeoutMillis = 1_000,
    )

    @Test
    fun aKilledOrRebootedAppWithEverythingInPlaceKeepsTheMesh() = runTest {
        assertEquals(Result.Go, check().decide())
        assertEquals(listOf("unlocked", "app", "wipe", "permission", "meshOn", "identity", "mode", "wipe"), asked)
    }

    @Test
    fun beforeTheFirstUnlockNothingElseIsTouched() = runTest {
        unlocked = false

        assertEquals(Result.Locked, check().decide())
        assertEquals(listOf("unlocked"), asked)
    }

    @Test
    fun aLaunchThatIsNotReadyStopsBeforeBluetoothAndTheGraph() = runTest {
        // A newer database, or an unfinished wipe that failed again: no graph, so no permission read and no mesh.
        appReady = false

        assertEquals(Result.AppNotReady, check().decide())
        assertEquals(listOf("unlocked", "app"), asked)
    }

    @Test
    fun aWipeInThisProcessWins() = runTest {
        wiping = true

        assertEquals(Result.Wiping, check().decide())
        assertEquals(listOf("unlocked", "app", "wipe"), asked)
    }

    @Test
    fun aWipeThatStartsWhileTheMeshStartsStillWins() = runTest {
        val start = MeshSystemStart(
            unlocked = { true },
            appReady = { true },
            wiping = { wiping },
            permitted = { true },
            meshOn = { true },
            identityReady = { true },
            meshRunning = {
                wiping = true
                true
            },
        )

        assertEquals(Result.Wiping, start.decide())
    }

    @Test
    fun aMissingPermissionStopsQuietly() = runTest {
        permitted = false

        assertEquals(Result.NoPermission, check().decide())
        assertEquals(listOf("unlocked", "app", "wipe", "permission"), asked)
    }

    @Test
    fun theMeshTurnedOffStaysOffOverARestart() = runTest {
        meshOn = false

        assertEquals(Result.MeshOff, check().decide())
        assertEquals("meshOn", asked.last())
    }

    @Test
    fun noIdentityStopsQuietly() = runTest {
        // Before onboarding, or after a wipe that finished: a fresh graph with no keys.
        identityReady = false

        assertEquals(Result.NoIdentity, check().decide())
        assertEquals("identity", asked.last())
    }

    @Test
    fun aMeshThatEndsInAnotherModeStopsQuietly() = runTest {
        meshRunning = false

        assertEquals(Result.MeshNotRunning, check().decide())
    }

    @Test
    fun aMeshThatNeverStartsTimesOut() = runTest {
        meshNeverStarts = true

        assertEquals(Result.TimedOut, check().decide())
    }
}
