package com.yet1other.bit.domain.settings

import kotlinx.coroutines.flow.Flow

/**
 * C20 Colour: the 8 Material 3 palettes (tonal spot, one seed each), [Purple] the app's own colours and the default.
 */
enum class ColorPalette { Purple, Blue, Teal, Green, Amber, Red, Pink, Grey }

/**
 * C20 Text size in chats, on a 5-step slider. Only message text takes it: bubble shape, padding and spacing stay. It
 * adds to the phone's own text size, as every sp size does.
 */
enum class MessageTextSize(val sp: Int) { Small(14), Default(16), Large(18), Larger(20), Largest(24) }

/** C21 Chat backgrounds: drawn under the message list of every chat, from the theme's colours. [None] by default. */
enum class ChatBackground { None, Ridges, Flow, Aurora, Terrain, Doodles, Mesh, Signals }

/**
 * C20 Appearance, apart from the theme (System, Light, Dark), which stays [SettingsRepository.theme].
 *
 * [wallpaperColors] is the Android 12+ dynamic colour; while it is on it wins over [palette], which stays stored.
 * [pureBlack] applies only when the theme is dark: the background goes #000 and raised surfaces stay a touch lighter.
 */
data class Appearance(
    val palette: ColorPalette = ColorPalette.Purple,
    val wallpaperColors: Boolean = false,
    val pureBlack: Boolean = false,
    val messageTextSize: MessageTextSize = MessageTextSize.Default,
    val chatBackground: ChatBackground = ChatBackground.None,
)

/** Each choice is one `setting` row (architecture §6.1), like the theme. Only on this phone: nothing is sent. */
interface AppearanceRepository {
    /** The stored choices; an unknown or missing value reads as its default in [Appearance]. */
    val appearance: Flow<Appearance>

    suspend fun setPalette(palette: ColorPalette)

    suspend fun setWallpaperColors(on: Boolean)

    suspend fun setPureBlack(on: Boolean)

    suspend fun setMessageTextSize(size: MessageTextSize)

    suspend fun setChatBackground(background: ChatBackground)
}
