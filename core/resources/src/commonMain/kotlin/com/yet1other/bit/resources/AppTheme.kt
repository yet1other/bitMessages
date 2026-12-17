package com.yet1other.bit.resources

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The app theme: Material 3 Expressive with the design's tokens (colors, type, shapes) and the expressive
 * motion scheme. With [reduceMotion] (iOS Reduce Motion, Android "Remove animations") the motion scheme is
 * [ReducedMotionScheme]: no movement, short linear fades. shared/ui reads the platform setting with
 * rememberReduceMotion() and passes it here.
 *
 * Colours (C20 Appearance): [palette], or [wallpaperColors] (the Android 12+ dynamic scheme for this brightness)
 * when given; [pureBlack] turns the dark theme's background black and does nothing in the light theme.
 */
@Composable
fun AppTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    reduceMotion: Boolean = false,
    palette: AppPalette = AppPalette.Purple,
    pureBlack: Boolean = false,
    wallpaperColors: ColorScheme? = null,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalDarkTheme provides darkTheme,
        LocalPureBlack provides (darkTheme && pureBlack),
        LocalReduceMotion provides reduceMotion,
    ) {
        MaterialExpressiveTheme(
            colorScheme = appColorScheme(palette, darkTheme, pureBlack, wallpaperColors),
            motionScheme = if (reduceMotion) ReducedMotionScheme else MotionScheme.expressive(),
            shapes = AppShapes,
            typography = AppTypography,
            content = content,
        )
    }
}

/** True inside a dark [AppTheme] (identity colours and other non-scheme colours pick their variant). */
val LocalDarkTheme = staticCompositionLocalOf { false }

/** True inside a dark [AppTheme] with pure black on (chat backgrounds pick their darkest variant). */
val LocalPureBlack = staticCompositionLocalOf { false }

/** True when the platform asks for reduced motion; set by [AppTheme]. */
val LocalReduceMotion = staticCompositionLocalOf { false }

/**
 * Motion for reduce motion (A11y-motion canvas): spatial motion jumps to the end state, effects are linear
 * fades of 100 to 150 ms that never bounce. M3 components read it through MaterialTheme.motionScheme.
 */
object ReducedMotionScheme : MotionScheme {
    /** Fast fades (sheets, dialogs, menus). */
    const val FastFadeMillis = 100

    /** Every other fade. */
    const val FadeMillis = 150

    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> = snap()

    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> = snap()

    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> = snap()

    override fun <T> defaultEffectsSpec(): FiniteAnimationSpec<T> = tween(FadeMillis, easing = LinearEasing)

    override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> = tween(FastFadeMillis, easing = LinearEasing)

    override fun <T> slowEffectsSpec(): FiniteAnimationSpec<T> = tween(FadeMillis, easing = LinearEasing)
}
