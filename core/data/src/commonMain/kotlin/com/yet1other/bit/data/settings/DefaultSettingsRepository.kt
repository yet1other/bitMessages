package com.yet1other.bit.data.settings

import com.yet1other.bit.data.live.LiveRetention
import com.yet1other.bit.data.live.liveHistoryOf
import com.yet1other.bit.data.live.value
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
    }

    override suspend fun setTheme(mode: ThemeMode) = settings.put(THEME, mode.name.lowercase())

    override val readReceipts: Flow<Boolean> = settings.value(READ_RECEIPTS).map { it != OFF }

    /** Off also drops the marks still owed: a chat read while it was on must not tell the peer later. */
    override suspend fun setReadReceipts(on: Boolean) {
        settings.put(READ_RECEIPTS, if (on) ON else OFF)
        if (!on) messages.dropOwedReadMarks()
    }

    override val typingIndicator: Flow<Boolean> = settings.value(TYPING_INDICATOR).map { it != OFF }

    override suspend fun setTypingIndicator(on: Boolean) = settings.put(TYPING_INDICATOR, if (on) ON else OFF)

    /** The row [LiveRetention] reads; it applies the choice on the next entry into an area. */
    override val liveHistory: Flow<LiveHistory> = settings.value(LiveRetention.KEY).map(::liveHistoryOf)

    override suspend fun setLiveHistory(history: LiveHistory) = settings.put(LiveRetention.KEY, history.value)

    override val meshOn: Flow<Boolean> = settings.value(MESH).map { it != OFF }

    override suspend fun setMeshOn(on: Boolean) = settings.put(MESH, if (on) ON else OFF)

    override val about = AboutInfo(version = version.name, protocolVersion = SessionManager.PROTOCOL_VERSION)

    private companion object {
        const val THEME = "theme"
        const val READ_RECEIPTS = "read_receipts"
        const val TYPING_INDICATOR = "typing_indicator"
        const val MESH = "mesh"
        const val ON = "on"
        const val OFF = "off"
    }
}
