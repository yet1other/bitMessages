package com.yet1other.bit.ui.common

import androidx.compose.ui.graphics.Color
import com.yet1other.bit.resources.AppPalette
import com.yet1other.bit.resources.appColorScheme
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WallColorsTest {

    private fun near(expected: Float, actual: Float) = assertTrue(abs(expected - actual) < 0.002f, "$expected vs $actual")

    @Test
    fun mix_is_a_straight_srgb_mix_like_css_color_mix() {
        // color-mix(in srgb, #ff0000 25%, #0000ff) = rgb(64 0 191)
        val c = mix(Color(0xFFFF0000), 0.25f, Color(0xFF0000FF))
        near(0.25f, c.red)
        near(0f, c.green)
        near(0.75f, c.blue)
        near(1f, c.alpha)
    }

    @Test
    fun mixing_with_transparent_keeps_the_colour_and_scales_its_alpha() {
        val c = mix(Color.White, 0.8f, Color.White.copy(alpha = 0f))
        near(0.8f, c.alpha)
        near(1f, c.red)
    }

    @Test
    fun pure_black_darkens_the_deepest_layer_to_black() {
        val scheme = appColorScheme(AppPalette.Purple, dark = true, pureBlack = true)
        val colors = wallColors(scheme, dark = true, pureBlack = true)
        assertEquals(Color.Black, colors.layer4)
        assertTrue(colors.skyA.red < wallColors(scheme, dark = true, pureBlack = false).skyA.red + 0.001f)
    }

    @Test
    fun light_walls_are_lighter_than_dark_walls() {
        val light = wallColors(appColorScheme(AppPalette.Teal, dark = false), dark = false, pureBlack = false)
        val dark = wallColors(appColorScheme(AppPalette.Teal, dark = true), dark = true, pureBlack = false)
        assertTrue(light.skyA.luminance() > dark.skyA.luminance())
        assertTrue(light.layer1.luminance() > dark.layer1.luminance())
    }

    private fun Color.luminance() = 0.2126f * red + 0.7152f * green + 0.0722f * blue
}
