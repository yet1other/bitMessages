package com.yet1other.bit

import android.content.Intent
import android.os.PowerManager
import android.os.UserManager
import com.yet1other.bit.domain.device.BluetoothPermission
import com.yet1other.bit.domain.identity.IdentityState
import com.yet1other.bit.messaging.RuntimeMode
import com.yet1other.bit.service.MeshServiceController
import com.yet1other.bit.service.MeshServiceFollower
import com.yet1other.bit.service.MeshSystemStart
import com.yet1other.bit.service.RadioStateReporter
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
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

    private val controller = MeshServiceController(
        start = { app.startForegroundService(Intent(app, MeshService::class.java)) },
        // No service here yet: the start is still on its way. Stopping it now would crash the app (the system wants
        // startForeground after every startForegroundService), so [onStartCommand] stops it when it arrives.
        stop = { service?.stopSelf() },
    )

    private val follower = MeshServiceFollower(scope, controller) {
        combine(app.graph.meshRuntime.mode, radioState.startedActivities, app.bluetooth.permission) { mode, started, permission ->
            MeshServiceFollower.Inputs(
                meshRunning = mode == RuntimeMode.Foreground,
                inForeground = started > 0,
                // LocationOff (Android 10 and 11): the permission is granted, only scans have to wait.
                permitted = permission == BluetoothPermission.Granted || permission == BluetoothPermission.LocationOff,
            )
        }
    }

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
        follower.follow()
    }

    fun activityStopped(recreating: Boolean) {
        radioState.activityStopped(recreating)
    }

    /**
     * Emergency wipe, step 1: the service stops and no longer follows the mesh (its radio is switched off and the
     * process restarts next). A start still on its way stops itself in [onStartCommand], and no start without an
     * activity brings it back until a launch is Ready again ([launchReady]).
     */
    fun stopForWipe() = follower.stopForWipe()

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
                    follower.follow()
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
                    follower.follow()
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
        /**
         * The modes a starting mesh ends in. Stopped is the mode before it starts, also after a stop in this process; a wait that a stop
         * overtakes ends in [MeshSystemStart], with the setting or its time limit.
         */
        val SETTLED = setOf(RuntimeMode.Foreground, RuntimeMode.NoIdentity, RuntimeMode.Locked, RuntimeMode.Failed)
    }
}
