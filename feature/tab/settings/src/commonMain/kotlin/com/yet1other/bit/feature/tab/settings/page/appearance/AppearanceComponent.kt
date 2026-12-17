package com.yet1other.bit.feature.tab.settings.page.appearance

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.settings.ChatBackground
import com.yet1other.bit.domain.settings.ColorPalette
import com.yet1other.bit.domain.settings.MessageTextSize
import com.yet1other.bit.domain.settings.ThemeMode

/**
 * C20 Appearance: two live previews of a chat (Light, Dark), the chat background row with More backgrounds, Theme
 * (System, Light, Dark and Pure black), Colour (Wallpaper colours on Android 12 and later, eight palettes) and
 * Messages (text size in chats). Every choice applies at once to the whole app; there is no OK.
 *
 * Whether the phone has wallpaper colours is a platform fact, so the UI decides if that row shows; the palette
 * swatches are disabled while [Model.wallpaperColors] is on, and [onPaletteSelected] then does nothing.
 */
interface AppearanceComponent {
    val model: Value<Model>

    fun onThemeSelected(mode: ThemeMode)

    fun onPureBlackToggled(on: Boolean)

    fun onWallpaperColorsToggled(on: Boolean)

    fun onPaletteSelected(palette: ColorPalette)

    fun onTextSizeSelected(size: MessageTextSize)

    /** A tile in the background row: used at once. */
    fun onBackgroundSelected(background: ChatBackground)

    /** C21 Chat backgrounds, the gallery with a full-screen preview. */
    fun onMoreBackgroundsClicked()

    fun onBackClicked()

    data class Model(
        val theme: ThemeMode,
        val pureBlack: Boolean,
        val wallpaperColors: Boolean,
        val palette: ColorPalette,
        val messageTextSize: MessageTextSize,
        val chatBackground: ChatBackground,
    )

    sealed interface Output {
        data object Back : Output

        data object OpenBackgrounds : Output
    }

    fun interface Factory {
        operator fun invoke(componentContext: ComponentContext, onOutput: (Output) -> Unit): AppearanceComponent
    }
}
