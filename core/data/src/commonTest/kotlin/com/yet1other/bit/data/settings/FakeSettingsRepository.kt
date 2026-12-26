package com.yet1other.bit.data.settings

import com.yet1other.bit.domain.settings.AboutInfo
import com.yet1other.bit.domain.settings.LiveHistory
import com.yet1other.bit.domain.settings.SettingsRepository
import com.yet1other.bit.domain.settings.ThemeMode
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

/** Settings held in memory. */
internal class FakeSettingsRepository(meshOn: Boolean = true, backgroundMesh: Boolean = true) : SettingsRepository {
    override val theme = MutableStateFlow(ThemeMode.System)
    override suspend fun setTheme(mode: ThemeMode) {
        theme.value = mode
    }

    override val readReceipts = MutableStateFlow(true)
    override suspend fun setReadReceipts(on: Boolean) {
        readReceipts.value = on
    }

    override val typingIndicator = MutableStateFlow(true)
    override suspend fun setTypingIndicator(on: Boolean) {
        typingIndicator.value = on
    }

    override val liveHistory = MutableStateFlow(LiveHistory.ClearOnLeave)
    override suspend fun setLiveHistory(history: LiveHistory) {
        liveHistory.value = history
    }

    /** Emits on every write, even of the same value, as the `setting` table does. */
    override val meshOn = MutableSharedFlow<Boolean>(replay = 1).apply { tryEmit(meshOn) }
    override suspend fun setMeshOn(on: Boolean) {
        meshOn.emit(on)
    }

    override val backgroundMesh = MutableSharedFlow<Boolean>(replay = 1).apply { tryEmit(backgroundMesh) }
    override suspend fun setBackgroundMesh(on: Boolean) {
        backgroundMesh.emit(on)
    }

    override val about = AboutInfo(version = "test", protocolVersion = 1)
}
