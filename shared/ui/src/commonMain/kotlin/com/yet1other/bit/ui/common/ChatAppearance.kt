package com.yet1other.bit.ui.common

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import com.yet1other.bit.domain.settings.ChatBackground
import com.yet1other.bit.domain.settings.ColorPalette
import com.yet1other.bit.domain.settings.MessageTextSize
import com.yet1other.bit.resources.AppPalette

/** C20 Text size in chats; set by App from the setting. */
internal val LocalMessageTextSize = staticCompositionLocalOf { MessageTextSize.Default }

/** C21 Chat background; set by App from the setting. */
internal val LocalChatBackground = staticCompositionLocalOf { ChatBackground.None }

/**
 * The style of message text in a bubble: body-large at the chosen size (appearance.css line heights). Only the text
 * grows; bubble shape and padding stay. Being sp, it also grows with the phone's text size.
 */
@Composable
@ReadOnlyComposable
internal fun messageTextStyle(): TextStyle = messageTextStyle(LocalMessageTextSize.current)

@Composable
@ReadOnlyComposable
internal fun messageTextStyle(size: MessageTextSize): TextStyle {
    val base = MaterialTheme.typography.bodyLarge
    return when (size) {
        MessageTextSize.Default -> base
        else -> base.copy(fontSize = size.sp.sp, lineHeight = size.lineHeight.sp)
    }
}

private val MessageTextSize.lineHeight: Int
    get() = when (this) {
        MessageTextSize.Small -> 20
        MessageTextSize.Default -> 24
        MessageTextSize.Large -> 26
        MessageTextSize.Larger -> 28
        MessageTextSize.Largest -> 32
    }

internal fun ColorPalette.toAppPalette(): AppPalette = when (this) {
    ColorPalette.Purple -> AppPalette.Purple
    ColorPalette.Blue -> AppPalette.Blue
    ColorPalette.Teal -> AppPalette.Teal
    ColorPalette.Green -> AppPalette.Green
    ColorPalette.Amber -> AppPalette.Amber
    ColorPalette.Red -> AppPalette.Red
    ColorPalette.Pink -> AppPalette.Pink
    ColorPalette.Grey -> AppPalette.Grey
}

/** Android 12 and later: the phone can give its wallpaper colours (dynamic colour). Never on iPhone. */
internal expect val wallpaperColorsSupported: Boolean

/** The phone's wallpaper scheme for this brightness, or null where [wallpaperColorsSupported] is false. */
@Composable
internal expect fun wallpaperColorScheme(dark: Boolean): ColorScheme?
