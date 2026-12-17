package com.yet1other.bit.resources

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/**
 * The C20 colour palettes, in the order the picker shows them. [Purple] is the app's own colours (tokens.css); the
 * others are AppPalettes.kt. shared/ui maps the stored domain choice to this, so core:resources stays free of
 * core:domain.
 */
enum class AppPalette { Purple, Blue, Teal, Green, Amber, Red, Pink, Grey }

/**
 * The scheme [AppTheme] uses: [wallpaper] (Android 12+ dynamic colour) when given, else [palette]; then pure black
 * when [pureBlack] and [dark]. Also used for the swatches and the light and dark previews on the Appearance page.
 */
fun appColorScheme(
    palette: AppPalette,
    dark: Boolean,
    pureBlack: Boolean = false,
    wallpaper: ColorScheme? = null,
): ColorScheme {
    val scheme = wallpaper ?: palette.scheme(dark)
    return if (dark && pureBlack) scheme.pureBlack() else scheme
}

private fun AppPalette.scheme(dark: Boolean): ColorScheme = when (this) {
    AppPalette.Purple -> if (dark) AppDarkColorScheme else AppLightColorScheme
    AppPalette.Blue -> if (dark) BlueDarkColorScheme else BlueLightColorScheme
    AppPalette.Teal -> if (dark) TealDarkColorScheme else TealLightColorScheme
    AppPalette.Green -> if (dark) GreenDarkColorScheme else GreenLightColorScheme
    AppPalette.Amber -> if (dark) AmberDarkColorScheme else AmberLightColorScheme
    AppPalette.Red -> if (dark) RedDarkColorScheme else RedLightColorScheme
    AppPalette.Pink -> if (dark) PinkDarkColorScheme else PinkLightColorScheme
    AppPalette.Grey -> if (dark) GreyDarkColorScheme else GreyLightColorScheme
}

/**
 * C20 Pure black (appearance.css): the background and the lowest surfaces go #000, raised surfaces stay a touch
 * lighter with a hint of primary, so cards, bars and bubbles still read.
 */
internal fun ColorScheme.pureBlack(): ColorScheme {
    fun raised(tint: Float, base: Long) = lerp(Color(base), primary, tint)
    return copy(
        background = Color.Black,
        surface = Color.Black,
        surfaceDim = Color.Black,
        surfaceContainerLowest = Color.Black,
        surfaceContainerLow = raised(0.04f, 0xFF080808),
        surfaceContainer = raised(0.05f, 0xFF0E0E0E),
        surfaceContainerHigh = raised(0.06f, 0xFF171717),
        surfaceContainerHighest = raised(0.07f, 0xFF202020),
        surfaceVariant = raised(0.07f, 0xFF202020),
        surfaceBright = raised(0.07f, 0xFF262626),
    )
}
