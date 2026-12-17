package com.yet1other.bit.data.settings

import com.yet1other.bit.database.setting.SettingDao
import com.yet1other.bit.domain.settings.Appearance
import com.yet1other.bit.domain.settings.AppearanceRepository
import com.yet1other.bit.domain.settings.ChatBackground
import com.yet1other.bit.domain.settings.ColorPalette
import com.yet1other.bit.domain.settings.MessageTextSize
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * One `setting` row per choice, stored as lowercase names like the theme, so no schema change. A value this version
 * doesn't know (written by a newer one) reads as the default.
 */
@Inject
internal class DefaultAppearanceRepository(private val settings: SettingDao) : AppearanceRepository {

    override val appearance: Flow<Appearance> = combine(
        settings.value(PALETTE),
        settings.value(WALLPAPER_COLORS),
        settings.value(PURE_BLACK),
        settings.value(MESSAGE_TEXT_SIZE),
        settings.value(CHAT_BACKGROUND),
    ) { palette, wallpaper, pureBlack, textSize, background ->
        Appearance(
            palette = ColorPalette.entries.byName(palette) ?: ColorPalette.Purple,
            wallpaperColors = wallpaper == ON,
            pureBlack = pureBlack == ON,
            messageTextSize = MessageTextSize.entries.byName(textSize) ?: MessageTextSize.Default,
            chatBackground = ChatBackground.entries.byName(background) ?: ChatBackground.None,
        )
    }

    override suspend fun setPalette(palette: ColorPalette) = settings.put(PALETTE, palette.name.lowercase())

    override suspend fun setWallpaperColors(on: Boolean) = settings.put(WALLPAPER_COLORS, if (on) ON else OFF)

    override suspend fun setPureBlack(on: Boolean) = settings.put(PURE_BLACK, if (on) ON else OFF)

    override suspend fun setMessageTextSize(size: MessageTextSize) =
        settings.put(MESSAGE_TEXT_SIZE, size.name.lowercase())

    override suspend fun setChatBackground(background: ChatBackground) =
        settings.put(CHAT_BACKGROUND, background.name.lowercase())

    private fun <E : Enum<E>> List<E>.byName(value: String?): E? = firstOrNull { it.name.lowercase() == value }

    private companion object {
        const val PALETTE = "palette"
        const val WALLPAPER_COLORS = "wallpaper_colors"
        const val PURE_BLACK = "pure_black"
        const val MESSAGE_TEXT_SIZE = "message_text_size"
        const val CHAT_BACKGROUND = "chat_background"
        const val ON = "on"
        const val OFF = "off"
    }
}
