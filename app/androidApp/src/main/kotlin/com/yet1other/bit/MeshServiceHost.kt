package com.yet1other.bit

import android.content.Intent
import android.os.PowerManager
import android.os.UserManager
import com.yet1other.bit.common.Log
import com.yet1other.bit.domain.device.BluetoothPermission
import com.yet1other.bit.domain.identity.IdentityState
import com.yet1other.bit.domain.storage.storing
import com.yet1other.bit.messaging.RuntimeMode
import com.yet1other.bit.service.MeshServiceController
import com.yet1other.bit.service.MeshServiceFollower
import com.yet1other.bit.service.MeshStopWakeLock
import com.yet1other.bit.service.MeshSystemStart
import com.yet1other.bit.service.RadioStateReporter
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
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

    /** Counts the started activities and tells the radio where the app is. */
    val radioState = RadioStateReporter(screenOn = { app.getSystemService(PowerManager::class.java).isInteractive })
    private var service: MeshService? = null

    /** The notification has its action: the mesh works in the background now (ADR-054, amendment 2026-12-25). */
    var canTurnOffInBackground: Boolean = false
        private set
    private var followingSetting: Job? = null

    private val wakeLock by lazy {
        app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bitMessages:mesh-stop")
            .apply { setReferenceCounted(false) }
    }
    private val stopWakeLock = MeshStopWakeLock(
        acquire = { wakeLock.acquire(MeshStopWakeLock.LIMIT_MILLIS) },
        release = { wakeLock.release() },
    )

    private val controller = MeshServiceController(
        start = { app.startForegroundService(Intent(app, MeshService::class.java)) },
        // No service here yet: the start is still on its way. Stopping it now would crash the app (the system wants
        // startForeground after every startForegroundService), so [onStartCommand] stops it when it arrives.
        stop = { service?.stopSelf() },
    )

    private val follower = MeshServiceFollower(scope, controller) {
        combine(app.graph.meshRuntime.mode, radioState.startedActivities, app.bluetooth.permission, comingUp()) { mode, started, permission, comingUp ->
            MeshServiceFollower.Inputs(
                mode = mode,
                inForeground = started > 0,
                // LocationOff (Android 10 and 11): the permission is granted, only scans have to wait.
                permitted = permission == BluetoothPermission.Granted || permission == BluetoothPermission.LocationOff,
                comingUp = comingUp,
            )
        }
    }

    /** Until the setting is read it counts as on: the first answer must not wait for the database. */
    private fun comingUp() = combine(
        app.graph.identityRepository.state,
        app.graph.settingsRepository.meshOn.onStart { emit(true) }.catch { emit(false) },
    ) { identity, on -> on && (identity is IdentityState.Loading || identity is IdentityState.Ready) }

    private val systemStart = MeshSystemStart(
        unlocked = { app.getSystemService(UserManager::class.java).isUserUnlocked },
        // Reading it runs the launch: an unfinished wipe first, then the database version, then the graph.
        // The radio learns first that there is no activity: its default is the foreground.
        appReady = {
            radioState.startedBySystem()
            app.start is AppStart.Ready
        },
        wiping = { follower.stoppedForWipe },
        permitted = { app.bluetooth.permission.value == BluetoothPermission.Granted },
        meshOn = { app.graph.settingsRepository.meshOn.first() },
        // The graph exists once appReady said so.
        backgroundMesh = flow { emitAll(app.graph.settingsRepository.backgroundMesh) },
        identityReady = { app.graph.identityRepository.state.first { it !is IdentityState.Loading } is IdentityState.Ready },
        meshRunning = { app.graph.meshRuntime.mode.first { it in SETTLED } == RuntimeMode.Foreground },
    )

    /** The first one starts to observe, so a process without an activity never builds the graph for the service. */
    fun activityStarted() {
        radioState.activityStarted()
        follow()
    }

    private fun follow() {
        follower.follow()
        if (followingSetting != null || follower.stoppedForWipe) return
        followingSetting = scope.launch {
            val backgroundMesh = app.graph.settingsRepository.backgroundMesh.catch { emit(false) }.distinctUntilChanged()
            launch { stopWakeLock.follow(radioState.inFront, backgroundMesh, app.graph.meshRuntime.mode) }
            backgroundMesh.collect { on ->
                canTurnOffInBackground = on
                if (controller.wanted) service?.showAgain()
            }
        }
    }

    /**
     * The action of the notification ([MeshBackgroundReceiver]). It changes the setting alone; who owns the mesh stops it, at once when
     * the app has been away for long, and the service ends with the mesh. [done] ends the broadcast.
     */
    fun turnOffInBackground(done: () -> Unit) {
        radioState.startedBySystem()
        if (app.start !is AppStart.Ready || follower.stoppedForWipe) return done()
        scope.launch {
            try {
                storing(onNotStored = { Log.w(TAG, "work in the background is still on: not stored") }) {
                    app.graph.settingsRepository.setBackgroundMesh(false)
                }
            } finally {
                done()
            }
        }
    }

    fun activityStopped(recreating: Boolean) {
        if (!recreating && radioState.startedActivities.value == 1) follower.leaves()
        radioState.activityStopped(recreating)
    }

    /**
     * Emergency wipe, step 1: the service stops and no longer follows the mesh (its radio is switched off and the
     * process restarts next). A start still on its way stops itself in [onStartCommand], and no start without an
     * activity brings it back until a launch is Ready again ([launchReady]).
     */
    fun stopForWipe() {
        followingSetting?.cancel()
        followingSetting = null
        follower.stopForWipe()
    }

    /** The launch is Ready: after one that finished an interrupted wipe, the service may follow the new graph. */
    fun launchReady() = follower.launchReady()

    /**
     * The boot after the first unlock, or an update of the app ([MeshRestartReceiver]): the service starts only
     * when [MeshSystemStart] says Go. [done] ends the broadcast.
     */
    fun startFromSystem(done: () -> Unit) {
        scope.launch {
            try {
                if (systemStart.decide() == MeshSystemStart.Result.Go) {
                    controller.startFromBackground()
                    follow()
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
                    follow()
                    // The setting may be known already, and the first notification was made without it.
                    started.showAgain()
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
        const val TAG = "MeshService"

        /**
         * The modes a starting mesh ends in. Stopped is the mode before it starts, also after a stop in this process; a wait that a stop
         * overtakes ends in [MeshSystemStart], with the setting or its time limit.
         */
        val SETTLED = setOf(RuntimeMode.Foreground, RuntimeMode.NoIdentity, RuntimeMode.Locked, RuntimeMode.Failed)
    }
}
