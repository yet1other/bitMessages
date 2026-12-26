package com.yet1other.bit.feature.tab.settings.page.appearance

import com.yet1other.bit.domain.settings.AboutInfo
import com.yet1other.bit.domain.settings.Appearance
import com.yet1other.bit.domain.settings.AppearanceRepository
import com.yet1other.bit.domain.settings.ChatBackground
import com.yet1other.bit.domain.settings.ColorPalette
import com.yet1other.bit.domain.settings.LiveHistory
import com.yet1other.bit.domain.settings.MessageTextSize
import com.yet1other.bit.domain.settings.SettingsRepository
import com.yet1other.bit.domain.settings.ThemeMode
import com.yet1other.bit.domain.storage.NotStoredException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Stores what is written, like the real repositories, and counts the writes. */
internal class FakeAppearanceSettings : SettingsRepository, AppearanceRepository {
    val writes = mutableListOf<Any>()

    /** No room left on the phone: every write throws and changes nothing. */
    var full = false

    private fun room() {
        if (full) throw NotStoredException(IllegalStateException())
    }

    override val theme = MutableStateFlow(ThemeMode.System)
    override suspend fun setTheme(mode: ThemeMode) {
        room()
        writes += mode
        theme.value = mode
    }
    override val readReceipts = MutableStateFlow(true)
    override suspend fun setReadReceipts(on: Boolean) = Unit
    override val typingIndicator = MutableStateFlow(true)
    override suspend fun setTypingIndicator(on: Boolean) = Unit
    override val liveHistory = MutableStateFlow(LiveHistory.ClearOnLeave)
    override suspend fun setLiveHistory(history: LiveHistory) = Unit
    override val meshOn = MutableStateFlow(true)
    override suspend fun setMeshOn(on: Boolean) {
        meshOn.value = on
    }
    override val backgroundMesh = MutableStateFlow(true)
    override suspend fun setBackgroundMesh(on: Boolean) {
        room()
        backgroundMesh.value = on
    }
    override val about = AboutInfo("1.0", 1)

    override val appearance = MutableStateFlow(Appearance())
    private fun write(value: Any, change: (Appearance) -> Appearance) {
        room()
        writes += value
        appearance.update(change)
    }
    override suspend fun setPalette(palette: ColorPalette) = write(palette) { it.copy(palette = palette) }
    override suspend fun setWallpaperColors(on: Boolean) = write("wallpaper $on") { it.copy(wallpaperColors = on) }
    override suspend fun setPureBlack(on: Boolean) = write("black $on") { it.copy(pureBlack = on) }
    override suspend fun setMessageTextSize(size: MessageTextSize) = write(size) { it.copy(messageTextSize = size) }
    override suspend fun setChatBackground(background: ChatBackground) =
        write(background) { it.copy(chatBackground = background) }
}
