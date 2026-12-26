package com.yet1other.bit

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** "Turn off in background" of the mesh notification (ADR-054). Not exported: only our own pending intent reaches it, by class name. */
internal class MeshBackgroundReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) =
        (context.applicationContext as BitMessageApplication).meshService.turnOffInBackground(done = goAsync()::finish)
}
