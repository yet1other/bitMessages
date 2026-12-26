package com.yet1other.bit

import android.content.Context
import com.yet1other.bit.background.ScreenPresence
import com.yet1other.bit.database.driver.androidDatabaseDriverFactory
import com.yet1other.bit.database.driver.androidDatabaseVersionCheck
import com.yet1other.bit.di.createAndroidAppGraph
import com.yet1other.bit.domain.device.BluetoothAccess
import com.yet1other.bit.domain.device.NotificationAccess
import com.yet1other.bit.service.RadioStateReporter
import com.yet1other.bit.wipe.AndroidWipe

/**
 * The Android launch: an unfinished emergency wipe is finished first (architecture §7.5), then the database check,
 * then the graph if the file can be opened. [bluetooth] and [notifications] are asked for only then, so neither the
 * newer-database screen nor the screen of a wipe that failed again creates them. Main thread, once per process.
 *
 * After a wipe [restartApp] starts the process again on C1; [stopMeshService] stops the foreground service at the
 * start of a wipe.
 *
 * [radioState] reaches the radio only when there is a graph, and before it is built: the graph starts the mesh. It also tells the graph whether the app is on screen.
 */
fun startAndroidApp(
    context: Context,
    bluetooth: () -> BluetoothAccess,
    notifications: () -> NotificationAccess,
    radioState: RadioStateReporter,
    stopMeshService: () -> Unit,
    restartApp: () -> Unit,
): AppStart {
    val wipe = AndroidWipe(context.applicationContext, stopMeshService, restartApp)
    return launchApp(wipe.service, wipe.radio, wipe.database, check = { androidDatabaseVersionCheck(context) }) {
        radioState.attach(wipe.powerProfiles)
        createAndroidAppGraph(
            context = context,
            bluetooth = bluetooth(),
            notifications = notifications(),
            presence = ScreenPresence(radioState.inFront),
            radio = wipe.radio.current(),
            database = wipe.database.current(androidDatabaseDriverFactory(context)),
            secrets = wipe.secrets,
            wipe = wipe.service,
        ).also {
            wipe.keep.attach(it.savedRestore)
            wipe.audio.attach(it.audioShutdown)
            wipe.files.attach(it.fileStore)
        }
    }
}
