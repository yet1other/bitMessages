package com.yet1other.bit.ui.common

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable

/** iPhone has no system colour for apps: the colour is always picked in the app. */
internal actual val wallpaperColorsSupported: Boolean = false

@Composable
internal actual fun wallpaperColorScheme(dark: Boolean): ColorScheme? = null
