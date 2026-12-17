package com.yet1other.bit

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Brings the mesh back after a reboot or an update of the app, with no activity. Not direct-boot aware, so the boot
 * broadcast arrives only after the first unlock, when the keys and the database can be read. Both broadcasts let
 * Android 12 and later start a foreground service from the background; Android 15 allows `connectedDevice` after the
 * boot. [MeshServiceHost.startFromSystem] decides whether the service starts.
 */
internal class MeshRestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in ACTIONS) return
        val pending = goAsync()
        (context.applicationContext as BitMessageApplication).meshService.startFromSystem(done = pending::finish)
    }

    private companion object {
        val ACTIONS = setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)
    }
}
