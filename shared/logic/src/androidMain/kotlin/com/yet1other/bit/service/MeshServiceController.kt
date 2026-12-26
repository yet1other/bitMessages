package com.yet1other.bit.service

import com.yet1other.bit.common.Log

/**
 * Decides when the Android foreground service of the mesh runs (architecture §7.3). The service only holds the
 * process: it owns neither the mesh nor the graph.
 *
 * It starts when the mesh starts or runs, the app is in the foreground and the Bluetooth permissions are granted (Android 14
 * refuses a `connectedDevice` service without them), and stops only when the mesh stops. A start the system refuses
 * is tried again the next time the app comes to the foreground, not before.
 *
 * Without an activity the service runs only after [MeshSystemStart] said Go: [startFromBackground] at the boot or an
 * update of the app, [adopt] for the sticky restart after a kill.
 *
 * Not thread-safe: every call comes from the main thread.
 */
class MeshServiceController(
    /** Asks the system for the service; may throw what the system throws when it refuses. */
    private val start: () -> Unit,
    private val stop: () -> Unit,
) {
    /** False for a service the system runs without a running mesh: it must stop itself. */
    var wanted: Boolean = false
        private set

    private var refusedInThisForeground = false

    fun update(meshRunning: Boolean, inForeground: Boolean, permitted: Boolean) {
        if (!meshRunning || !inForeground) refusedInThisForeground = false
        when {
            !meshRunning -> if (wanted) {
                wanted = false
                stop()
            }
            wanted || !inForeground || !permitted || refusedInThisForeground -> Unit
            else -> {
                wanted = true
                attempt(start)
            }
        }
    }

    /**
     * The boot or an update of the app, with the mesh already running: asks for the service from the background,
     * which Android allows while it delivers those broadcasts. A refusal is not tried again until the app opens.
     */
    fun startFromBackground() {
        if (wanted) return
        wanted = true
        attempt(start)
    }

    /** The sticky restart: the system started the service itself, and it is already in the foreground. */
    fun adopt() {
        wanted = true
    }

    /**
     * Runs a step the system may refuse: the start request here, `startForeground` in the service. False when it was
     * refused; the app goes on without the service.
     *
     * `ForegroundServiceStartNotAllowedException` (API 31) and the service type exceptions (API 34) are
     * [IllegalStateException]s; catching the parent needs no API check.
     */
    fun attempt(step: () -> Unit): Boolean = try {
        step()
        true
    } catch (e: IllegalStateException) {
        refused(e)
    } catch (e: SecurityException) {
        refused(e)
    }

    private fun refused(cause: Exception): Boolean {
        Log.w(TAG, "foreground service refused: ${cause::class.simpleName}")
        wanted = false
        refusedInThisForeground = true
        return false
    }

    private companion object {
        const val TAG = "MeshService"
    }
}
