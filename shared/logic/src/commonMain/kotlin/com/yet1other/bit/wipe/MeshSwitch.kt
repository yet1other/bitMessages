package com.yet1other.bit.wipe

import com.yet1other.bit.common.Log
import com.yet1other.bit.messaging.MeshRuntime
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The current graph's mesh, as a wipe ends it in an app whose process goes on (iOS): its session keys are zeroed and its stack is let go.
 * Nothing of the wipe depends on it: the radio was cut and the database sealed before, and [end] does not wait. Main thread.
 */
internal class MeshSwitch(private val scope: CoroutineScope) {
    private var current: MeshRuntime? = null

    fun attach(mesh: MeshRuntime) {
        current = mesh
    }

    fun end() {
        val mesh = current ?: return
        current = null
        scope.launch {
            if (withTimeoutOrNull(LIMIT) { mesh.stop() } == null) Log.w(TAG, "the wiped mesh did not stop in time")
        }
    }

    private companion object {
        const val TAG = "Wipe"
        val LIMIT = 3.seconds
    }
}
