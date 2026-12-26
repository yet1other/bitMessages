package com.yet1other.bit.ui.screens.chat.menu.message

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.arkivanov.decompose.extensions.compose.subscribeAsState
import com.yet1other.bit.feature.chat.ChatComponent.Body
import com.yet1other.bit.feature.chat.QuickReaction
import com.yet1other.bit.feature.chat.menu.message.MessageMenuComponent
import com.yet1other.bit.feature.chat.menu.message.MessageMenuComponent.MessageAction
import com.yet1other.bit.feature.chat.menu.message.MessageMenuComponent.QuickChoice
import com.yet1other.bit.feature.chat.menu.message.PreviewMessageMenuComponent
import com.yet1other.bit.resources.*
import com.yet1other.bit.ui.common.AppMotion
import com.yet1other.bit.ui.common.FloatingBarDefaults
import com.yet1other.bit.ui.common.peerNameText
import com.yet1other.bit.ui.common.rememberAppMotion
import com.yet1other.bit.ui.screens.chat.component.BubbleDefaults
import com.yet1other.bit.ui.screens.chat.component.emojiName
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/**
 * The message menu, opened by a tap on a bubble as in Telegram for Android. The bubble itself stays in the
 * list (no copy of it is drawn): a 32 % scrim covers the screen except the bubble's own shape, the quick
 * reaction row sits just above the bubble ("+" opens the emoji picker) and the action list just under it, both
 * on the bubble's side. Near the bottom the list goes above the bubble. When neither fits (a long message that
 * fills the screen, wherever it was tapped) the menu goes to [tap]: the row just above it, the list just under it.
 * Everything stays inside the safe area (keyboard included). [anchor] is the bubble's bounds and [tap] the touch
 * point, both in this composable's coordinates (the chat screen passes them); no [tap] (keyboard, screen reader)
 * means the middle of the bubble's visible part, and no [anchor] centres the menu. The reaction row and the list
 * scale in from the bubble's side (0.85 to 1); under reduce motion everything fades.
 *
 * Copy puts the text on the clipboard before it tells the component. The scrim, back and Escape dismiss.
 */
@Composable
internal fun MessageMenu(
    component: MessageMenuComponent,
    modifier: Modifier = Modifier,
    anchor: Rect? = null,
    anchorJoined: Boolean = false,
    tap: Offset? = null,
) {
    val model by component.model.subscribeAsState()
    val motion = rememberAppMotion()
    val colors = MaterialTheme.colorScheme
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val visible = remember { MutableTransitionState(false).apply { targetState = true } }
    val mine = model.bubble.mine
    val paneTitle = stringResource(Res.string.chat_message_actions)
    val closeLabel = stringResource(Res.string.chat_menu_close)
    val insets = WindowInsets.safeDrawing
    val bubbleShape = BubbleDefaults.shape(mine, joined = anchorJoined)
    val scrimColor = colors.scrim.copy(alpha = AppTokens.Opacity.scrim)

    Box(
        modifier = modifier
            .fillMaxSize()
            .semantics { this.paneTitle = paneTitle }
            .onPreviewKeyEvent { event ->
                if (event.key == Key.Escape && event.type == KeyEventType.KeyUp) {
                    component.onDismissed()
                    true
                } else {
                    false
                }
            },
    ) {
        // Scrim (default effects in) with a hole in the bubble's shape, so the real bubble shows undimmed.
        // A tap dismisses; screen readers get a "Close message actions" button.
        AnimatedVisibility(visibleState = visible, enter = fadeIn(motion.defaultEffects())) {
            Box(
                Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val scrim = Path().apply {
                            fillType = PathFillType.EvenOdd
                            addRect(Rect(Offset.Zero, size))
                            if (anchor != null) {
                                val hole = Path().apply { addOutline(bubbleShape.createOutline(anchor.size, layoutDirection, this@drawWithCache)) }
                                addPath(hole, anchor.topLeft)
                            }
                        }
                        onDrawBehind { drawPath(scrim, scrimColor) }
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = component::onDismissed,
                    )
                    .clearAndSetSemantics {
                        contentDescription = closeLabel
                        role = Role.Button
                        onClick { component.onDismissed(); true }
                    },
            )
        }
        MenuLayout(
            anchor = anchor,
            tap = tap,
            mine = mine,
            topInset = { insets.getTop(it) },
            bottomInset = { insets.getBottom(it) },
            reactions = if (model.reactions.isNotEmpty()) {
                {
                    AnimatedVisibility(visibleState = visible, enter = menuEnter(motion, mine, fromBelow = true)) {
                        ReactionPicker(
                            choices = model.reactions,
                            more = model.moreReactions,
                            onChoice = { component.onReactionClicked(it.reaction) },
                            onMore = component::onMoreReactionsClicked,
                        )
                    }
                }
            } else {
                null
            },
            actions = {
                AnimatedVisibility(visibleState = visible, enter = menuEnter(motion, mine, fromBelow = false)) {
                    ActionList(
                        actions = model.actions,
                        author = model.author?.let { peerNameText(it) },
                        onAction = { action ->
                            if (action == MessageAction.Copy) {
                                model.bubble.body.words?.let { clipboard.setText(AnnotatedString(it)) }
                            }
                            component.onActionClicked(action)
                        },
                    )
                }
            },
        )
    }
}

/** Scale 0.85 to 1 from the bubble's side (the corner that touches the bubble), with a fade. */
private fun menuEnter(motion: AppMotion, mine: Boolean, fromBelow: Boolean) =
    if (motion.reduceMotion) {
        motion.menuEnter()
    } else {
        scaleIn(
            animationSpec = motion.fastSpatial(),
            initialScale = 0.85f,
            transformOrigin = TransformOrigin(if (mine) 1f else 0f, if (fromBelow) 1f else 0f),
        ) + fadeIn(motion.fastEffects())
    }

/**
 * Places the reaction row and the action list (vertically: [placeMenu]) on the bubble's side with 16 dp margins.
 */
@Composable
private fun MenuLayout(
    anchor: Rect?,
    tap: Offset?,
    mine: Boolean,
    topInset: (Density) -> Int,
    bottomInset: (Density) -> Int,
    reactions: (@Composable () -> Unit)?,
    actions: @Composable () -> Unit,
) {
    Layout(
        modifier = Modifier.fillMaxSize(),
        content = {
            Box { reactions?.invoke() }
            Box { actions() }
        },
    ) { measurables, constraints ->
        val margin = 16.dp.roundToPx()
        val gap = 8.dp.roundToPx()
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val child = Constraints(maxWidth = (width - margin * 2).coerceAtLeast(0), maxHeight = height)
        val (reactionRow, list) = measurables.map { it.measure(child) }
        val (rowTop, listTop) = placeMenu(
            minTop = topInset(this) + gap,
            maxBottom = height - bottomInset(this) - gap,
            gap = gap,
            rowHeight = reactionRow.height,
            listHeight = list.height,
            bubbleTop = anchor?.top?.roundToInt(),
            bubbleBottom = anchor?.bottom?.roundToInt(),
            tapY = tap?.y?.roundToInt(),
        )

        fun xOf(w: Int, bubbleX: Int?): Int {
            val fallback = if (mine) width - margin - w else margin
            return when {
                bubbleX == null -> fallback
                mine -> (bubbleX - w).coerceIn(margin, (width - margin - w).coerceAtLeast(margin))
                else -> bubbleX.coerceIn(margin, (width - margin - w).coerceAtLeast(margin))
            }
        }
        val edge = anchor?.let { (if (mine) it.right else it.left).roundToInt() }
        layout(width, height) {
            reactionRow.place(xOf(reactionRow.width, edge), rowTop)
            list.place(xOf(list.width, edge), listTop)
        }
    }
}

/** Where the reaction row and the action list start ([rowTop], [listTop]), in pixels from the top. */
internal data class MenuPlacement(val rowTop: Int, val listTop: Int)

/**
 * The menu's vertical layout inside the safe area [minTop]..[maxBottom], [gap] from the bubble. The list goes just
 * under the bubble and the row just above it, or both above it when the list does not fit under it. When neither
 * fits (a bubble taller than the free space, often taller than the screen) the menu goes to the tap: the row ends
 * [gap] above [tapY] and the list starts at it, moved as a block to stay inside the safe area. No [tapY] means the
 * middle of the bubble's visible part; no bubble ([bubbleTop] null) centres the menu. A [rowHeight] of 0 (no
 * reactions) leaves no gap for the row.
 */
internal fun placeMenu(
    minTop: Int,
    maxBottom: Int,
    gap: Int,
    rowHeight: Int,
    listHeight: Int,
    bubbleTop: Int?,
    bubbleBottom: Int?,
    tapY: Int?,
): MenuPlacement {
    val rowGap = if (rowHeight > 0) gap else 0
    val block = rowHeight + rowGap + listHeight

    fun stackAt(top: Int): MenuPlacement {
        val rowTop = top.coerceAtMost(maxBottom - block).coerceAtLeast(minTop)
        return MenuPlacement(rowTop, rowTop + rowHeight + rowGap)
    }

    if (bubbleTop == null || bubbleBottom == null) return stackAt((minTop + maxBottom - block) / 2)

    val below = bubbleBottom + gap
    val above = bubbleTop - gap - listHeight
    return when {
        below + listHeight <= maxBottom && bubbleBottom >= minTop -> {
            val rowTop = (bubbleTop - gap - rowHeight).coerceIn(minTop, (below - rowGap - rowHeight).coerceAtLeast(minTop))
            MenuPlacement(rowTop, below)
        }
        above - rowGap - rowHeight >= minTop && bubbleTop <= maxBottom -> MenuPlacement(above - rowGap - rowHeight, above)
        else -> {
            val visibleTop = bubbleTop.coerceIn(minTop, maxBottom)
            val visibleBottom = bubbleBottom.coerceIn(minTop, maxBottom)
            val point = tapY?.coerceIn(visibleTop, visibleBottom) ?: ((visibleTop + visibleBottom) / 2)
            stackAt(point - rowGap - rowHeight)
        }
    }
}

/** The quick six in protocol order, then "+" (add_reaction). Yours sit on secondary-container. */
@Composable
private fun ReactionPicker(
    choices: List<QuickChoice>,
    more: Boolean,
    onChoice: (QuickChoice) -> Unit,
    onMore: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = CircleShape,
        color = FloatingBarDefaults.containerColor,
        contentColor = colors.onSurface,
        shadowElevation = AppTokens.Elevation.level2,
        border = FloatingBarDefaults.border(),
    ) {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            choices.forEach { choice ->
                val name = emojiName(choice.reaction.emoji)
                val label = if (choice.mine) {
                    stringResource(Res.string.chat_menu_remove_reaction, name)
                } else {
                    stringResource(Res.string.chat_menu_react, name)
                }
                Box(
                    modifier = Modifier
                        .sizeIn(minWidth = AppTokens.Size.touchTarget, minHeight = AppTokens.Size.touchTarget)
                        .clip(CircleShape)
                        .background(if (choice.mine) colors.secondaryContainer else Color.Transparent)
                        .clickable(role = Role.Button, onClick = { onChoice(choice) })
                        .clearAndSetSemantics {
                            contentDescription = label
                            role = Role.Button
                            onClick { onChoice(choice); true }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(choice.reaction.emoji, style = MaterialTheme.typography.headlineMedium)
                }
            }
            if (more) {
                val label = stringResource(Res.string.chat_menu_more_reactions)
                Box(
                    modifier = Modifier
                        .size(AppTokens.Size.touchTarget)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClickLabel = null, onClick = onMore)
                        .semantics { contentDescription = label },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(Res.drawable.ic_add_reaction),
                        contentDescription = null,
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(AppTokens.Size.icon),
                    )
                }
            }
        }
    }
}

/** Reply, Copy, Select text, Forward, Info, Delete on this phone (error colour), Select, "Block Alex" ([author]): 48 dp rows, icon and body-large. */
@Composable
private fun ActionList(actions: List<MessageAction>, author: String?, onAction: (MessageAction) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(AppTokens.Corner.large),
        color = FloatingBarDefaults.containerColor,
        contentColor = colors.onSurface,
        shadowElevation = AppTokens.Elevation.level2,
        border = FloatingBarDefaults.border(),
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 232.dp)
                .width(IntrinsicSize.Max)
                .padding(vertical = 8.dp),
        ) {
            actions.forEach { action ->
                val (icon, text) = action.visual()
                val danger = action == MessageAction.Delete
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = AppTokens.Size.touchTarget)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = ripple(),
                            role = Role.Button,
                            onClick = { onAction(action) },
                        )
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val tint = if (danger) colors.error else colors.onSurfaceVariant
                    Icon(painterResource(icon), contentDescription = null, tint = tint, modifier = Modifier.size(AppTokens.Size.icon))
                    Text(
                        if (action == MessageAction.Block) stringResource(text, author.orEmpty()) else stringResource(text),
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (danger) colors.error else colors.onSurface,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                }
            }
        }
    }
}

private fun MessageAction.visual(): Pair<DrawableResource, StringResource> = when (this) {
    MessageAction.SendAgain -> Res.drawable.ic_send to Res.string.chat_send_again
    MessageAction.Reply -> Res.drawable.ic_reply to Res.string.chat_action_reply
    MessageAction.Copy -> Res.drawable.ic_content_copy to Res.string.chat_copy
    MessageAction.SelectText -> Res.drawable.ic_text_select to Res.string.chat_action_select_text
    MessageAction.Forward -> Res.drawable.ic_forward to Res.string.chat_forward
    MessageAction.Share -> Res.drawable.ic_share to Res.string.chat_action_share
    MessageAction.Save -> Res.drawable.ic_download to Res.string.chat_action_save
    MessageAction.Edit -> Res.drawable.ic_edit to Res.string.chat_edit
    MessageAction.Info -> Res.drawable.ic_info to Res.string.chat_action_info
    MessageAction.Delete -> Res.drawable.ic_delete to Res.string.chat_delete_on_phone
    MessageAction.Select -> Res.drawable.ic_check_circle to Res.string.chat_action_select
    MessageAction.Block -> Res.drawable.ic_block to Res.string.profile_block
}

@Composable
private fun MessageMenuPreview(component: MessageMenuComponent, dark: Boolean) {
    AppTheme(darkTheme = dark) {
        Surface(color = MaterialTheme.colorScheme.surface) {
            MessageMenu(component)
        }
    }
}

private val PreviewBubble = MessageMenuComponent.Bubble(Body.Text("Battery at 40%. I stay near the tent."), "14:05", mine = false)

@Preview
@Composable
private fun MessageMenuLightPreview() = MessageMenuPreview(PreviewMessageMenuComponent(PreviewBubble, mine = emptySet()), dark = false)

@Preview
@Composable
private fun MessageMenuDarkPreview() = MessageMenuPreview(PreviewMessageMenuComponent(PreviewBubble, mine = emptySet()), dark = true)

@Preview
@Composable
private fun MessageMenuReactedPreview() =
    MessageMenuPreview(PreviewMessageMenuComponent(PreviewBubble, mine = setOf(QuickReaction.FoldedHands)), dark = false)

@Preview
@Composable
private fun MessageMenuOwnPreview() = MessageMenuPreview(
    PreviewMessageMenuComponent(
        MessageMenuComponent.Bubble(Body.Text("Good. Meet at the north gate at 18:00"), "14:07", mine = true),
        mine = emptySet(),
    ),
    dark = true,
)
