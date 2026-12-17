package com.yet1other.bit

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import com.yet1other.bit.resources.Res
import com.yet1other.bit.resources.service_mesh_channel
import com.yet1other.bit.resources.service_mesh_title
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString

/**
 * Keeps the process running in the background while the mesh is on (architecture §7.3), with an ongoing
 * notification. It owns neither the mesh nor the graph; [MeshServiceHost] decides when it runs. Sticky: after a kill
 * the system starts it again with no intent, and it stays only if the mesh can run (see [MeshServiceHost.onStartCommand]).
 * The notification says only that the mesh is on: no names, messages, peers or counts. Without POST_NOTIFICATIONS the
 * service runs and the system hides the notification.
 */
internal class MeshService : Service() {
    private val host get() = (application as BitMessageApplication).meshService

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        host.onStartCommand(this, startId, restarted = intent == null) {
            startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        host.onDestroy(this)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun notification(): Notification {
        // Blocking: startForeground has a time limit, and this reads two strings of the app's own assets.
        val (channelName, title) = runBlocking { getString(Res.string.service_mesh_channel) to getString(Res.string.service_mesh_title) }
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL_ID, channelName, NotificationManager.IMPORTANCE_LOW))
        // The launcher's intent: brings the running task back instead of a second activity.
        val open = Intent(this, MainActivity::class.java)
            .setAction(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_mesh)
            .setContentTitle(title)
            .setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE))
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOngoing(true)
            .setShowWhen(false)
            .build()
    }

    private companion object {
        const val CHANNEL_ID = "mesh"
        const val NOTIFICATION_ID = 1
    }
}
