package com.yet1other.bit.service

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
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
    class Inputs(val meshRunning: Boolean, val inForeground: Boolean, val permitted: Boolean)

    /** True from [stopForWipe] until a launch is Ready again ([launchReady]). */
    var stoppedForWipe: Boolean = false
        private set

    private var observing: Job? = null

    fun follow() {
        if (observing != null || stoppedForWipe) return
        observing = scope.launch {
            inputs().collect { controller.update(it.meshRunning, it.inForeground, it.permitted) }
        }
    }

    /** Emergency wipe, step 1: the service stops and no longer follows the mesh. */
    fun stopForWipe() {
        stoppedForWipe = true
        observing?.cancel()
        observing = null
        controller.update(meshRunning = false, inForeground = false, permitted = false)
    }

    /**
     * The launch is Ready. After a launch that finished an interrupted wipe (which ran [stopForWipe] on the way), the
     * new graph may run the mesh again. A wipe started later in the process ends the process, so it never meets this.
     */
    fun launchReady() {
        stoppedForWipe = false
    }
}
