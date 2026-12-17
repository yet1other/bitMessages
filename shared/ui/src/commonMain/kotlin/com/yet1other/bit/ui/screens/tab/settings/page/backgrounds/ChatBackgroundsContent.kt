package com.yet1other.bit.ui.screens.tab.settings.page.backgrounds

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.arkivanov.decompose.extensions.compose.subscribeAsState
import com.yet1other.bit.domain.settings.ChatBackground
import com.yet1other.bit.feature.tab.settings.page.backgrounds.ChatBackgroundsComponent
import com.yet1other.bit.feature.tab.settings.page.backgrounds.PreviewChatBackgroundsComponent
import com.yet1other.bit.feature.tab.settings.page.backgrounds.preview.BackgroundPreviewComponent
import com.yet1other.bit.feature.tab.settings.page.backgrounds.preview.PreviewBackgroundPreviewComponent
import com.yet1other.bit.resources.AppTheme
import com.yet1other.bit.resources.AppTokens
import com.yet1other.bit.resources.Res
import com.yet1other.bit.resources.appearance_background_in_use
import com.yet1other.bit.resources.background_preview_sample
import com.yet1other.bit.resources.background_preview_set
import com.yet1other.bit.resources.background_preview_title
import com.yet1other.bit.resources.background_sample_1
import com.yet1other.bit.resources.background_sample_2
import com.yet1other.bit.resources.background_sample_3
import com.yet1other.bit.resources.background_sample_4
import com.yet1other.bit.resources.backgrounds_note
import com.yet1other.bit.resources.backgrounds_open_preview
import com.yet1other.bit.resources.backgrounds_title
import com.yet1other.bit.resources.chat_day_today
import com.yet1other.bit.resources.common_cancel
import com.yet1other.bit.resources.ic_check
import com.yet1other.bit.resources.ic_close
import com.yet1other.bit.resources.ic_done
import com.yet1other.bit.resources.ic_done_all
import com.yet1other.bit.resources.ic_format_color_reset
import com.yet1other.bit.resources.ic_info
import com.yet1other.bit.ui.common.ChatWallpaper
import com.yet1other.bit.ui.common.focusRing
import com.yet1other.bit.ui.common.messageTextStyle
import com.yet1other.bit.ui.common.rememberAppMotion
import com.yet1other.bit.ui.screens.tab.settings.component.SettingsNote
import com.yet1other.bit.ui.screens.tab.settings.component.SettingsPage
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * C21 Chat backgrounds: every background as a tall tile, three to a line, the one in use outlined and ticked. A tile
 * opens the full-screen preview over the gallery (the component's preview slot), which sets it or goes back.
 */
@Composable
internal fun ChatBackgroundsContent(
    component: ChatBackgroundsComponent,
    modifier: Modifier = Modifier,
) {
    val model by component.model.subscribeAsState()
    val previewSlot by component.previewSlot.subscribeAsState()

    Box(modifier.fillMaxSize()) {
        SettingsPage(
            title = stringResource(Res.string.backgrounds_title),
            onBack = component::onBackClicked,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                model.backgrounds.chunked(Columns).forEach { line ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        line.forEach { background ->
                            GalleryTile(
                                background = background,
                                selected = background == model.current,
                                onClick = { component.onBackgroundClicked(background) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        // Keep the last line's tiles the same width as the others.
                        repeat(Columns - line.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            SettingsNote(
                icon = painterResource(Res.drawable.ic_info),
                text = stringResource(Res.string.backgrounds_note),
                padding = PaddingValues(16.dp),
            )
        }

        previewSlot.child?.instance?.let { preview ->
            BackgroundPreview(preview, Modifier.fillMaxSize())
        }
    }
}

private const val Columns = 3

@Composable
private fun GalleryTile(
    background: ChatBackground,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = rememberAppMotion()
    val corner by animateDpAsState(
        if (selected) AppTokens.Corner.extraLarge else AppTokens.Corner.large,
        motion.fastSpatial(),
        label = "tile",
    )
    val shape = RoundedCornerShape(corner)
    val name = stringResource(background.label)
    val description = buildString {
        append(name)
        if (selected) append(", ").append(stringResource(Res.string.appearance_background_in_use))
        append(". ").append(stringResource(Res.string.backgrounds_open_preview))
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(AppTokens.Corner.large))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = description },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(224.dp)
                .focusRing(visible = selected, shape = shape, color = MaterialTheme.colorScheme.primary)
                .clip(shape)
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
        ) {
            ChatWallpaper(background, Modifier.matchParentSize())
            if (background == ChatBackground.None) {
                Icon(
                    painterResource(Res.drawable.ic_format_color_reset),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            if (selected) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .size(AppTokens.Size.reactionChip)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(Res.drawable.ic_check),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(AppTokens.Size.iconMedium),
                    )
                }
            }
        }
        Text(
            text = name,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().clearAndSetSemantics { },
        )
    }
}

/**
 * C21 Preview: a sample chat on the background with Cancel (the close button) and Set background. It covers the
 * gallery, and nothing under it takes a touch.
 */
@Composable
private fun BackgroundPreview(component: BackgroundPreviewComponent, modifier: Modifier = Modifier) {
    val title = stringResource(Res.string.background_preview_title)
    val name = stringResource(component.background.label)
    val bar = MaterialTheme.colorScheme.surfaceContainer
    val sides = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)

    Column(
        modifier
            .background(MaterialTheme.colorScheme.surface)
            // Swallows touches meant for the gallery under it.
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {})
            .semantics {
                paneTitle = title
                isTraversalGroup = true
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(bar)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .heightIn(min = 64.dp)
                .padding(start = 8.dp, top = 8.dp, end = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(onClick = component::onCancelClicked) {
                Icon(painterResource(Res.drawable.ic_close), contentDescription = stringResource(Res.string.common_cancel))
            }
            Column {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Text(name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        val sample = stringResource(Res.string.background_preview_sample)
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .semantics { contentDescription = sample },
        ) {
            ChatWallpaper(component.background, Modifier.matchParentSize())
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .windowInsetsPadding(sides)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SampleChat()
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(bar)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FilledTonalButton(onClick = component::onCancelClicked, modifier = Modifier.weight(1f)) {
                Text(stringResource(Res.string.common_cancel))
            }
            Button(onClick = component::onSetClicked, modifier = Modifier.weight(1f)) {
                Text(stringResource(Res.string.background_preview_set))
            }
        }
    }
}

/** The design's four sample messages; the bubbles keep the chat's look and the chosen message text size. */
@Composable
private fun ColumnScope.SampleChat() {
    val scheme = MaterialTheme.colorScheme
    Text(
        text = stringResource(Res.string.chat_day_today),
        style = MaterialTheme.typography.labelMedium,
        color = scheme.onSurfaceVariant,
        modifier = Modifier
            .align(Alignment.CenterHorizontally)
            .padding(bottom = 8.dp)
            .clip(CircleShape)
            .background(scheme.surfaceContainerHigh)
            .padding(horizontal = 12.dp, vertical = 4.dp),
    )
    SampleBubble(Res.string.background_sample_1, "10:40", outgoing = false)
    SampleBubble(Res.string.background_sample_2, "10:42", outgoing = false)
    SampleBubble(
        Res.string.background_sample_3,
        "10:43",
        outgoing = true,
        modifier = Modifier.padding(top = 8.dp),
        status = painterResource(Res.drawable.ic_done_all),
        statusTint = scheme.primary,
    )
    SampleBubble(
        Res.string.background_sample_4,
        "10:44",
        outgoing = true,
        status = painterResource(Res.drawable.ic_done),
        statusTint = scheme.onPrimaryContainer,
    )
}

@Composable
private fun ColumnScope.SampleBubble(
    text: StringResource,
    time: String,
    outgoing: Boolean,
    modifier: Modifier = Modifier,
    status: Painter? = null,
    statusTint: Color = Color.Unspecified,
) {
    val scheme = MaterialTheme.colorScheme
    val big = 16.dp
    val small = AppTokens.Corner.extraSmall
    val shape = if (outgoing) {
        RoundedCornerShape(topStart = big, topEnd = big, bottomEnd = small, bottomStart = big)
    } else {
        RoundedCornerShape(topStart = big, topEnd = big, bottomEnd = big, bottomStart = small)
    }
    val container = if (outgoing) scheme.primaryContainer else scheme.surfaceContainerHigh
    val content = if (outgoing) scheme.onPrimaryContainer else scheme.onSurface

    Column(
        modifier = modifier
            .align(if (outgoing) Alignment.End else Alignment.Start)
            .widthIn(max = 288.dp)
            .clip(shape)
            .background(container)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(stringResource(text), style = messageTextStyle(), color = content)
        Row(
            modifier = Modifier.align(Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(time, style = MaterialTheme.typography.labelSmall, color = content)
            if (status != null) {
                Icon(status, contentDescription = null, tint = statusTint, modifier = Modifier.size(AppTokens.Size.iconMedium))
            }
        }
    }
}

@Preview
@Composable
private fun ChatBackgroundsContentPreview() {
    AppTheme(darkTheme = false) { ChatBackgroundsContent(PreviewChatBackgroundsComponent()) }
}

@Preview
@Composable
private fun BackgroundPreviewDarkPreview() {
    AppTheme(darkTheme = true) { BackgroundPreview(PreviewBackgroundPreviewComponent(ChatBackground.Signals), Modifier.fillMaxSize()) }
}
