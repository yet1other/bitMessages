package com.yet1other.bit.ui.screens.groupchat.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.yet1other.bit.resources.AppTokens
import com.yet1other.bit.resources.IdentityColors
import com.yet1other.bit.resources.LocalDarkTheme
import com.yet1other.bit.resources.Res
import com.yet1other.bit.resources.ic_close
import com.yet1other.bit.resources.ic_keyboard_arrow_down
import com.yet1other.bit.resources.ic_reply
import com.yet1other.bit.ui.common.CircleIconButton
import com.yet1other.bit.ui.common.messageTextStyle
import com.yet1other.bit.ui.common.rememberAppMotion
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import kotlin.math.roundToInt
import androidx.compose.animation.core.animate as animateValue

/*
 * Message pieces of the local group chat (Group.dc.html) that the Live area (Live.dc.html) draws the same way:
 * bubbles, the run header, the quote block, system lines, the reply preview and the counter of the composer,
 * the scroll-to-latest button and swipe to reply. Candidates for ui/common once the private chat settles its own.
 */

/** Sizes and shapes of group and Live bubbles. */
internal object GroupBubbleDefaults {
    /** Text bubbles and the quote block. */
    val MaxWidth: Dp = 288.dp

    /** Albums. */
    val MediaWidth: Dp = 264.dp

    /** The list gap between messages; a run from one sender is 2 dp apart. */
    val Gap: Dp = 12.dp
    val RunGap: Dp = 2.dp

    /**
     * Incoming: a 4 dp corner at the top on the sender's side, and at the bottom too while the run goes on
     * ([joinNext]). Outgoing: the 4 dp tail at the bottom end.
     */
    fun shape(mine: Boolean, joinNext: Boolean = false): Shape {
        val big = AppTokens.Corner.large
        val small = AppTokens.Corner.extraSmall
        return if (mine) {
            RoundedCornerShape(topStart = big, topEnd = big, bottomEnd = small, bottomStart = big)
        } else {
            RoundedCornerShape(topStart = small, topEnd = big, bottomEnd = big, bottomStart = if (joinNext) small else big)
        }
    }

    /** Albums: 16 dp corners with the 4 dp tail at the bottom on the sender's side. */
    fun albumShape(mine: Boolean): Shape {
        val big = AppTokens.Corner.large
        val small = AppTokens.Corner.extraSmall
        return if (mine) {
            RoundedCornerShape(topStart = big, topEnd = big, bottomEnd = small, bottomStart = big)
        } else {
            RoundedCornerShape(topStart = big, topEnd = big, bottomEnd = big, bottomStart = small)
        }
    }

    @Composable
    fun containerColor(mine: Boolean): Color =
        if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh

    @Composable
    fun contentColor(mine: Boolean): Color =
        if (mine) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
}

/** A 24 dp identity circle with a label-medium initial (run headers, the Live nickname). Decorative. */
@Composable
internal fun SmallIdentityAvatar(initial: String, colorIndex: Int, modifier: Modifier = Modifier) {
    val identity = IdentityColors.of(colorIndex, LocalDarkTheme.current)
    Box(
        modifier = modifier.size(24.dp).clip(CircleShape).background(identity.container),
        contentAlignment = Alignment.Center,
    ) {
        Text(initial, style = MaterialTheme.typography.labelMedium, color = identity.onContainer, maxLines = 1)
    }
}

/** The run header: 24 dp avatar, nickname (title-small) and, for text runs, the time. Hidden from screen readers. */
@Composable
internal fun SenderHeader(
    initial: String,
    colorIndex: Int,
    nickname: String,
    time: String?,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.heightIn(min = 32.dp).clearAndSetSemantics { },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SmallIdentityAvatar(initial, colorIndex)
        Text(
            text = nickname,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (time != null) {
            Text(time, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

/** An incoming text bubble: surface-container-high, body-large, 8 x 12 padding, at most 288 dp. Hidden from screen readers. */
@Composable
internal fun IncomingBubble(text: String, joinNext: Boolean, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = messageTextStyle(),
        color = GroupBubbleDefaults.contentColor(mine = false),
        modifier = modifier
            .widthIn(max = GroupBubbleDefaults.MaxWidth)
            .clip(GroupBubbleDefaults.shape(mine = false, joinNext = joinNext))
            .background(GroupBubbleDefaults.containerColor(mine = false))
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .clearAndSetSemantics { },
    )
}

/**
 * An own text bubble: primary-container, the text, then [meta] ("14:30" or "14:13 · Sent") and the optional
 * [statusIcon] at the end. Hidden from screen readers.
 */
@Composable
internal fun OwnBubble(
    text: String,
    meta: String,
    modifier: Modifier = Modifier,
    statusIcon: DrawableResource? = null,
    statusTint: Color = Color.Unspecified,
) {
    Column(
        modifier = modifier
            .widthIn(max = GroupBubbleDefaults.MaxWidth)
            .clip(GroupBubbleDefaults.shape(mine = true))
            .background(GroupBubbleDefaults.containerColor(mine = true))
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .clearAndSetSemantics { },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        CompositionLocalProvider(LocalContentColor provides GroupBubbleDefaults.contentColor(mine = true)) {
            Text(text, style = messageTextStyle())
            Row(
                modifier = Modifier.align(Alignment.End),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(meta, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                if (statusIcon != null) {
                    val tint = if (statusTint == Color.Unspecified) LocalContentColor.current else statusTint
                    Icon(painterResource(statusIcon), contentDescription = null, tint = tint, modifier = Modifier.size(AppTokens.Size.iconMedium))
                }
            }
        }
    }
}

/** The quote of a reply above its bubble: reply icon, who (title-small) and one line of text. Hidden from screen readers. */
@Composable
internal fun QuoteBlock(from: String, text: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .widthIn(max = GroupBubbleDefaults.MaxWidth)
            .heightIn(min = AppTokens.Size.touchTarget)
            .clip(RoundedCornerShape(AppTokens.Corner.medium))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clearAndSetSemantics { },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(Res.drawable.ic_reply), contentDescription = null, modifier = Modifier.size(AppTokens.Size.iconMedium))
        Column(Modifier.weight(1f, fill = false)) {
            Text(from, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(text, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A system line: a centred surface-container-high pill with a 20 dp icon and label-medium text. */
@Composable
internal fun SystemLine(icon: DrawableResource, text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(
            modifier = Modifier
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .semantics(mergeDescendants = true) { },
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) {
                Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(AppTokens.Size.iconMedium))
                Text(text, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/**
 * The reply preview above the composer's text: surface-container-highest, reply icon in primary, who and one
 * line of the quoted text, and a close button ([cancelLabel]).
 */
@Composable
internal fun ReplyPreview(
    from: String,
    text: String,
    cancelLabel: String,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(AppTokens.Corner.medium))
            .background(colors.surfaceContainerHighest)
            .padding(start = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(Res.drawable.ic_reply), contentDescription = null, tint = colors.primary, modifier = Modifier.size(AppTokens.Size.iconMedium))
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) { }) {
            Text(from, style = MaterialTheme.typography.titleSmall, color = colors.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(text, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onCancel) {
            Icon(painterResource(Res.drawable.ic_close), contentDescription = cancelLabel, modifier = Modifier.size(AppTokens.Size.iconMedium))
        }
    }
}

/**
 * The counter under the composer's text (Limits board): [hint] on the start side (error colour when [error]),
 * [count] ("65 left" or "−9") on the end side, read as [countDescription]. Screen readers hear it when it
 * appears, at 0 and when it goes over ([announcement] changes only then), not on every key.
 */
@Composable
internal fun ComposerCounter(
    count: String,
    countDescription: String,
    hint: String?,
    error: Boolean,
    announcement: String,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.weight(1f)) {
            if (hint != null) {
                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (error) colors.error else colors.onSurfaceVariant,
                    modifier = Modifier.clearAndSetSemantics { },
                )
            }
        }
        Text(
            text = count,
            style = MaterialTheme.typography.labelMedium,
            color = if (error) colors.error else colors.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.clearAndSetSemantics { contentDescription = countDescription },
        )
    }
    // The polite announcement: its text changes only when the counter appears, reaches 0 or goes over.
    Box(
        Modifier
            .size(0.dp)
            .semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = announcement
            },
    )
}

/** The tonal "Scroll to the latest message" circle; fades in when [visible]. */
@Composable
internal fun ScrollToLatestButton(
    visible: Boolean,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = rememberAppMotion()
    AnimatedVisibility(visible = visible, modifier = modifier, enter = motion.fadeEnter(), exit = motion.fadeExit()) {
        CircleIconButton(
            painter = painterResource(Res.drawable.ic_keyboard_arrow_down),
            contentDescription = label,
            onClick = onClick,
        )
    }
}

/**
 * Swipe a message towards the end to reply: the row follows the finger up to 80 dp and a reply circle shows
 * behind it; past 56 dp it arms with a haptic tick and lifting the finger calls [onReply]. Screen readers get
 * the same through the bubble's Reply action instead. The return glides on the theme's fast spatial spring
 * (snaps under reduce motion).
 */
@Composable
internal fun SwipeToReply(
    onReply: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val motion = rememberAppMotion()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val threshold = with(density) { 56.dp.toPx() }
    val limit = with(density) { 80.dp.toPx() }
    val scope = rememberCoroutineScope()
    val currentOnReply by rememberUpdatedState(onReply)
    var offset by remember { mutableFloatStateOf(0f) }
    var armed by remember { mutableStateOf(false) }

    fun settle() {
        val from = offset
        scope.launch { animateValue(from, 0f, animationSpec = motion.fastSpatial()) { value, _ -> offset = value } }
    }

    Box(
        modifier = modifier.then(
            if (enabled) {
                Modifier.pointerInput(rtl) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            if (armed) currentOnReply()
                            armed = false
                            settle()
                        },
                        onDragCancel = {
                            armed = false
                            settle()
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            val towardsEnd = if (rtl) -dragAmount else dragAmount
                            offset = (offset + towardsEnd).coerceIn(0f, limit)
                            if (offset != 0f) change.consume()
                            val nowArmed = offset >= threshold
                            if (nowArmed && !armed) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            armed = nowArmed
                        },
                    )
                }
            } else {
                Modifier
            },
        ),
    ) {
        if (offset > 0f) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 8.dp)
                    .size(32.dp)
                    .graphicsLayer { alpha = (offset / threshold).coerceIn(0f, 1f) }
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_reply),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(AppTokens.Size.iconMedium),
                )
            }
        }
        Box(Modifier.offset { IntOffset(x = (if (rtl) -offset else offset).roundToInt(), y = 0) }) { content() }
    }
}

/**
 * The message actions overlay (MsgMenu.dc.html, no emoji row in groups or the Live area): a scrim that closes it
 * ([dismissLabel]), the lifted bubble ([bubble]) and the menu card ([menuLabel]) below it, on the sender's side
 * ([alignEnd] for own messages). The bubble lifts (scale 1.03, level 3 shadow) except under reduce motion; the
 * menu scales in and fades (a 100 ms fade under reduce motion). Fill the screen with [modifier].
 */
@Composable
internal fun MessageActionsOverlay(
    onDismiss: () -> Unit,
    dismissLabel: String,
    menuLabel: String,
    alignEnd: Boolean,
    bubble: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable ColumnScope.() -> Unit,
) {
    val motion = rememberAppMotion()
    val colors = MaterialTheme.colorScheme
    val shown = remember { MutableTransitionState(false) }
    shown.targetState = true
    Box(modifier) {
        AnimatedVisibility(
            visibleState = shown,
            modifier = Modifier.matchParentSize(),
            enter = motion.fadeEnter(),
            exit = motion.fadeExit(),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(colors.scrim.copy(alpha = AppTokens.Opacity.scrim))
                    .clickable(interactionSource = null, indication = null, onClick = onDismiss)
                    .semantics { contentDescription = dismissLabel },
            )
        }
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            horizontalAlignment = if (alignEnd) Alignment.End else Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                Modifier.graphicsLayer {
                    if (!motion.reduceMotion) {
                        scaleX = 1.03f
                        scaleY = 1.03f
                        shadowElevation = AppTokens.Elevation.level3.toPx()
                        shape = RoundedCornerShape(AppTokens.Corner.large)
                    }
                },
            ) { bubble() }
            AnimatedVisibility(visibleState = shown, enter = motion.menuEnter(), exit = motion.menuExit()) {
                Surface(
                    shape = RoundedCornerShape(AppTokens.Corner.large),
                    color = colors.surfaceContainerHigh,
                    contentColor = colors.onSurface,
                    shadowElevation = AppTokens.Elevation.level2,
                    modifier = Modifier.semantics { paneTitle = menuLabel },
                ) {
                    Column(
                        modifier = Modifier.width(IntrinsicSize.Max).widthIn(min = 232.dp).padding(vertical = 8.dp),
                        content = actions,
                    )
                }
            }
        }
    }
}

/** One row of the message actions menu: 24 dp icon and body-large label, 48 dp high; [destructive] in the error colour. */
@Composable
internal fun MessageActionItem(
    icon: DrawableResource,
    label: String,
    onClick: () -> Unit,
    destructive: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val color = if (destructive) colors.error else colors.onSurface
    DropdownMenuItem(
        text = { Text(label, style = MaterialTheme.typography.bodyLarge) },
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        leadingIcon = { Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(AppTokens.Size.icon)) },
        colors = MenuDefaults.itemColors(textColor = color, leadingIconColor = color),
        contentPadding = PaddingValues(horizontal = 16.dp),
    )
}
