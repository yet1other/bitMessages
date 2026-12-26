package com.yet1other.bit.service

import com.yet1other.bit.messaging.RuntimeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * Feeds [MeshServiceController] with what the process knows: the mode of the mesh, the started activities and the
 * Bluetooth permission ([Inputs]). It follows once per launch, from the first activity or the first start the system
 * made, so a process with neither never builds the graph for the service.
 *
 * An emergency wipe stops following ([stopForWipe]) and nothing follows again in that process, with one exception:
 * a launch that finished an interrupted wipe and is Ready ([launchReady]). Its graph is new and has no identity, so
 * the mesh can only start after onboarding, and the service must follow it then.
 *
 * Main thread only.
 */
class MeshServiceFollower(
    private val scope: CoroutineScope,
    private val controller: MeshServiceController,
    /** Read on the first [follow] only: the graph exists by then. */
    private val inputs: () -> Flow<Inputs>,
) {
    /** [comingUp]: the mesh has not begun, but nothing speaks against it: the identity is there or still being read. */
    class Inputs(val mode: RuntimeMode, val inForeground: Boolean, val permitted: Boolean, val comingUp: Boolean)

    /** From the start of the mesh to its end (ADR-054), so a user who leaves while it starts leaves it with its service. */
    private val RuntimeMode.needsService: Boolean
        get() = when (this) {
            RuntimeMode.Starting, RuntimeMode.Foreground -> true
            RuntimeMode.Stopped, RuntimeMode.NoIdentity, RuntimeMode.Locked, RuntimeMode.Failed -> false
        }

    /** True from [stopForWipe] until a launch is Ready again ([launchReady]). */
    var stoppedForWipe: Boolean = false
        private set

    private var observing: Job? = null
    private var latest: Inputs? = null
    private var leftBeforeStart: Job? = null

    fun follow() {
        if (observing != null || stoppedForWipe) return
        observing = scope.launch {
            inputs().collect {
                latest = it
                update()
            }
        }
    }

    private fun update() {
        val now = latest ?: return
        if (now.mode != RuntimeMode.Stopped) leftBeforeStart?.let {
            it.cancel()
            leftBeforeStart = null
        }
        val waits = leftBeforeStart != null && now.comingUp
        controller.update(now.mode.needsService || waits, now.inForeground, now.permitted)
    }

    /**
     * The user leaves, and the last activity still counts as started. A mesh that has not begun (a cold start, left within a second) begins
     * when nobody may ask for the service any more, and Android would freeze the process with its radio on. So the service is asked for now
     * and waits for the mesh, [COMING_UP_MILLIS] at most.
     */
    fun leaves() {
        val now = latest ?: return
        if (stoppedForWipe || controller.wanted || now.mode != RuntimeMode.Stopped || !now.comingUp || !now.permitted) return
        leftBeforeStart = scope.launch {
            delay(COMING_UP_MILLIS)
            leftBeforeStart = null
            update()
        }
        controller.startFromBackground()
    }

    /** Emergency wipe, step 1: the service stops and no longer follows the mesh. */
    fun stopForWipe() {
        stoppedForWipe = true
        observing?.cancel()
        observing = null
        latest = null
        leftBeforeStart?.cancel()
        leftBeforeStart = null
        controller.update(meshRunning = false, inForeground = false, permitted = false)
    }

    /**
     * The launch is Ready. After a launch that finished an interrupted wipe (which ran [stopForWipe] on the way), the
     * new graph may run the mesh again. A wipe started later in the process ends the process, so it never meets this.
     */
    fun launchReady() {
        stoppedForWipe = false
    }

    companion object {
        const val COMING_UP_MILLIS: Long = 8_000
    }
}
