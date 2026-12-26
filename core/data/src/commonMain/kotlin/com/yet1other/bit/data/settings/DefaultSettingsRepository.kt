package com.yet1other.bit.data.settings

import com.yet1other.bit.data.live.LiveRetention
import com.yet1other.bit.data.live.liveHistoryOf
import com.yet1other.bit.data.live.value
import com.yet1other.bit.data.storage.shown
import com.yet1other.bit.data.storage.stored
import com.yet1other.bit.database.message.MessageDao
import com.yet1other.bit.database.setting.SettingDao
import com.yet1other.bit.domain.settings.AboutInfo
import com.yet1other.bit.domain.settings.AppVersion
import com.yet1other.bit.domain.settings.LiveHistory
import com.yet1other.bit.domain.settings.SettingsRepository
import com.yet1other.bit.domain.settings.ThemeMode
import com.yet1other.bit.protocol.SessionManager
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Inject
internal class DefaultSettingsRepository(
    private val settings: SettingDao,
    private val messages: MessageDao,
    version: AppVersion,
) : SettingsRepository {

    override val theme: Flow<ThemeMode> = settings.value(THEME).map { value ->
        ThemeMode.entries.firstOrNull { it.name.lowercase() == value } ?: ThemeMode.System
    }.shown(READ)

    override suspend fun setTheme(mode: ThemeMode) = stored { settings.put(THEME, mode.name.lowercase()) }

    override val readReceipts: Flow<Boolean> = settings.value(READ_RECEIPTS).map { it != OFF }.shown(READ)

    /** Off also drops the marks still owed, in one transaction: a chat read while it was on must not tell the peer later. */
    override suspend fun setReadReceipts(on: Boolean) = stored {
        if (on) settings.put(READ_RECEIPTS, ON) else messages.dropOwedReadMarks(READ_RECEIPTS, OFF)
    }

    override val typingIndicator: Flow<Boolean> = settings.value(TYPING_INDICATOR).map { it != OFF }.shown(READ)

    override suspend fun setTypingIndicator(on: Boolean) = stored { settings.put(TYPING_INDICATOR, if (on) ON else OFF) }

    /** The row [LiveRetention] reads; it applies the choice on the next entry into an area. */
    override val liveHistory: Flow<LiveHistory> = settings.value(LiveRetention.KEY).map(::liveHistoryOf).shown(READ)

    override suspend fun setLiveHistory(history: LiveHistory) = stored { settings.put(LiveRetention.KEY, history.value) }

    override val meshOn: Flow<Boolean> = settings.value(MESH).map { it != OFF }.shown(READ)

    override suspend fun setMeshOn(on: Boolean) = stored { settings.put(MESH, if (on) ON else OFF) }

    override val backgroundMesh: Flow<Boolean> = settings.value(BACKGROUND_MESH).map { it != OFF }.shown(READ)

    override suspend fun setBackgroundMesh(on: Boolean) = stored { settings.put(BACKGROUND_MESH, if (on) ON else OFF) }

    override val about = AboutInfo(version = version.name, protocolVersion = SessionManager.PROTOCOL_VERSION)

    private companion object {
        const val READ = "read the settings"
        const val THEME = "theme"
        const val READ_RECEIPTS = "read_receipts"
        const val TYPING_INDICATOR = "typing_indicator"
        const val MESH = "mesh"
        const val BACKGROUND_MESH = "background_mesh"
        const val ON = "on"
        const val OFF = "off"
    }
}
