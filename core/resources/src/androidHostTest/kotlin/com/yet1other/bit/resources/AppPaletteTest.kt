package com.yet1other.bit.resources

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertSame

class AppPaletteTest {
    @Test
    fun purpleIsTheAppsOwnColours() {
        assertSame(AppLightColorScheme, appColorScheme(AppPalette.Purple, dark = false))
        assertSame(AppDarkColorScheme, appColorScheme(AppPalette.Purple, dark = true))
    }

    @Test
    fun everyPaletteHasItsOwnPrimaryInBothThemes() {
        val light = AppPalette.entries.map { appColorScheme(it, dark = false).primary }
        val dark = AppPalette.entries.map { appColorScheme(it, dark = true).primary }
        assertEquals(AppPalette.entries.size, light.toSet().size)
        assertEquals(AppPalette.entries.size, dark.toSet().size)
    }

    @Test
    fun pureBlackOnlyChangesTheDarkTheme() {
        AppPalette.entries.forEach { palette ->
            assertEquals(appColorScheme(palette, dark = false), appColorScheme(palette, dark = false, pureBlack = true))

            val black = appColorScheme(palette, dark = true, pureBlack = true)
            assertEquals(Color.Black, black.surface)
            assertEquals(Color.Black, black.background)
            assertEquals(Color.Black, black.surfaceContainerLowest)
            assertNotEquals(Color.Black, black.surfaceContainerHigh, "raised surfaces stay a touch lighter")
            assertEquals(appColorScheme(palette, dark = true).primary, black.primary, "accents keep their colour")
        }
    }

    @Test
    fun wallpaperColoursWinOverThePalette() {
        val wallpaper = GreenLightColorScheme
        assertSame(wallpaper, appColorScheme(AppPalette.Red, dark = false, wallpaper = wallpaper))
    }
}
