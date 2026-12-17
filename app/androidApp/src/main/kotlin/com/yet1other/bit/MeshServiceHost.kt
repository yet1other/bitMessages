package com.yet1other.bit

import android.content.Intent
import android.os.UserManager
import com.yet1other.bit.domain.device.BluetoothPermission
import com.yet1other.bit.domain.identity.IdentityState
import com.yet1other.bit.messaging.RuntimeMode
import com.yet1other.bit.service.MeshServiceController
import com.yet1other.bit.service.MeshSystemStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Connects [MeshServiceController] to the process: the mode of the mesh, the started activities and the Bluetooth
 * permission go in, [MeshService] comes out. Main thread only.
 *
 * Without an activity the service runs only after [MeshSystemStart] said Go: from [startFromSystem] (the boot after
 * the first unlock, an update of the app) or from a sticky restart after a kill ([onStartCommand]).
 */
internal class MeshServiceHost(private val app: BitMessageApplication) {
    private val scope = MainScope()
    private val startedActivities = MutableStateFlow(0)
    private var observing: Job? = null
    private var service: MeshService? = null
    private var stoppedForWipe = false

    private val controller = MeshServiceController(
        start = { app.startForegroundService(Intent(app, MeshService::class.java)) },
        // No service here yet: the start is still on its way. Stopping it now would crash the app (the system wants
        // startForeground after every startForegroundService), so [onStartCommand] stops it when it arrives.
        stop = { service?.stopSelf() },
    )

    private val systemStart = MeshSystemStart(
        unlocked = { app.getSystemService(UserManager::class.java).isUserUnlocked },
        // Reading it runs the launch: an unfinished wipe first, then the database version, then the graph.
        appReady = { app.start is AppStart.Ready },
        wiping = { stoppedForWipe },
        permitted = { app.bluetooth.permission.value == BluetoothPermission.Granted },
        meshOn = { app.graph.settingsRepository.meshOn.first() },
        identityReady = { app.graph.identityRepository.state.first { it !is IdentityState.Loading } is IdentityState.Ready },
        meshRunning = { app.graph.meshRuntime.mode.first { it in SETTLED } == RuntimeMode.Foreground },
    )

    /** The first one starts to observe, so a process without an activity never builds the graph for the service. */
    fun activityStarted() {
        startedActivities.value++
        observe()
    }

    fun activityStopped() {
        startedActivities.value--
    }

    /** Started once per process; after [stopForWipe] never again. */
    private fun observe() {
        if (observing == null) observing = scope.launch {
            combine(app.graph.meshRuntime.mode, startedActivities, app.bluetooth.permission) { mode, started, permission ->
                controller.update(
                    meshRunning = mode == RuntimeMode.Foreground,
                    inForeground = started > 0,
                    // LocationOff (Android 10 and 11): the permission is granted, only scans have to wait.
                    permitted = permission == BluetoothPermission.Granted || permission == BluetoothPermission.LocationOff,
                )
            }.collect {}
        }
    }

    /**
     * Emergency wipe, step 1: the service stops and no longer follows the mesh (its radio is switched off and the
     * process restarts next). A start still on its way stops itself in [onStartCommand], and no start without an
     * activity brings it back in this process.
     */
    fun stopForWipe() {
        stoppedForWipe = true
        observing?.cancel()
        observing = Job().apply { cancel() }
        controller.update(meshRunning = false, inForeground = false, permitted = false)
    }

    /**
     * The boot after the first unlock, or an update of the app ([MeshRestartReceiver]): the service starts only
     * when [MeshSystemStart] says Go. [done] ends the broadcast.
     */
    fun startFromSystem(done: () -> Unit) {
        scope.launch {
            try {
                if (systemStart.decide() == MeshSystemStart.Result.Go) {
                    controller.startFromBackground()
                    observe()
                }
            } finally {
                done()
            }
        }
    }

    /**
     * [goForeground] always comes first, the decision to stop after it (see the stop of the controller). [restarted]:
     * the system restarted the sticky service after a kill, with no intent; it stays only if [MeshSystemStart] says
     * Go. A refusal stops it, with no retry: the next time the app opens, it starts as usual.
     */
    fun onStartCommand(started: MeshService, startId: Int, restarted: Boolean, goForeground: () -> Unit) {
        val shown = controller.attempt(goForeground)
        when {
            !shown -> started.stopSelf(startId)
            controller.wanted -> service = started
            restarted -> scope.launch {
                if (systemStart.decide() == MeshSystemStart.Result.Go) {
                    controller.adopt()
                    service = started
                    observe()
                } else if (service == null) {
                    started.stopSelf(startId)
                }
            }
            else -> started.stopSelf(startId)
        }
    }

    fun onDestroy(stopped: MeshService) {
        if (service === stopped) service = null
    }

    private companion object {
        /** The modes a starting mesh ends in; Stopped is the mode before it starts. */
        val SETTLED = setOf(RuntimeMode.Foreground, RuntimeMode.NoIdentity, RuntimeMode.Locked, RuntimeMode.Failed)
    }
}
