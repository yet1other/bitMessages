package com.yet1other.bit.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import com.arkivanov.decompose.extensions.compose.subscribeAsState
import com.yet1other.bit.domain.settings.ThemeMode
import com.yet1other.bit.feature.root.RootComponent
import com.yet1other.bit.resources.AppTheme
import com.yet1other.bit.ui.common.LocalChatBackground
import com.yet1other.bit.ui.common.LocalMessageTextSize
import com.yet1other.bit.ui.common.rememberReduceMotion
import com.yet1other.bit.ui.common.toAppPalette
import com.yet1other.bit.ui.common.wallpaperColorScheme
import com.yet1other.bit.ui.screens.root.RootContent

/**
 * The app over its root, in the theme and C20 Appearance the user chose: what `LaunchContent` shows on a launch with
 * a graph.
 */
@Composable
fun App(root: RootComponent) {
    val theme by root.theme.subscribeAsState()
    val appearance by root.appearance.subscribeAsState()
    val dark = when (theme) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    AppTheme(
        darkTheme = dark,
        reduceMotion = rememberReduceMotion(),
        palette = appearance.palette.toAppPalette(),
        pureBlack = appearance.pureBlack,
        wallpaperColors = if (appearance.wallpaperColors) wallpaperColorScheme(dark) else null,
    ) {
        CompositionLocalProvider(
            LocalMessageTextSize provides appearance.messageTextSize,
            LocalChatBackground provides appearance.chatBackground,
        ) {
            RootContent(root)
        }
    }
}
