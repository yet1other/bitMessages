package com.yet1other.bit.ui.screens.tab.chats.component

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxDefaults
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yet1other.bit.domain.chat.ChatKind
import com.yet1other.bit.feature.tab.chats.ChatsComponent
import com.yet1other.bit.resources.AppTokens
import com.yet1other.bit.resources.Res
import com.yet1other.bit.resources.chat_body_needs_update
import com.yet1other.bit.resources.chat_empty
import com.yet1other.bit.resources.chat_typing
import com.yet1other.bit.resources.home_preview_draft
import com.yet1other.bit.resources.home_preview_reaction
import com.yet1other.bit.resources.home_preview_sender
import com.yet1other.bit.resources.home_preview_voice
import com.yet1other.bit.resources.home_row_group
import com.yet1other.bit.resources.home_row_hops
import com.yet1other.bit.resources.home_row_muted
import com.yet1other.bit.resources.home_row_pinned
import com.yet1other.bit.resources.home_row_unread
import com.yet1other.bit.resources.home_status_failed
import com.yet1other.bit.resources.ic_block
import com.yet1other.bit.resources.ic_check
import com.yet1other.bit.resources.ic_done_all
import com.yet1other.bit.resources.ic_error
import com.yet1other.bit.resources.ic_group
import com.yet1other.bit.resources.ic_notifications_off
import com.yet1other.bit.resources.ic_outbox
import com.yet1other.bit.resources.ic_push_pin
import com.yet1other.bit.resources.ic_radar
import com.yet1other.bit.resources.ic_status_sending
import com.yet1other.bit.resources.ic_verified
import com.yet1other.bit.resources.profile_trust_blocked
import com.yet1other.bit.resources.reach_nearby
import com.yet1other.bit.resources.reach_not_nearby
import com.yet1other.bit.resources.saved_only_here
import com.yet1other.bit.resources.saved_title
import com.yet1other.bit.resources.status_delivered
import com.yet1other.bit.resources.status_queued
import com.yet1other.bit.resources.status_sending
import com.yet1other.bit.resources.status_sent
import com.yet1other.bit.resources.you_prefix
import com.yet1other.bit.ui.common.AvatarBadge
import com.yet1other.bit.ui.common.AvatarSize
import com.yet1other.bit.ui.common.PeerAvatar
import com.yet1other.bit.ui.common.PeerNameLine
import com.yet1other.bit.ui.common.SavedAvatar
import com.yet1other.bit.ui.common.fileText
import com.yet1other.bit.ui.common.isLargeText
import com.yet1other.bit.ui.common.peerNameSpoken
import com.yet1other.bit.ui.common.photoText
import com.yet1other.bit.ui.common.rememberAppMotion
import com.yet1other.bit.ui.screens.tab.main.dateText
import com.yet1other.bit.ui.screens.tab.main.weekdayText
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** Rows fade in and out and move to their new place; with reduce motion they only fade. */
@Composable
internal fun LazyItemScope.rowAnimation(): Modifier {
    val motion = rememberAppMotion()
    return Modifier.animateItem(
        fadeInSpec = motion.fastEffects(),
        placementSpec = if (motion.reduceMotion) null else motion.defaultSpatial(),
        fadeOutSpec = motion.fastEffects(),
    )
}

/** One swipe of a row: what shows under it while it moves, and what it does once it passes the threshold. */
internal class SwipeAction(
    val icon: DrawableResource,
    val label: String,
    val onSwipe: () -> Unit,
)

/**
 * A chat row of Home and of the Archived page (design C2): the 40 dp avatar with the radar badge while the chat is
 * reachable, the name with the group and muted icons, the pin of a pinned chat before the time, then the own message
 * status, the preview and the unread badge; of a blocked peer "Blocked" in place of the preview. 72 dp min; at large text sizes the time wraps under a long name and the
 * preview takes two lines.
 *
 * The row is one stop for screen readers: its label is the whole row ("Sam K., muted. Nearby. You: text,
 * delivered. 14:20. 2 unread"); [customActions] carry Pin, Archive, Mute and Delete. [swipeRight] and [swipeLeft]
 * are the swipes the Model allows; the row follows the finger, runs the action past the threshold and springs back
 * (jumps back with reduce motion). [checked] is the selection-mode check; [highlighted] marks the chat open in the
 * other pane, and its row shows the last message, not the draft.
 */
@Composable
internal fun ChatRow(
    row: ChatsComponent.Row,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    selectionMode: Boolean = false,
    checked: Boolean = false,
    highlighted: Boolean = false,
    swipeRight: SwipeAction? = null,
    swipeLeft: SwipeAction? = null,
    customActions: List<CustomAccessibilityAction> = emptyList(),
) {
    val colors = MaterialTheme.colorScheme
    val background = if (checked || highlighted) colors.secondaryContainer else colors.surface
    val body: @Composable () -> Unit = {
        ChatRowBody(
            // What stands in the open composer is not a draft yet.
            row = if (highlighted) row.copy(draft = null) else row,
            background = background,
            onClick = onClick,
            onClickLabel = onClickLabel,
            onLongClick = onLongClick,
            onLongClickLabel = onLongClickLabel,
            selectionMode = selectionMode,
            checked = checked,
            showUnread = !highlighted,
            customActions = customActions,
        )
    }
    if (swipeRight == null && swipeLeft == null) {
        Box(modifier) { body() }
        return
    }

    // Not rememberSwipeToDismissBoxState(): it is saveable, and a LazyColumn keeps saved state per row key. A row that
    // leaves the list while reset() still animates would come back swiped and run its action again, so an archived
    // chat that a new message brings back would archive itself (PR #28 review, point 1). A row always starts settled.
    val threshold = SwipeToDismissBoxDefaults.positionalThreshold
    val state = remember { SwipeToDismissBoxState(SwipeToDismissBoxValue.Settled, threshold) }
    val reduceMotion by rememberUpdatedState(rememberAppMotion().reduceMotion)
    val right by rememberUpdatedState(swipeRight)
    val left by rememberUpdatedState(swipeLeft)
    LaunchedEffect(state) {
        snapshotFlow { state.settledValue }.collect { value ->
            when (value) {
                SwipeToDismissBoxValue.StartToEnd -> right?.onSwipe?.invoke()
                SwipeToDismissBoxValue.EndToStart -> left?.onSwipe?.invoke()
                SwipeToDismissBoxValue.Settled -> return@collect
            }
            if (reduceMotion) state.snapTo(SwipeToDismissBoxValue.Settled) else state.reset()
        }
    }
    val direction by remember(state) { derivedStateOf { state.dismissDirection } }

    SwipeToDismissBox(
        state = state,
        backgroundContent = {
            val action = when (direction) {
                SwipeToDismissBoxValue.StartToEnd -> right
                SwipeToDismissBoxValue.EndToStart -> left
                SwipeToDismissBoxValue.Settled -> null
            }
            if (action != null) {
                SwipeBackground(action, alignEnd = direction == SwipeToDismissBoxValue.EndToStart)
            }
        },
        modifier = modifier,
        enableDismissFromStartToEnd = swipeRight != null,
        enableDismissFromEndToStart = swipeLeft != null,
        gesturesEnabled = !selectionMode,
    ) {
        body()
    }
}

@Composable
private fun SwipeBackground(action: SwipeAction, alignEnd: Boolean) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.secondaryContainer)
            .padding(horizontal = AppTokens.Spacing.space300)
            .clearAndSetSemantics { },
        horizontalArrangement = Arrangement.spacedBy(
            AppTokens.Spacing.space100,
            if (alignEnd) Alignment.End else Alignment.Start,
        ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(action.icon),
            contentDescription = null,
            tint = colors.onSecondaryContainer,
            modifier = Modifier.size(AppTokens.Size.icon),
        )
        Text(action.label, style = MaterialTheme.typography.labelLarge, color = colors.onSecondaryContainer)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatRowBody(
    row: ChatsComponent.Row,
    background: Color,
    onClick: () -> Unit,
    onClickLabel: String?,
    onLongClick: (() -> Unit)?,
    onLongClickLabel: String?,
    selectionMode: Boolean,
    checked: Boolean,
    showUnread: Boolean,
    customActions: List<CustomAccessibilityAction>,
) {
    val colors = MaterialTheme.colorScheme
    val label = chatRowLabel(row, showUnread)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(background)
            .combinedClickable(
                onClickLabel = onClickLabel,
                role = Role.Button,
                onLongClickLabel = onLongClickLabel,
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .semantics {
                contentDescription = label
                if (customActions.isNotEmpty()) this.customActions = customActions
                if (selectionMode) selected = checked
            }
            .heightIn(min = AppTokens.Spacing.space900)
            .padding(horizontal = AppTokens.Spacing.space200, vertical = AppTokens.Spacing.space100),
        horizontalArrangement = Arrangement.spacedBy(AppTokens.Spacing.space200),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (row.kind == ChatKind.Saved) {
            SavedAvatar(size = AvatarSize.Medium)
        } else {
            val radar = painterResource(Res.drawable.ic_radar)
            PeerAvatar(
                avatar = row.avatar,
                initial = row.initials,
                colorIndex = row.colorIndex,
                size = AvatarSize.Medium,
                selected = checked,
                modifier = if (row.blocked && !checked) Modifier.alpha(AppTokens.Opacity.disabledContent) else Modifier,
                badge = if (row.reach.isOnMesh() && !checked) {
                    { AvatarBadge(icon = radar, ringColor = background) }
                } else {
                    null
                },
            )
        }
        Column(
            modifier = Modifier.weight(1f).clearAndSetSemantics { },
            verticalArrangement = Arrangement.spacedBy(AppTokens.Spacing.space25),
        ) {
            NameLine(row)
            PreviewLine(row, showUnread)
        }
    }
}

/** Internal for its test: the row reads as one label, so its texts are not in the semantics. */
@Composable
internal fun NameLine(row: ChatsComponent.Row) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val unread = row.unread > 0
    val name: @Composable (Modifier) -> Unit = { modifier ->
        val style = if (unread) type.titleMediumEmphasized else type.titleMedium
        val maxLines = if (isLargeText) 2 else 1
        val peer = row.peer
        if (peer != null) {
            PeerNameLine(peer, style, modifier, color = colors.onSurface, maxLines = maxLines, codeAlone = true)
        } else {
            Text(
                text = row.title(),
                style = style,
                color = colors.onSurface,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
                modifier = modifier,
            )
        }
    }
    val icons: @Composable () -> Unit = {
        if (row.verified) RowIcon(Res.drawable.ic_verified)
        if (row.kind == ChatKind.Group) RowIcon(Res.drawable.ic_group)
        if (row.muted) RowIcon(Res.drawable.ic_notifications_off)
    }
    val time: @Composable () -> Unit = {
        if (row.pinned) RowIcon(Res.drawable.ic_push_pin, size = AppTokens.Size.iconSmall)
        Text(
            text = row.time.text(),
            style = if (unread) type.labelMediumEmphasized else type.labelMedium,
            color = if (unread) colors.onSurface else colors.onSurfaceVariant,
            maxLines = 1,
        )
    }
    if (isLargeText) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(AppTokens.Spacing.space75)) {
            name(Modifier)
            icons()
            time()
        }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(AppTokens.Spacing.space75),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                name(Modifier.weight(1f, fill = false))
                icons()
            }
            Row(
                modifier = Modifier.padding(start = AppTokens.Spacing.space100),
                horizontalArrangement = Arrangement.spacedBy(AppTokens.Spacing.space50),
                verticalAlignment = Alignment.CenterVertically,
            ) { time() }
        }
    }
}

/** Internal for its test, as [NameLine]. */
@Composable
internal fun PreviewLine(row: ChatsComponent.Row, showUnread: Boolean) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val unread = row.unread > 0
    Row(
        horizontalArrangement = Arrangement.spacedBy(AppTokens.Spacing.space75),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val preview = row.preview
        val status = (preview as? ChatsComponent.Preview.Message)?.takeIf { it.mine && !row.typing && row.draft == null && !row.blocked }?.status
        if (row.blocked) RowIcon(Res.drawable.ic_block)
        if (status != null) {
            val failed = status == ChatsComponent.Status.Failed
            RowIcon(status.icon, tint = if (failed) colors.error else colors.onSurfaceVariant)
        }
        Text(
            text = when {
                row.blocked -> AnnotatedString(stringResource(Res.string.profile_trust_blocked))
                row.typing -> AnnotatedString(stringResource(Res.string.chat_typing))
                row.draft != null -> draftText(row.draft.orEmpty(), colors.error)
                else -> AnnotatedString(previewText(preview))
            },
            style = if (unread) type.bodyMediumEmphasized else type.bodyMedium,
            color = when {
                row.typing -> colors.primary
                unread -> colors.onSurface
                else -> colors.onSurfaceVariant
            },
            maxLines = if (isLargeText) 2 else 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (showUnread && unread) UnreadBadge(row.unread, row.muted)
    }
}

/** The unread count: tertiary, or neutral when the chat is muted (and on the Archived row). */
@Composable
internal fun UnreadBadge(count: Int, muted: Boolean) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .heightIn(min = 20.dp)
            .widthIn(min = 20.dp)
            .clip(CircleShape)
            .background(if (muted) colors.surfaceContainerHighest else colors.tertiary)
            .padding(horizontal = AppTokens.Spacing.space75),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.labelSmallEmphasized,
            color = if (muted) colors.onSurfaceVariant else colors.onTertiary,
            maxLines = 1,
        )
    }
}

@Composable
private fun RowIcon(
    icon: DrawableResource,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    size: Dp = AppTokens.Size.iconMedium,
) {
    Icon(
        painter = painterResource(icon),
        contentDescription = null,
        tint = tint,
        modifier = Modifier.size(size),
    )
}

/** The own message status. Read and Delivered share done_all; Queued is the outbox icon (design). */
private val ChatsComponent.Status.icon: DrawableResource
    get() = when (this) {
        ChatsComponent.Status.Queued -> Res.drawable.ic_outbox
        ChatsComponent.Status.Sending -> Res.drawable.ic_status_sending
        ChatsComponent.Status.Sent -> Res.drawable.ic_check
        ChatsComponent.Status.Delivered, ChatsComponent.Status.Read -> Res.drawable.ic_done_all
        ChatsComponent.Status.Failed -> Res.drawable.ic_error
    }

/** Rows do not announce Read: it reads as delivered (A11y-labels). */
@Composable
private fun ChatsComponent.Status.label(): String = stringResource(
    when (this) {
        ChatsComponent.Status.Queued -> Res.string.status_queued
        ChatsComponent.Status.Sending -> Res.string.status_sending
        ChatsComponent.Status.Sent -> Res.string.status_sent
        ChatsComponent.Status.Delivered, ChatsComponent.Status.Read -> Res.string.status_delivered
        ChatsComponent.Status.Failed -> Res.string.home_status_failed
    },
)

/** The preview line as drawn: "Ana: text" in groups, the reaction line, or "No messages yet". */
@Composable
private fun previewText(preview: ChatsComponent.Preview?): String = when (preview) {
    null -> stringResource(Res.string.chat_empty)
    is ChatsComponent.Preview.Message -> {
        val sender = preview.sender
        val text = when {
            preview.needsUpdate -> stringResource(Res.string.chat_body_needs_update)
            preview.photo -> photoText(preview.text)
            preview.file != null -> fileText(preview.file!!, preview.text)
            else -> preview.voice?.let { stringResource(Res.string.home_preview_voice, it) } ?: preview.text
        }
        if (sender != null) stringResource(Res.string.home_preview_sender, sender, text) else text
    }
    is ChatsComponent.Preview.Reaction ->
        stringResource(Res.string.home_preview_reaction, preview.reactor, preview.emoji, preview.quote)
}

/** "Draft: text", the word in [wordColor]. The text is isolated, so one in the other direction does not move the word. */
@Composable
private fun draftText(draft: String, wordColor: Color): AnnotatedString {
    val word = stringResource(Res.string.home_preview_draft)
    return buildAnnotatedString {
        withStyle(SpanStyle(color = wordColor)) { append(word) }
        append(" \u2068$draft\u2069")
    }
}

/** "14:32", "Mon" or "Mar 3". */
@Composable
internal fun ChatsComponent.Time.text(): String = when (this) {
    is ChatsComponent.Time.Today -> clock
    is ChatsComponent.Time.ThisWeek -> weekdayText(day)
    is ChatsComponent.Time.Earlier -> dateText(date)
}

@Composable
internal fun ChatsComponent.Reach.text(): String = when (this) {
    ChatsComponent.Reach.Nearby -> stringResource(Res.string.reach_nearby)
    is ChatsComponent.Reach.ViaHops -> pluralStringResource(Res.plurals.home_row_hops, hops, hops)
    ChatsComponent.Reach.OutOfRange -> stringResource(Res.string.reach_not_nearby)
    ChatsComponent.Reach.OnThisPhone -> stringResource(Res.string.saved_only_here)
}

/** The radar badge: the peer is reachable over the mesh. Saved messages never is. */
private fun ChatsComponent.Reach.isOnMesh(): Boolean =
    this != ChatsComponent.Reach.OutOfRange && this != ChatsComponent.Reach.OnThisPhone

/** Saved messages has no peer name: the row shows the localized "Saved messages". */
@Composable
private fun ChatsComponent.Row.title(): String =
    if (kind == ChatKind.Saved) stringResource(Res.string.saved_title) else name

/** "Sam K., fingerprint starts 7C41, pinned, muted. Nearby. You: text, delivered. 14:20. 2 unread". */
@Composable
private fun chatRowLabel(row: ChatsComponent.Row, showUnread: Boolean): String {
    val name = buildList {
        add(row.peer?.takeIf { it.nickname != null }?.let { peerNameSpoken(it, row.verified) } ?: row.title())
        if (row.kind == ChatKind.Group) add(stringResource(Res.string.home_row_group))
        if (row.pinned) add(stringResource(Res.string.home_row_pinned))
        if (row.muted) add(stringResource(Res.string.home_row_muted))
    }.joinToString(", ")
    val preview = row.preview
    val message = when {
        row.blocked -> stringResource(Res.string.profile_trust_blocked)
        row.typing -> stringResource(Res.string.chat_typing)
        row.draft != null -> draftText(row.draft.orEmpty(), Color.Unspecified).text
        preview is ChatsComponent.Preview.Message && preview.mine -> {
            val text = stringResource(Res.string.you_prefix, previewText(preview))
            val status = preview.status?.label()
            if (status != null) "$text, $status" else text
        }
        else -> previewText(preview)
    }
    val parts = buildList {
        add(name)
        if (!row.blocked) add(row.reach.text())
        add(message)
        add(row.time.text())
        if (showUnread && row.unread > 0) add(pluralStringResource(Res.plurals.home_row_unread, row.unread, row.unread))
    }
    return parts.joinToString(". ")
}
