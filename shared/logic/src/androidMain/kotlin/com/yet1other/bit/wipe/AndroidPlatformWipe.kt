package com.yet1other.bit.wipe

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ShortcutManager
import android.os.Build
import com.yet1other.bit.database.driver.androidDatabaseExists
import com.yet1other.bit.database.driver.androidSavedToKeep
import com.yet1other.bit.database.driver.deleteAndroidDatabase
import com.yet1other.bit.domain.audio.VoiceDrafts
import com.yet1other.bit.notifications.clearForWipe
import com.yet1other.bit.notifications.keptAfterReply
import java.io.File
import java.io.IOException

internal class AndroidPlatformWipe(
    private val context: Context,
    private val stopMeshService: () -> Unit,
) : PlatformWipe {

    override fun stopService() = stopMeshService()

    override fun databaseExists() = androidDatabaseExists(context)

    override fun savedToKeep() = androidSavedToKeep(context)

    override fun deleteDatabase() = deleteAndroidDatabase(context)

    override fun deleteFiles() {
        val folders = androidWipeFolders(context.filesDir, context.noBackupFilesDir, context.cacheDir, context.codeCacheDir)
        val left = folders.count { !emptyOrGone(it) }
        if (left > 0) throw IOException("$left folders not emptied")
    }

    override suspend fun clearSystemTraces() {
        context.getSystemService(ShortcutManager::class.java)?.removeAllDynamicShortcuts()
        val notifications = context.getSystemService(NotificationManager::class.java) ?: return
        clearForWipe(
            cancelAll = notifications::cancelAll,
            // Before Android 15 nothing is kept, and the one of a service that is stopping goes with the service.
            left = {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                    emptyList()
                } else {
                    notifications.activeNotifications.filter { it.notification.flags and Notification.FLAG_FOREGROUND_SERVICE == 0 }
                }
            },
            kept = { it.notification.keptAfterReply },
            empty = { notifications.notify(it.tag, it.id, empty(it.notification)) },
        )
    }

    /** Says nothing: no name, no text, no link to the chat, and no sound. */
    private fun empty(old: Notification): Notification = Notification.Builder(context, old.channelId)
        .setSmallIcon(old.smallIcon)
        .setOnlyAlertOnce(true)
        .setLocalOnly(true)
        .setVisibility(Notification.VISIBILITY_SECRET)
        .build()
}

/**
 * Architecture §6.6, step 4: the folders the wipe empties. Under filesDir what later milestones keep (media, partial,
 * avatar); under noBackupFilesDir the voice drafts (ADR-040) and the
 * files of the chats (ADR-049, gone before the database already), but not the folder itself, which holds the wipe marker;
 * and the caches.
 */
internal fun androidWipeFolders(files: File, noBackup: File, cache: File, codeCache: File): List<File> =
    listOf("media", "partial", "avatar").map { File(files, it) } + listOf(VoiceDrafts.FOLDER, "files").map { File(noBackup, it) } + cache + codeCache

/** Removes what is inside [folder] (the folder itself may stay); true when nothing is left in it. */
internal fun emptyOrGone(folder: File): Boolean {
    if (!folder.exists()) return true
    folder.listFiles()?.forEach { it.deleteRecursively() }
    return folder.listFiles().isNullOrEmpty()
}
