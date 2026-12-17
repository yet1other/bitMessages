package com.yet1other.bit.ui.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yet1other.bit.domain.settings.ChatBackground
import com.yet1other.bit.resources.LocalDarkTheme
import com.yet1other.bit.resources.LocalPureBlack
import com.yet1other.bit.resources.Res
import com.yet1other.bit.resources.wall_aurora_1
import com.yet1other.bit.resources.wall_aurora_2
import com.yet1other.bit.resources.wall_aurora_3
import com.yet1other.bit.resources.wall_aurora_4
import com.yet1other.bit.resources.wall_aurora_hi
import com.yet1other.bit.resources.wall_doodles_ink
import com.yet1other.bit.resources.wall_doodles_tile
import com.yet1other.bit.resources.wall_flow_1
import com.yet1other.bit.resources.wall_flow_2
import com.yet1other.bit.resources.wall_flow_3
import com.yet1other.bit.resources.wall_flow_4
import com.yet1other.bit.resources.wall_flow_after
import com.yet1other.bit.resources.wall_mesh_1
import com.yet1other.bit.resources.wall_mesh_2
import com.yet1other.bit.resources.wall_mesh_4
import com.yet1other.bit.resources.wall_mesh_glow
import com.yet1other.bit.resources.wall_ridge_1
import com.yet1other.bit.resources.wall_ridge_2
import com.yet1other.bit.resources.wall_ridge_3
import com.yet1other.bit.resources.wall_ridge_4
import com.yet1other.bit.resources.wall_ridge_glow
import com.yet1other.bit.resources.wall_ridge_hi
import com.yet1other.bit.resources.wall_signals_1
import com.yet1other.bit.resources.wall_signals_2
import com.yet1other.bit.resources.wall_signals_3
import com.yet1other.bit.resources.wall_signals_4
import com.yet1other.bit.resources.wall_signals_after
import com.yet1other.bit.resources.wall_signals_before
import com.yet1other.bit.resources.wall_terrain_1
import com.yet1other.bit.resources.wall_terrain_2
import com.yet1other.bit.resources.wall_terrain_3
import com.yet1other.bit.resources.wall_terrain_4
import com.yet1other.bit.resources.wall_terrain_after
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import kotlin.math.ceil

/**
 * The colours one chat background is painted with, made from the theme's own roles (appearance.css, pass 12), so
 * every background follows light, dark, pure black and the palette by itself.
 */
internal data class WallColors(
    val skyA: Color,
    val skyB: Color,
    val layer1: Color,
    val layer2: Color,
    val layer3: Color,
    val layer4: Color,
    val highlight: Color,
    val ink: Color,
    val accent: Color,
    val strong: Color,
    val aurora1: Color,
    val aurora2: Color,
)

internal fun wallColors(scheme: ColorScheme, dark: Boolean, pureBlack: Boolean): WallColors {
    val pc = scheme.primaryContainer
    val tc = scheme.tertiaryContainer
    val surface = scheme.surface
    val p = scheme.primary
    val t = scheme.tertiary
    return when {
        !dark -> WallColors(
            skyA = mix(pc, 0.80f, surface),
            skyB = mix(tc, 0.70f, surface),
            layer1 = mix(tc, 0.60f, pc),
            layer2 = mix(p, 0.16f, pc),
            layer3 = mix(p, 0.30f, pc),
            layer4 = mix(p, 0.46f, pc),
            highlight = Color.White.copy(alpha = 0.80f),
            ink = p.copy(alpha = 0.26f),
            accent = mix(t, 0.30f, tc),
            strong = p.copy(alpha = 0.55f),
            aurora1 = t.copy(alpha = 0.34f),
            aurora2 = p.copy(alpha = 0.30f),
        )
        !pureBlack -> WallColors(
            skyA = mix(pc, 0.38f, surface),
            skyB = mix(tc, 0.52f, surface),
            layer1 = mix(pc, 0.62f, surface),
            layer2 = mix(pc, 0.46f, Color.Black),
            layer3 = mix(pc, 0.32f, Color.Black),
            layer4 = mix(pc, 0.20f, Color.Black),
            highlight = mix(t, 0.55f, Color.White),
            ink = p.copy(alpha = 0.24f),
            accent = mix(tc, 0.85f, Color.Black),
            strong = p.copy(alpha = 0.62f),
            aurora1 = t.copy(alpha = 0.50f),
            aurora2 = p.copy(alpha = 0.46f),
        )
        else -> WallColors(
            skyA = mix(pc, 0.24f, Color.Black),
            skyB = mix(tc, 0.22f, Color.Black),
            layer1 = mix(pc, 0.30f, Color.Black),
            layer2 = mix(pc, 0.20f, Color.Black),
            layer3 = mix(pc, 0.12f, Color.Black),
            layer4 = Color.Black,
            highlight = mix(t, 0.40f, Color.Black),
            ink = p.copy(alpha = 0.20f),
            accent = mix(tc, 0.45f, Color.Black),
            strong = p.copy(alpha = 0.48f),
            aurora1 = t.copy(alpha = 0.36f),
            aurora2 = p.copy(alpha = 0.32f),
        )
    }
}

/**
 * CSS `color-mix(in srgb, a p, b)`: a straight mix of the sRGB channels. Compose's own lerp mixes in Oklab, which
 * would not match the design.
 */
internal fun mix(a: Color, amount: Float, b: Color): Color = Color(
    red = b.red + (a.red - b.red) * amount,
    green = b.green + (a.green - b.green) * amount,
    blue = b.blue + (a.blue - b.blue) * amount,
    alpha = b.alpha + (a.alpha - b.alpha) * amount,
)

/** One mask layer: the drawing's shape painted in one colour, or in a top-to-bottom gradient of one colour. */
private sealed interface WallLayer {
    val drawable: DrawableResource

    /** Sized to cover the chat, kept to its bottom centre. */
    data class Cover(override val drawable: DrawableResource, val color: (WallColors) -> Color) : WallLayer

    /** Aurora curtains: clear at 20 % of the height, the full colour from 75 % down. */
    data class Fade(override val drawable: DrawableResource, val color: (WallColors) -> Color) : WallLayer

    /** Doodles: repeated from the top start corner at the tile size. */
    data class Tile(override val drawable: DrawableResource, val color: (WallColors) -> Color) : WallLayer
}

private class Wall(val skyFromA: Boolean, val layers: List<WallLayer>)

/** Layer order follows the design: ::before, the four i, ::after. */
private fun wallOf(background: ChatBackground): Wall? = when (background) {
    ChatBackground.None -> null
    ChatBackground.Ridges -> Wall(
        skyFromA = true,
        layers = listOf(
            WallLayer.Cover(Res.drawable.wall_ridge_glow) { it.highlight },
            WallLayer.Cover(Res.drawable.wall_ridge_hi) { it.highlight },
            WallLayer.Cover(Res.drawable.wall_ridge_1) { it.layer1 },
            WallLayer.Cover(Res.drawable.wall_ridge_2) { it.layer2 },
            WallLayer.Cover(Res.drawable.wall_ridge_3) { it.layer3 },
            WallLayer.Cover(Res.drawable.wall_ridge_4) { it.layer4 },
        ),
    )
    ChatBackground.Flow -> Wall(
        skyFromA = false,
        layers = listOf(
            WallLayer.Cover(Res.drawable.wall_flow_1) { it.layer1 },
            WallLayer.Cover(Res.drawable.wall_flow_2) { it.layer2 },
            WallLayer.Cover(Res.drawable.wall_flow_3) { it.layer2 },
            WallLayer.Cover(Res.drawable.wall_flow_4) { it.layer3 },
            WallLayer.Cover(Res.drawable.wall_flow_after) { it.strong },
        ),
    )
    ChatBackground.Aurora -> Wall(
        skyFromA = true,
        layers = listOf(
            WallLayer.Cover(Res.drawable.wall_aurora_hi) { it.highlight },
            WallLayer.Fade(Res.drawable.wall_aurora_1) { it.aurora1 },
            WallLayer.Fade(Res.drawable.wall_aurora_2) { it.aurora2 },
            WallLayer.Cover(Res.drawable.wall_aurora_3) { it.layer3 },
            WallLayer.Cover(Res.drawable.wall_aurora_4) { it.layer4 },
        ),
    )
    ChatBackground.Terrain -> Wall(
        skyFromA = false,
        layers = listOf(
            WallLayer.Cover(Res.drawable.wall_terrain_1) { it.layer1 },
            WallLayer.Cover(Res.drawable.wall_terrain_2) { it.layer2 },
            WallLayer.Cover(Res.drawable.wall_terrain_3) { it.layer3 },
            WallLayer.Cover(Res.drawable.wall_terrain_4) { it.layer4 },
            WallLayer.Cover(Res.drawable.wall_terrain_after) { it.ink },
        ),
    )
    ChatBackground.Doodles -> Wall(
        skyFromA = true,
        layers = listOf(
            WallLayer.Tile(Res.drawable.wall_doodles_tile) { it.strong },
            WallLayer.Tile(Res.drawable.wall_doodles_ink) { it.ink },
        ),
    )
    ChatBackground.Mesh -> Wall(
        skyFromA = true,
        layers = listOf(
            WallLayer.Cover(Res.drawable.wall_mesh_1) { it.layer1 },
            WallLayer.Cover(Res.drawable.wall_mesh_2) { it.ink },
            WallLayer.Cover(Res.drawable.wall_mesh_glow) { it.accent },
            WallLayer.Cover(Res.drawable.wall_mesh_4) { it.strong },
        ),
    )
    ChatBackground.Signals -> Wall(
        skyFromA = true,
        layers = listOf(
            WallLayer.Cover(Res.drawable.wall_signals_before) { it.highlight },
            WallLayer.Cover(Res.drawable.wall_signals_1) { it.layer1 },
            WallLayer.Cover(Res.drawable.wall_signals_2) { it.layer2 },
            WallLayer.Cover(Res.drawable.wall_signals_3) { it.accent },
            WallLayer.Cover(Res.drawable.wall_signals_4) { it.layer4 },
            WallLayer.Cover(Res.drawable.wall_signals_after) { it.strong },
        ),
    )
}

/**
 * C21 Chat background: the picture behind a chat's messages, in the current theme's colours. It is decoration only,
 * so it is hidden from screen readers by having no semantics. [tile] is the Doodles repeat size: 300 dp behind a
 * chat, 150 dp in the small picker tiles.
 */
@Composable
internal fun ChatWallpaper(
    background: ChatBackground,
    modifier: Modifier = Modifier,
    tile: Dp = 300.dp,
) {
    val wall = remember(background) { wallOf(background) } ?: return
    val scheme = MaterialTheme.colorScheme
    val dark = LocalDarkTheme.current
    val pureBlack = LocalPureBlack.current
    val colors = remember(scheme, dark, pureBlack) { wallColors(scheme, dark, pureBlack) }
    val sky = remember(colors, wall) {
        Brush.verticalGradient(if (wall.skyFromA) listOf(colors.skyA, colors.skyB) else listOf(colors.skyB, colors.skyA))
    }
    Box(modifier.clipToBounds().background(sky)) {
        wall.layers.forEach { layer -> WallLayerImage(layer, colors, tile) }
    }
}

@Composable
private fun BoxScope.WallLayerImage(layer: WallLayer, colors: WallColors, tile: Dp) {
    val painter = painterResource(layer.drawable)
    when (layer) {
        is WallLayer.Cover -> Image(
            painter = painter,
            contentDescription = null,
            modifier = Modifier.matchParentSize(),
            contentScale = ContentScale.Crop,
            alignment = Alignment.BottomCenter,
            colorFilter = ColorFilter.tint(layer.color(colors)),
        )
        is WallLayer.Fade -> {
            val color = layer.color(colors)
            val fade = Brush.verticalGradient(0.20f to color.copy(alpha = 0f), 0.75f to color)
            Image(
                painter = painter,
                contentDescription = null,
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        drawRect(fade, blendMode = BlendMode.SrcIn)
                    },
                contentScale = ContentScale.Crop,
                alignment = Alignment.BottomCenter,
            )
        }
        is WallLayer.Tile -> TiledLayer(painter, ColorFilter.tint(layer.color(colors)), tile)
    }
}

@Composable
private fun BoxScope.TiledLayer(painter: Painter, filter: ColorFilter, tile: Dp) {
    Canvas(Modifier.matchParentSize()) {
        val side = tile.toPx()
        val cell = Size(side, side)
        val columns = ceil(size.width / side).toInt()
        val rows = ceil(size.height / side).toInt()
        for (row in 0 until rows) {
            for (column in 0 until columns) {
                val left = column * side
                val top = row * side
                translate(left, top) {
                    clipRect(0f, 0f, side, side) {
                        with(painter) { draw(cell, colorFilter = filter) }
                    }
                }
            }
        }
    }
}
