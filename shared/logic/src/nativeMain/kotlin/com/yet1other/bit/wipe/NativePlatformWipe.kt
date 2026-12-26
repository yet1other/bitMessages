package com.yet1other.bit.wipe

import com.yet1other.bit.database.driver.deleteNativeDatabase
import com.yet1other.bit.database.driver.nativeDatabaseExists
import com.yet1other.bit.database.driver.nativeSavedToKeep
import com.yet1other.bit.domain.audio.VoiceDrafts
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUserDomainMask
import platform.UserNotifications.UNUserNotificationCenter

@OptIn(ExperimentalForeignApi::class)
internal class NativePlatformWipe : PlatformWipe {

    /** No foreground service on Apple platforms; the radio switch already stopped the radio. */
    override fun stopService() = Unit

    override fun databaseExists() = nativeDatabaseExists()

    override fun savedToKeep() = nativeSavedToKeep()

    override fun deleteDatabase() = deleteNativeDatabase()

    override fun deleteFiles() {
        val folders = wipeFolders(
            support = directory(NSApplicationSupportDirectory),
            caches = directory(NSCachesDirectory),
            temporary = NSTemporaryDirectory().trimEnd('/'),
        )
        val left = folders.count { !emptyOrGone(it) }
        check(left == 0) { "$left folders not emptied" }
    }

    override suspend fun clearSystemTraces() {
        val center = UNUserNotificationCenter.currentNotificationCenter()
        center.removeAllDeliveredNotifications()
        center.removeAllPendingNotificationRequests()
    }

    private fun emptyOrGone(folder: String): Boolean {
        val files = NSFileManager.defaultManager
        if (!files.fileExistsAtPath(folder)) return true
        files.contentsOfDirectoryAtPath(folder, null)?.forEach { files.removeItemAtPath("$folder/$it", null) }
        return files.contentsOfDirectoryAtPath(folder, null).isNullOrEmpty()
    }

    companion object {
        /**
         * Architecture §6.6, step 4: what the app keeps under Application Support (media, partial and avatar from later
         * milestones; [VoiceDrafts.FOLDER], the folder core:audio writes the drafts to, ADR-040; the files of the chats, ADR-049, gone before the
         * database already), the caches and the
         * temporary folder. Not Application Support itself: it holds the database's folder and the wipe marker.
         */
        internal fun wipeFolders(support: String, caches: String, temporary: String): List<String> =
            listOf("media", "partial", "avatar", VoiceDrafts.FOLDER, "files").map { "$support/$it" } + caches + temporary

        fun directory(kind: ULong): String =
            NSSearchPathForDirectoriesInDomains(kind, NSUserDomainMask, true).first() as String

        /** Beside the database's folder, outside anything the wipe deletes. */
        fun markerPath(): String = "${directory(NSApplicationSupportDirectory)}/wipe.marker"
    }
}
