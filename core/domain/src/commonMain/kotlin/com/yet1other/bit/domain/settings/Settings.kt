package com.yet1other.bit.domain.settings

import kotlinx.coroutines.flow.Flow

/** C10 Appearance: Same as system, Light, Dark. */
enum class ThemeMode { System, Light, Dark }

/**
 * C10 Chats and media, "Live area history" (architecture §6.4). Either way every Live row older than one day goes;
 * [ClearOnLeave] (the default) also clears the history when you enter an area after a while out of one.
 */
enum class LiveHistory {
    /** "Clear when I leave the area". */
    ClearOnLeave,

    /** "Keep for 1 day", across areas. */
    OneDay,
}

/** C10 About. */
data class AboutInfo(val version: String, val protocolVersion: Int)

/** The app version as the platform names it (Android versionName, iOS CFBundleShortVersionString). */
data class AppVersion(val name: String)

/**
 * Each choice is one `setting` row (architecture §6.1): the theme, read receipts, the typing indicator, the Live
 * area history, the Bluetooth mesh and its work in the background.
 */
interface SettingsRepository {
    val theme: Flow<ThemeMode>

    suspend fun setTheme(mode: ThemeMode)

    /**
     * C10 Privacy, on by default. Both ways, as in Telegram: off, this phone sends no read receipts and shows no
     * Read status on its own messages (they show Delivered).
     */
    val readReceipts: Flow<Boolean>

    suspend fun setReadReceipts(on: Boolean)

    /** C10 Privacy, on by default. Both ways, as in Signal: off, this phone sends no typing and shows none. */
    val typingIndicator: Flow<Boolean>

    suspend fun setTypingIndicator(on: Boolean)

    /** C10 Chats and media, [LiveHistory.ClearOnLeave] by default. */
    val liveHistory: Flow<LiveHistory>

    /**
     * Deletes nothing at once: with [LiveHistory.ClearOnLeave] the history goes on the next entry into an area after
     * a while out of one, as it always does.
     */
    suspend fun setLiveHistory(history: LiveHistory)

    /**
     * C10 Network, "Bluetooth mesh", on by default. Off holds over a restart and a reboot: the mesh does not start when
     * the app opens, and the system does not bring the Android service back. No switch shows it until the mesh has a
     * clean stop (`MeshRuntime.stop`); until then nothing turns it off.
     */
    val meshOn: Flow<Boolean>

    suspend fun setMeshOn(on: Boolean)

    /**
     * C10 Network, "Work in the background", on by default (ADR-054). Off: the mesh runs only while the app is in front
     * of the user ([com.yet1other.bit.domain.device.AppPresence]), and the system does not start it. [meshOn] off wins over it.
     */
    val backgroundMesh: Flow<Boolean>

    suspend fun setBackgroundMesh(on: Boolean)

    val about: AboutInfo
}
