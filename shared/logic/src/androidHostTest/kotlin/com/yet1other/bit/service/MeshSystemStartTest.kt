package com.yet1other.bit.service

import com.yet1other.bit.service.MeshSystemStart.Result
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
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
    private var meshOnFails: Exception? = null
    private var backgroundMesh: Flow<Boolean> = flowOf(true)
    private var identityReady = true
    private var meshRunning = true
    private var meshNeverStarts = false

    private fun check() = MeshSystemStart(
        unlocked = { asked += "unlocked"; unlocked },
        appReady = { asked += "app"; appReady },
        wiping = { asked += "wipe"; wiping },
        permitted = { asked += "permission"; permitted },
        meshOn = {
            asked += "meshOn"
            meshOnFails?.let { throw it }
            meshOn
        },
        backgroundMesh = flow { asked += "background"; emitAll(backgroundMesh) },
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
        assertEquals(listOf("unlocked", "app", "wipe", "permission", "meshOn", "background", "identity", "mode", "wipe"), asked)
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
            backgroundMesh = flowOf(true),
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
    fun workInTheBackgroundTurnedOffStartsNothingAndWaitsForNothing() = runTest {
        backgroundMesh = MutableStateFlow(false)
        meshNeverStarts = true

        assertEquals(Result.BackgroundOff, check().decide())
        assertEquals("background", asked.last())
        assertEquals(0, currentTime)
    }

    /** "Turn off in background" while the mesh starts: it is stopped, and Stopped is also the mode before a start. */
    @Test
    fun turnedOffDuringTheWaitForTheMeshEndsTheWait() = runTest {
        val setting = MutableStateFlow(true)
        backgroundMesh = setting
        meshNeverStarts = true
        launch {
            delay(100)
            setting.value = false
        }

        assertEquals(Result.BackgroundOff, check().decide())
        assertEquals(100, currentTime)
    }

    @Test
    fun aBackgroundSettingThatCannotBeReadCountsAsOff() = runTest {
        backgroundMesh = flow { throw IllegalStateException("setting table cannot be read") }

        assertEquals(Result.BackgroundOff, check().decide())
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

    @Test
    fun aMeshSettingThatCannotBeReadCountsAsOff() = runTest {
        meshOnFails = IllegalStateException("setting table cannot be read")

        assertEquals(Result.MeshOff, check().decide())
        assertEquals(listOf("unlocked", "app", "wipe", "permission", "meshOn"), asked)
    }

    @Test
    fun aDatabaseSealedByAWipeCountsAsOffToo() = runTest {
        // The gate's refusal is a CancellationException, though nothing cancelled this start.
        meshOnFails = CancellationException("database sealed by the emergency wipe")

        assertEquals(Result.MeshOff, check().decide())
    }
}
