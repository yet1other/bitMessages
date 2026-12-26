package com.yet1other.bit.ui.common

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yet1other.bit.resources.AppTokens
import com.yet1other.bit.resources.Res
import com.yet1other.bit.resources.common_reactions_more
import com.yet1other.bit.resources.common_reactions_show_all
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * One reaction chip. [key] is stable per emoji on the message; [count] above 1 shows the number;
 * [selected] means your reaction is in it (secondary container); [pending] is your reaction before the
 * delivery ack (50% opacity). [contentDescription] is the spoken label ("Your reaction: folded hands").
 */
@Immutable
internal data class ReactionChipItem(
    val key: String,
    val emoji: String,
    val count: Int,
    val selected: Boolean,
    val contentDescription: String,
    val pending: Boolean = false,
)

/**
 * A reaction chip: 28 dp visual with a 2 dp ring in [ringColor] (the page colour, so it separates from the
 * bubble it overlaps), emoji 16 sp and count label-medium. Touch target is 48 dp: Compose widens small
 * pointer targets to 48 dp, so the layout stays 28 dp. Count changes cross-fade; width animates.
 * [onClick] null: only shown, no button.
 */
@Composable
internal fun ReactionChip(
    item: ReactionChipItem,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    ringColor: Color = MaterialTheme.colorScheme.surface,
    onClickLabel: String? = null,
) {
    val motion = rememberAppMotion()
    val alpha by animateFloatAsState(
        targetValue = if (item.pending) AppTokens.Opacity.pending else 1f,
        animationSpec = motion.defaultEffects(),
    )
    ChipSurface(
        selected = item.selected,
        onClick = onClick,
        ringColor = ringColor,
        modifier = modifier
            .graphicsLayer { this.alpha = alpha }
            .semantics(mergeDescendants = true) {
                contentDescription = item.contentDescription
                if (onClick == null) return@semantics
                selected = item.selected
                role = Role.Button
                if (onClickLabel != null) this.onClick(label = onClickLabel, action = null)
            },
    ) {
        Text(item.emoji, fontSize = 16.sp, lineHeight = 16.sp, modifier = Modifier.clearAndSetSemantics { })
        if (item.count > 1) {
            AnimatedContent(
                targetState = item.count,
                transitionSpec = { motion.fadeEnter() togetherWith motion.fadeExit() },
                modifier = Modifier.clearAndSetSemantics { },
            ) { count ->
                Text(count.toString(), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/** The "+N" chip; opens the Reactions sheet. */
@Composable
internal fun ReactionOverflowChip(
    hiddenCount: Int,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    ringColor: Color = MaterialTheme.colorScheme.surface,
) {
    val label = pluralStringResource(Res.plurals.common_reactions_more, hiddenCount, hiddenCount)
    val clickLabel = stringResource(Res.string.common_reactions_show_all)
    ChipSurface(
        selected = false,
        onClick = onClick,
        ringColor = ringColor,
        modifier = modifier.semantics(mergeDescendants = true) {
            contentDescription = label
            if (onClick == null) return@semantics
            role = Role.Button
            this.onClick(label = clickLabel, action = null)
        },
    ) {
        Text("+$hiddenCount", style = MaterialTheme.typography.labelMedium, modifier = Modifier.clearAndSetSemantics { })
    }
}

@Composable
private fun ChipSurface(
    selected: Boolean,
    onClick: (() -> Unit)?,
    ringColor: Color,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    val colors = MaterialTheme.colorScheme
    val motion = rememberAppMotion()
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        val color = if (selected) colors.secondaryContainer else colors.surfaceContainerHighest
        val contentColor = if (selected) colors.onSecondaryContainer else colors.onSurface
        val border = BorderStroke(2.dp, ringColor)
        val row: @Composable () -> Unit = {
            Row(
                modifier = Modifier
                    .animateContentSize(motion.fastSpatial())
                    .defaultMinSize(minWidth = 36.dp, minHeight = AppTokens.Size.reactionChip)
                    .padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                content()
            }
        }
        if (onClick == null) {
            Surface(modifier, CircleShape, color, contentColor, border = border, content = row)
        } else {
            Surface(
                onClick = onClick,
                modifier = modifier.focusRing(focused, CircleShape, colors.primary, offset = 1.dp),
                shape = CircleShape,
                color = color,
                contentColor = contentColor,
                border = border,
                interactionSource = interactions,
                content = row,
            )
        }
    }
}

/**
 * The chips under a bubble: up to [maxChips]; with more, [maxChips] - 1 chips and a "+N" chip
 * ([onOverflowClick] opens the Reactions sheet). 4 dp apart. A chip added after the row first shows pops
 * in (scale 0.4 to 1, expressive fast spring); a removed chip fades out (fast effects) while the others
 * slide into place. Under reduce motion every step is a 150 ms fade.
 */
@Composable
internal fun ReactionChipRow(
    items: List<ReactionChipItem>,
    /** Null: the chips are only shown. */
    onChipClick: ((ReactionChipItem) -> Unit)?,
    onOverflowClick: () -> Unit,
    modifier: Modifier = Modifier,
    maxChips: Int = 5,
    ringColor: Color = MaterialTheme.colorScheme.surface,
) {
    val motion = rememberAppMotion()
    val overflow = items.size > maxChips
    val shown = if (overflow) items.take(maxChips - 1) else items
    val tracker = remember { ChipRowTracker() }
    val entries = remember(shown) { tracker.update(shown) }
    SideEffect { entries.forEach { if (it.exiting) it.state.targetState = false } }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        entries.forEach { entry ->
            key(entry.item.key) {
                AnimatedVisibility(
                    visibleState = entry.state,
                    enter = motion.popEnter() + expandHorizontally(motion.fastSpatial(), expandFrom = Alignment.Start, clip = false),
                    exit = motion.fadeExit() + shrinkHorizontally(motion.fastSpatial(), shrinkTowards = Alignment.Start, clip = false),
                ) {
                    ReactionChip(entry.item, onClick = onChipClick?.let { click -> { click(entry.item) } }, ringColor = ringColor)
                }
            }
        }
        if (overflow) {
            ReactionOverflowChip(items.size - shown.size, onClick = onOverflowClick.takeIf { onChipClick != null }, ringColor = ringColor)
        }
    }
}

private class ChipEntry(
    val item: ReactionChipItem,
    val state: MutableTransitionState<Boolean>,
    val exiting: Boolean = false,
)

/** Keeps removed chips in place until their exit has run, and knows which chips were there first. */
private class ChipRowTracker {
    private var entries: List<ChipEntry> = emptyList()
    private var first = true

    fun update(shown: List<ReactionChipItem>): List<ChipEntry> {
        val old = entries.associateBy { it.item.key }
        val next = shown.mapTo(ArrayList()) { item ->
            val previous = old[item.key]
            val state = previous?.state?.takeIf { it.targetState }
                ?: MutableTransitionState(first).apply { targetState = true }
            ChipEntry(item, state)
        }
        val shownKeys = shown.mapTo(HashSet()) { it.key }
        entries.forEachIndexed { index, entry ->
            val gone = entry.item.key !in shownKeys
            val finished = !entry.state.currentState && !entry.state.targetState && entry.state.isIdle
            if (gone && !finished) next.add(index.coerceAtMost(next.size), ChipEntry(entry.item, entry.state, exiting = true))
        }
        first = false
        entries = next
        return next
    }
}
