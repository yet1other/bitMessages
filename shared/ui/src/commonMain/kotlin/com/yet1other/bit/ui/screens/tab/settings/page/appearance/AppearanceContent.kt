package com.yet1other.bit.ui.screens.tab.settings.page.appearance

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.arkivanov.decompose.extensions.compose.subscribeAsState
import com.yet1other.bit.domain.settings.ChatBackground
import com.yet1other.bit.domain.settings.ColorPalette
import com.yet1other.bit.domain.settings.MessageTextSize
import com.yet1other.bit.domain.settings.ThemeMode
import com.yet1other.bit.feature.chat.PreviewChatComponent
import com.yet1other.bit.feature.tab.settings.page.appearance.AppearanceComponent
import com.yet1other.bit.feature.tab.settings.page.appearance.PreviewAppearanceComponent
import com.yet1other.bit.feature.tab.settings.page.backgrounds.ChatBackgroundsComponent
import com.yet1other.bit.resources.AppTheme
import com.yet1other.bit.resources.AppTokens
import com.yet1other.bit.resources.LocalDarkTheme
import com.yet1other.bit.resources.LocalReduceMotion
import com.yet1other.bit.resources.Res
import com.yet1other.bit.resources.appColorScheme
import com.yet1other.bit.resources.appearance_background_group
import com.yet1other.bit.resources.appearance_background_in_use
import com.yet1other.bit.resources.appearance_background_plain
import com.yet1other.bit.resources.appearance_background_set
import com.yet1other.bit.resources.appearance_colour_header
import com.yet1other.bit.resources.appearance_messages_header
import com.yet1other.bit.resources.appearance_more_backgrounds
import com.yet1other.bit.resources.appearance_palette_amber
import com.yet1other.bit.resources.appearance_palette_blue
import com.yet1other.bit.resources.appearance_palette_default
import com.yet1other.bit.resources.appearance_palette_green
import com.yet1other.bit.resources.appearance_palette_grey
import com.yet1other.bit.resources.appearance_palette_group
import com.yet1other.bit.resources.appearance_palette_hint
import com.yet1other.bit.resources.appearance_palette_note
import com.yet1other.bit.resources.appearance_palette_note_ios
import com.yet1other.bit.resources.appearance_palette_note_wallpaper
import com.yet1other.bit.resources.appearance_palette_pink
import com.yet1other.bit.resources.appearance_palette_purple
import com.yet1other.bit.resources.appearance_palette_red
import com.yet1other.bit.resources.appearance_palette_teal
import com.yet1other.bit.resources.appearance_preview_card
import com.yet1other.bit.resources.appearance_preview_dark_black
import com.yet1other.bit.resources.appearance_preview_group
import com.yet1other.bit.resources.appearance_preview_show
import com.yet1other.bit.resources.appearance_pure_black
import com.yet1other.bit.resources.appearance_pure_black_dark_off
import com.yet1other.bit.resources.appearance_pure_black_dark_on
import com.yet1other.bit.resources.appearance_pure_black_light_off
import com.yet1other.bit.resources.appearance_pure_black_light_on
import com.yet1other.bit.resources.appearance_text_default
import com.yet1other.bit.resources.appearance_text_large
import com.yet1other.bit.resources.appearance_text_larger
import com.yet1other.bit.resources.appearance_text_largest
import com.yet1other.bit.resources.appearance_text_size
import com.yet1other.bit.resources.appearance_text_size_label
import com.yet1other.bit.resources.appearance_text_size_note
import com.yet1other.bit.resources.appearance_text_size_value
import com.yet1other.bit.resources.appearance_text_small
import com.yet1other.bit.resources.appearance_wallpaper_colours
import com.yet1other.bit.resources.appearance_wallpaper_colours_off
import com.yet1other.bit.resources.appearance_wallpaper_colours_on
import com.yet1other.bit.resources.ic_brightness_auto
import com.yet1other.bit.resources.ic_check
import com.yet1other.bit.resources.ic_contrast
import com.yet1other.bit.resources.ic_dark_mode
import com.yet1other.bit.resources.ic_format_color_reset
import com.yet1other.bit.resources.ic_info
import com.yet1other.bit.resources.ic_light_mode
import com.yet1other.bit.resources.ic_photo_library
import com.yet1other.bit.resources.ic_wallpaper
import com.yet1other.bit.resources.settings_appearance
import com.yet1other.bit.resources.theme_dark
import com.yet1other.bit.resources.theme_light
import com.yet1other.bit.resources.theme_system
import com.yet1other.bit.resources.theme_title
import com.yet1other.bit.ui.common.ChatWallpaper
import com.yet1other.bit.ui.common.GroupedListDefaults
import com.yet1other.bit.ui.common.GroupedListSection
import com.yet1other.bit.ui.common.GroupedSwitchListItem
import com.yet1other.bit.ui.common.focusRing
import com.yet1other.bit.ui.common.rememberAppMotion
import com.yet1other.bit.ui.common.toAppPalette
import com.yet1other.bit.ui.common.wallpaperColorScheme
import com.yet1other.bit.ui.common.wallpaperColorsSupported
import com.yet1other.bit.ui.screens.chat.ChatContent
import com.yet1other.bit.ui.screens.tab.settings.component.SettingsNote
import com.yet1other.bit.ui.screens.tab.settings.component.SettingsPage
import com.yet1other.bit.ui.screens.tab.settings.component.SettingsRowIcon
import com.yet1other.bit.ui.screens.tab.settings.component.SettingsRowMinHeight
import com.yet1other.bit.ui.screens.tab.settings.page.backgrounds.label
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * C20 Appearance (Appearance.html, prototype scenario 24): two live chat previews to swipe between (Light, Dark),
 * the chat background row with More backgrounds, Theme (System, Light, Dark, Pure black), Colour (Wallpaper colours
 * on Android 12 and later, eight palettes) and Messages (text size in chats). Every choice applies at once.
 * "Chat background set" shows when the background changes, here or from the gallery; it is UI only, like the hint
 * under a disabled palette. [showBack]: false when the page sits beside the settings list.
 */
@Composable
internal fun AppearanceContent(
    component: AppearanceComponent,
    modifier: Modifier = Modifier,
    showBack: Boolean = true,
) {
    val model by component.model.subscribeAsState()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val paletteHint = stringResource(Res.string.appearance_palette_hint)

    BackgroundSetSnackbar(model.chatBackground, snackbar)

    Box(modifier.fillMaxSize()) {
        SettingsPage(
            title = stringResource(Res.string.settings_appearance),
            onBack = if (showBack) component::onBackClicked else null,
        ) {
            ThemePreviews(model, Modifier.bleed(16.dp).padding(bottom = 16.dp))

            BackgroundRow(
                current = model.chatBackground,
                onSelected = component::onBackgroundSelected,
                onMore = component::onMoreBackgroundsClicked,
                modifier = Modifier.padding(bottom = 16.dp),
            )

            ThemeSection(model, component)

            ColourSection(
                model = model,
                onWallpaperColorsToggled = component::onWallpaperColorsToggled,
                onPaletteSelected = { palette ->
                    if (model.wallpaperColors) {
                        scope.launch {
                            snackbar.currentSnackbarData?.dismiss()
                            snackbar.showSnackbar(paletteHint)
                        }
                    } else {
                        component.onPaletteSelected(palette)
                    }
                },
            )

            MessagesSection(model.messageTextSize, component::onTextSizeSelected)
        }

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .padding(AppTokens.Spacing.space200),
        )
    }
}

/** Shows "Chat background set" for about 2 s whenever the background changes; not for the value the page opened with. */
@Composable
private fun BackgroundSetSnackbar(background: ChatBackground, host: SnackbarHostState) {
    val text = stringResource(Res.string.appearance_background_set)
    // Saved, so a background set in the gallery (with this page out of the composition) still shows it on return.
    var shown by rememberSaveable { mutableStateOf(background.name) }
    LaunchedEffect(background) {
        if (background.name == shown) return@LaunchedEffect
        shown = background.name
        host.currentSnackbarData?.dismiss()
        host.showSnackbar(text, duration = SnackbarDuration.Short)
    }
}

// region Previews of a chat

private val CardWidth = 176.dp
private val CardGap = 16.dp
private val ScreenHeight = 381.dp
private val PhoneWidth = 390.dp
private val PhoneHeight = 844.dp
private const val PhoneScale = 0.4513f
private val CarouselHeight = 420.dp

/**
 * The two previews: the real chat screen at phone size, scaled down and inert, in this page's palette, pure black
 * and background. The one in front is centred; a swipe of 32 px or a tap on the other brings it in. It starts on
 * the effective theme and goes back to it when the theme changes.
 */
@Composable
private fun ThemePreviews(model: AppearanceComponent.Model, modifier: Modifier = Modifier) {
    val dark = LocalDarkTheme.current
    var current by remember(model.theme, dark) { mutableIntStateOf(if (dark) 1 else 0) }
    val motion = rememberAppMotion()
    var drag by remember { mutableFloatStateOf(0f) }
    val swipe = rememberDraggableState { drag += it }
    val thresholdPx = with(androidx.compose.ui.platform.LocalDensity.current) { 32.dp.toPx() }

    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(CarouselHeight)
            .semantics { isTraversalGroup = true }
            .draggable(
                state = swipe,
                orientation = Orientation.Horizontal,
                onDragStopped = {
                    if (drag < -thresholdPx && current < 1) current = 1
                    if (drag > thresholdPx && current > 0) current = 0
                    drag = 0f
                },
            ),
    ) {
        val target = (maxWidth - CardWidth) / 2 - (CardWidth + CardGap) * current
        val trackX by animateDpAsState(target, motion.defaultSpatial(), label = "track")
        val labels = listOf(
            stringResource(Res.string.theme_light),
            if (model.pureBlack) stringResource(Res.string.appearance_preview_dark_black) else stringResource(Res.string.theme_dark),
        )
        val group = stringResource(Res.string.appearance_preview_group)
        Row(
            modifier = Modifier
                .semantics { contentDescription = group }
                .offset { androidx.compose.ui.unit.IntOffset((trackX.roundToPx() + drag.roundToInt() / 3), 0) },
            horizontalArrangement = Arrangement.spacedBy(CardGap),
        ) {
            labels.forEachIndexed { index, label ->
                PreviewCard(
                    label = label,
                    dark = index == 1,
                    current = index == current,
                    model = model,
                    onClick = { current = index },
                )
            }
        }
    }
}

@Composable
private fun PreviewCard(
    label: String,
    dark: Boolean,
    current: Boolean,
    model: AppearanceComponent.Model,
    onClick: () -> Unit,
) {
    val motion = rememberAppMotion()
    val alpha by animateFloatAsState(if (current) 1f else 0.72f, motion.fastEffects(), label = "card")
    val description = stringResource(Res.string.appearance_preview_card, label)
    val showLabel = stringResource(Res.string.appearance_preview_show)
    val ring = MaterialTheme.colorScheme.outlineVariant
    val screenShape = RoundedCornerShape(AppTokens.Corner.largeIncreased)

    Column(
        modifier = Modifier
            .width(CardWidth)
            .clearAndSetSemantics {
                contentDescription = description
                role = Role.Button
                selected = current
                if (!current) onClick(label = showLabel) { onClick(); true }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            color = if (current) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(
            Modifier
                .size(CardWidth, ScreenHeight)
                .alpha(alpha)
                .drawBehind {
                    // The 1 dp ring outside the screen (CSS box-shadow 0 0 0 1px).
                    val px = 1.dp.toPx()
                    val outline = screenShape.createOutline(Size(size.width + px * 2, size.height + px * 2), layoutDirection, this)
                    translate(-px, -px) { drawOutline(outline, ring, style = Stroke(px * 2)) }
                }
                .clip(screenShape),
        ) {
            val wallpaper = if (model.wallpaperColors) wallpaperColorScheme(dark) else null
            AppTheme(
                darkTheme = dark,
                reduceMotion = LocalReduceMotion.current,
                palette = model.palette.toAppPalette(),
                pureBlack = model.pureBlack,
                wallpaperColors = wallpaper,
            ) {
                val chat = remember { PreviewChatComponent(PreviewChatComponent.State.Normal) }
                Box(
                    Modifier
                        .matchParentSize()
                        .background(MaterialTheme.colorScheme.surface)
                        .wrapContentSize(Alignment.TopStart, unbounded = true)
                        .requiredSize(PhoneWidth, PhoneHeight)
                        .graphicsLayer {
                            scaleX = PhoneScale
                            scaleY = PhoneScale
                            transformOrigin = TransformOrigin(0f, 0f)
                        },
                ) {
                    ChatContent(chat, showBack = true)
                }
            }
            // Over the chat, so the chat gets no touches: a tap picks the card, a swipe goes to the carousel.
            Box(
                Modifier
                    .matchParentSize()
                    .clickable(interactionSource = null, indication = null, onClick = onClick),
            )
        }
    }
}

// endregion

// region Chat background row

private val TileWidth = 76.dp
private val TileWidthSelected = 164.dp
private val TileHeight = 156.dp

/** The box with the background row (the one in use first, wide and named) and More backgrounds. */
@Composable
private fun BackgroundRow(
    current: ChatBackground,
    onSelected: (ChatBackground) -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val order = remember(current) { listOf(current) + ChatBackgroundsComponent.Order.filter { it != current } }
    val scroll = rememberScrollState()
    LaunchedEffect(current) { scroll.animateScrollTo(0) }
    val group = stringResource(Res.string.appearance_background_group)

    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(AppTokens.Corner.extraLarge))
            .background(GroupedListDefaults.rowColor)
            .padding(top = 16.dp, bottom = 4.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .semantics { contentDescription = group }
                .selectableGroup()
                .horizontalScroll(scroll)
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            order.forEach { background ->
                key(background) {
                    BackgroundTile(background, selected = background == current, onClick = { onSelected(background) })
                }
            }
        }
        TextButton(
            onClick = onMore,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            shape = CircleShape,
        ) {
            Icon(painterResource(Res.drawable.ic_photo_library), contentDescription = null, tint = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.width(12.dp))
            Text(
                stringResource(Res.string.appearance_more_backgrounds),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun BackgroundTile(background: ChatBackground, selected: Boolean, onClick: () -> Unit) {
    val motion = rememberAppMotion()
    val width by animateDpAsState(if (selected) TileWidthSelected else TileWidth, motion.defaultSpatial(), label = "tile")
    val corner by animateDpAsState(if (selected) AppTokens.Corner.extraLarge else TileWidth / 2, motion.defaultSpatial(), label = "corner")
    val shape = RoundedCornerShape(corner)
    val ring = MaterialTheme.colorScheme.outlineVariant
    val name = stringResource(background.label)
    val description = buildList {
        add(name)
        if (background == ChatBackground.None) add(stringResource(Res.string.appearance_background_plain))
        if (selected) add(stringResource(Res.string.appearance_background_in_use))
    }.joinToString(", ")

    Box(
        Modifier
            .size(width, TileHeight)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .selectable(selected = selected, role = Role.RadioButton, onClick = { if (!selected) onClick() })
            .semantics { contentDescription = description },
    ) {
        ChatWallpaper(background, Modifier.matchParentSize(), tile = 150.dp)
        if (background == ChatBackground.None) {
            Icon(
                painterResource(Res.drawable.ic_format_color_reset),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.Center),
            )
        }
        if (selected) {
            Text(
                text = name,
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                maxLines = 1,
                modifier = Modifier
                    .clearAndSetSemantics { }
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.48f))))
                    .padding(start = 16.dp, top = 28.dp, end = 16.dp, bottom = 14.dp),
            )
        }
        // The 1 dp inset ring (CSS inset box-shadow), over the picture.
        Box(Modifier.matchParentSize().drawBehind { drawOutline(shape.createOutline(size, layoutDirection, this), ring, style = Stroke(2.dp.toPx())) })
    }
}

// endregion

// region Theme, Colour, Messages

@Composable
private fun ThemeSection(model: AppearanceComponent.Model, component: AppearanceComponent) {
    val dark = LocalDarkTheme.current
    GroupedListSection(header = stringResource(Res.string.theme_title)) {
        StaticRow(index = 0, count = 2) {
            ThemeButtons(model.theme, component::onThemeSelected)
        }
        GroupedSwitchListItem(
            index = 1,
            count = 2,
            checked = model.pureBlack,
            onCheckedChange = component::onPureBlackToggled,
            modifier = Modifier.heightIn(min = SettingsRowMinHeight),
            leadingContent = { SettingsRowIcon(painterResource(Res.drawable.ic_contrast)) },
            supportingContent = {
                Text(
                    stringResource(
                        when {
                            dark && model.pureBlack -> Res.string.appearance_pure_black_dark_on
                            dark -> Res.string.appearance_pure_black_dark_off
                            model.pureBlack -> Res.string.appearance_pure_black_light_on
                            else -> Res.string.appearance_pure_black_light_off
                        },
                    ),
                )
            },
        ) { Text(stringResource(Res.string.appearance_pure_black)) }
    }
}

/** System, Light, Dark as a connected button group, one always on. */
@Composable
private fun ThemeButtons(selected: ThemeMode, onSelected: (ThemeMode) -> Unit) {
    val reduce = LocalReduceMotion.current
    val modes = ThemeMode.entries
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        modes.forEachIndexed { index, mode ->
            val shapes = when (index) {
                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                modes.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
            }.let { if (reduce) ToggleButtonShapes(it.shape, it.shape, it.checkedShape) else it }
            val label = stringResource(mode.label)
            ToggleButton(
                checked = mode == selected,
                onCheckedChange = { if (mode != selected) onSelected(mode) },
                shapes = shapes,
                modifier = Modifier.weight(1f),
            ) {
                Icon(painterResource(mode.icon), contentDescription = null, modifier = Modifier.size(AppTokens.Size.iconMedium))
                Spacer(Modifier.width(8.dp))
                Text(label, maxLines = 1)
            }
        }
    }
}

private val ThemeMode.label: StringResource
    get() = when (this) {
        ThemeMode.System -> Res.string.theme_system
        ThemeMode.Light -> Res.string.theme_light
        ThemeMode.Dark -> Res.string.theme_dark
    }

private val ThemeMode.icon
    get() = when (this) {
        ThemeMode.System -> Res.drawable.ic_brightness_auto
        ThemeMode.Light -> Res.drawable.ic_light_mode
        ThemeMode.Dark -> Res.drawable.ic_dark_mode
    }

@Composable
private fun ColourSection(
    model: AppearanceComponent.Model,
    onWallpaperColorsToggled: (Boolean) -> Unit,
    onPaletteSelected: (ColorPalette) -> Unit,
) {
    val count = if (wallpaperColorsSupported) 2 else 1
    GroupedListSection(header = stringResource(Res.string.appearance_colour_header)) {
        if (wallpaperColorsSupported) {
            GroupedSwitchListItem(
                index = 0,
                count = count,
                checked = model.wallpaperColors,
                onCheckedChange = onWallpaperColorsToggled,
                modifier = Modifier.heightIn(min = SettingsRowMinHeight),
                leadingContent = { SettingsRowIcon(painterResource(Res.drawable.ic_wallpaper)) },
                supportingContent = {
                    Text(
                        stringResource(
                            if (model.wallpaperColors) Res.string.appearance_wallpaper_colours_on
                            else Res.string.appearance_wallpaper_colours_off,
                        ),
                    )
                },
            ) { Text(stringResource(Res.string.appearance_wallpaper_colours)) }
        }
        StaticRow(index = count - 1, count = count) {
            PaletteGrid(
                selected = model.palette.takeUnless { model.wallpaperColors },
                disabled = model.wallpaperColors,
                onSelected = onPaletteSelected,
            )
        }
    }
    Note(
        painterResource(Res.drawable.ic_info),
        stringResource(
            when {
                model.wallpaperColors -> Res.string.appearance_palette_note_wallpaper
                !wallpaperColorsSupported -> Res.string.appearance_palette_note_ios
                else -> Res.string.appearance_palette_note
            },
        ),
    )
}

/** The eight palettes, four to a line: a dot of primary over secondary and tertiary containers, then the name. */
@Composable
private fun PaletteGrid(selected: ColorPalette?, disabled: Boolean, onSelected: (ColorPalette) -> Unit) {
    val group = stringResource(Res.string.appearance_palette_group)
    Column(
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = group }.selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ColorPalette.entries.chunked(4).forEach { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                line.forEach { palette ->
                    Swatch(
                        palette = palette,
                        selected = palette == selected,
                        disabled = disabled,
                        onClick = { onSelected(palette) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun Swatch(
    palette: ColorPalette,
    selected: Boolean,
    disabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = rememberAppMotion()
    val dark = LocalDarkTheme.current
    val scheme = remember(palette, dark) { appColorScheme(palette.toAppPalette(), dark) }
    val corner by animateDpAsState(if (selected) AppTokens.Corner.large else 26.dp, motion.fastSpatial(), label = "swatch")
    val shape = RoundedCornerShape(corner)
    val name = stringResource(palette.label)
    val description = buildString {
        append(if (palette == ColorPalette.Purple) stringResource(Res.string.appearance_palette_default, name) else name)
        if (disabled) append(". ").append(stringResource(Res.string.appearance_palette_hint))
    }

    Column(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(AppTokens.Corner.medium))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = description }
            .alpha(if (disabled) 0.38f else 1f)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier
                .size(52.dp)
                .focusRing(visible = selected, shape = shape, color = MaterialTheme.colorScheme.primary, offset = 3.dp)
                .clip(shape)
                .drawBehind {
                    val half = size.height / 2
                    drawRect(scheme.primary, size = Size(size.width, half))
                    drawRect(scheme.secondaryContainer, topLeft = Offset(0f, half), size = Size(size.width / 2, half))
                    drawRect(scheme.tertiaryContainer, topLeft = Offset(size.width / 2, half), size = Size(size.width / 2, half))
                },
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Box(
                    Modifier.size(AppTokens.Size.reactionChip).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceBright),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(Res.drawable.ic_check),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(AppTokens.Size.iconMedium),
                    )
                }
            }
        }
        Text(name, style = MaterialTheme.typography.labelMedium, maxLines = 1, modifier = Modifier.clearAndSetSemantics { })
    }
}

private val ColorPalette.label: StringResource
    get() = when (this) {
        ColorPalette.Purple -> Res.string.appearance_palette_purple
        ColorPalette.Blue -> Res.string.appearance_palette_blue
        ColorPalette.Teal -> Res.string.appearance_palette_teal
        ColorPalette.Green -> Res.string.appearance_palette_green
        ColorPalette.Amber -> Res.string.appearance_palette_amber
        ColorPalette.Red -> Res.string.appearance_palette_red
        ColorPalette.Pink -> Res.string.appearance_palette_pink
        ColorPalette.Grey -> Res.string.appearance_palette_grey
    }

/** Text size in chats: the value above a full-width slider of the five sizes, a small and a big A under it. */
@Composable
private fun MessagesSection(size: MessageTextSize, onSelected: (MessageTextSize) -> Unit) {
    val sizes = MessageTextSize.entries
    // Local while dragging; the stored size comes back through the model.
    var position by remember(size) { mutableFloatStateOf(sizes.indexOf(size).toFloat()) }
    val shown = sizes[position.roundToInt().coerceIn(0, sizes.lastIndex)]
    val shownLabel = stringResource(shown.label)
    val value = stringResource(Res.string.appearance_text_size_value, shown.sp, shownLabel)
    val sliderLabel = stringResource(Res.string.appearance_text_size_label)

    GroupedListSection(header = stringResource(Res.string.appearance_messages_header)) {
        StaticRow(index = 0, count = 1) {
            Column(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(Res.string.appearance_text_size),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f),
                    )
                    Text(value, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Slider(
                    value = position,
                    onValueChange = { new ->
                        position = new
                        val picked = sizes[new.roundToInt().coerceIn(0, sizes.lastIndex)]
                        if (picked != size) onSelected(picked)
                    },
                    valueRange = 0f..sizes.lastIndex.toFloat(),
                    steps = sizes.size - 2,
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics {
                            contentDescription = sliderLabel
                            stateDescription = value
                        },
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp).clearAndSetSemantics { },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val color = MaterialTheme.colorScheme.onSurfaceVariant
                    Text("A", style = MaterialTheme.typography.labelMedium, color = color)
                    Text("A", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Normal), color = color)
                }
            }
        }
    }
    Note(painterResource(Res.drawable.ic_info), stringResource(Res.string.appearance_text_size_note))
}

private val MessageTextSize.label: StringResource
    get() = when (this) {
        MessageTextSize.Small -> Res.string.appearance_text_small
        MessageTextSize.Default -> Res.string.appearance_text_default
        MessageTextSize.Large -> Res.string.appearance_text_large
        MessageTextSize.Larger -> Res.string.appearance_text_larger
        MessageTextSize.Largest -> Res.string.appearance_text_largest
    }

// endregion

// region Parts

/** A row of a group that is not a list item: a control with 12/16 padding on the row colour. */
@Composable
private fun StaticRow(index: Int, count: Int, content: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(GroupedListDefaults.shape(index, count))
            .background(GroupedListDefaults.rowColor)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) { content() }
}

/** A note under a group, 8 dp closer to it than the group's own bottom spacing (design margin-top −8). */
@Composable
private fun Note(icon: Painter, text: String) {
    SettingsNote(
        icon = icon,
        text = text,
        modifier = Modifier.pullUp(8.dp),
        padding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
    )
}

private fun Modifier.pullUp(by: Dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val px = by.roundToPx()
    layout(placeable.width, (placeable.height - px).coerceAtLeast(0)) { placeable.place(0, -px) }
}

/** Wider than the page's 16 dp side padding by [by] on each side (design margin 0 −16). */
private fun Modifier.bleed(by: Dp): Modifier = layout { measurable, constraints ->
    val px = by.roundToPx()
    val placeable = measurable.measure(
        constraints.copy(minWidth = constraints.minWidth + px * 2, maxWidth = constraints.maxWidth + px * 2),
    )
    layout(placeable.width - px * 2, placeable.height) { placeable.place(-px, 0) }
}

// endregion

@Preview
@Composable
private fun AppearanceContentLightPreview() {
    AppTheme(darkTheme = false) { AppearanceContent(PreviewAppearanceComponent()) }
}

@Preview
@Composable
private fun AppearanceContentDarkPreview() {
    AppTheme(darkTheme = true, pureBlack = true) {
        AppearanceContent(
            PreviewAppearanceComponent(
                PreviewAppearanceComponent.Design.copy(pureBlack = true, palette = ColorPalette.Teal, chatBackground = ChatBackground.Aurora),
            ),
        )
    }
}
