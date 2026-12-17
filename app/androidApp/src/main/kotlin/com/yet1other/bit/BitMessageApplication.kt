package com.yet1other.bit

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import com.yet1other.bit.di.AppGraph

/** Owns the app graph for the process; the activity's `LaunchComponent` takes the root factory from it. */
class BitMessageApplication : Application() {
    val bluetooth: AndroidBluetoothAccess by lazy { AndroidBluetoothAccess(this) }

    /**
     * Decided once per process, before anything touches the database (package A). Unless it is [AppStart.Ready] the
     * activity's `LaunchComponent` shows only one screen (a newer database, or a wipe that failed again) and the app
     * never reads [graph], [bluetooth] or [debugLinks], nor starts [meshService].
     */
    val start: AppStart by lazy {
        startAndroidApp(
            context = this,
            bluetooth = { bluetooth },
            radioState = meshService.radioState,
            stopMeshService = meshService::stopForWipe,
            restartApp = ::restart,
        )
            // A launch that finished an interrupted wipe stopped the service on the way; the new graph may run it again.
            .also { if (it is AppStart.Ready) meshService.launchReady() }
    }

    val graph: AppGraph by lazy { (start as AppStart.Ready).graph }
    internal val meshService = MeshServiceHost(this)
    val debugLinks: (String) -> Unit by lazy { BuildMode.debugLinks(graph) }

    /**
     * After an emergency wipe: a new process on C1. The old one holds the wiped identity in memory and a mesh runtime
     * that has no stop yet, so it ends here. MeshService was stopped at the start of the wipe; if the system still
     * restarts it (sticky), the new process finds no identity and the service stops at once.
     */
    private fun restart() {
        startActivity(Intent.makeRestartActivityTask(ComponentName(this, MainActivity::class.java)))
        Runtime.getRuntime().exit(0)
    }
}
