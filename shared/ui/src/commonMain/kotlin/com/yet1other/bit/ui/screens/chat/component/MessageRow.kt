package com.yet1other.bit.ui.screens.chat.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.feature.chat.ChatComponent.Arrival
import com.yet1other.bit.feature.chat.ChatComponent.Author
import com.yet1other.bit.feature.chat.ChatComponent.Body
import com.yet1other.bit.feature.chat.ChatComponent.FileTap
import com.yet1other.bit.feature.chat.ChatComponent.Item
import com.yet1other.bit.feature.chat.ChatComponent.Note
import com.yet1other.bit.feature.chat.ChatComponent.Quote
import com.yet1other.bit.feature.chat.ChatComponent.Reactions
import com.yet1other.bit.resources.*
import com.yet1other.bit.resources.chat_reaction_both_shown
import com.yet1other.bit.resources.chat_reaction_mine_shown
import com.yet1other.bit.resources.chat_reaction_peer_shown
import com.yet1other.bit.resources.saved_forwarded_from
import com.yet1other.bit.ui.common.AvatarSize
import com.yet1other.bit.ui.common.PeerAvatar
import com.yet1other.bit.ui.common.PeerNameLine
import com.yet1other.bit.ui.common.ReactionChipItem
import com.yet1other.bit.ui.common.ReactionChipRow
import com.yet1other.bit.ui.common.ReactionOverflowChip
import com.yet1other.bit.ui.common.ReplySwipe
import com.yet1other.bit.ui.common.ReplySwipeIcon
import com.yet1other.bit.ui.common.fileSpoken
import com.yet1other.bit.ui.common.focusRing
import com.yet1other.bit.ui.common.peerNameSpoken
import com.yet1other.bit.ui.common.rememberAppMotion
import com.yet1other.bit.ui.common.rememberReplySwipe
import com.yet1other.bit.ui.common.replySwipe
import com.yet1other.bit.ui.common.swipedBy
import com.yet1other.bit.ui.screens.chat.photo.PhotoTiles
import com.yet1other.bit.ui.screens.chat.photo.showPhotosText
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/** Between an author's avatar and the bubbles. */
private val AvatarGap = 8.dp

/**
 * One message in the list: the quote it answers, the bubble, reaction chips overlapping the bubble's lower
 * edge, the note ("Queued in the Outbox") and "Send again". Aligned to its side with 16 dp page margins; a
 * selected message gets a full-width primary 12 % band. A swipe to the left replies when [canReply]
 * ([ReplySwipe]). As in Telegram for Android, a tap anywhere on the bubble
 * opens the message menu ([onClick] gets the bubble's coordinates and the touch point in them, so the menu can sit
 * next to the bubble, or at the touch on a long one; no point for a keyboard or screen-reader click) and a long
 * press selects the message (a tick). While selecting, both toggle the message.
 *
 * A message of one to three big emoji is different, as in Telegram: a tap on an emoji plays its animation once
 * ([EmojiPlayback]; nothing happens when it has none), so a long press opens the menu, which has Select. A tap on the
 * time still opens the menu. Screen readers keep "Message actions" as the click, and get Select and one action per
 * emoji that can be played.
 *
 * A file that can be downloaded or opened ([Body.File.tap]) is the same too: a tap on its name does that ([onFileClick]), one on the caption
 * or the time opens the menu, as a long press does.
 *
 * Covered photos ([Body.Photos.covered]) are the same: a tap shows them ([onPhotoClick]), a long press opens the menu.
 *
 * Where several people write, their name and code stand above the first bubble of a run ([Item.Message.author]); a tap on
 * them opens the author's menu ([onAuthorClick], [authorMenu]). Their avatar stands beside the last bubble of the run
 * ([endsRun]) and opens the same menu; screen readers have the name for that. Without selection ([canSelect]) a long press opens the
 * message menu, as a tap does.
 *
 * Screen readers get the bubble as one element ("Sam: Are you still at the camp? 14:02.") with "Message
 * actions" as the click action, Select as the long-press action and Reply as a custom action; the quote, chips
 * and Send again are their own buttons.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MessageRow(
    message: Item.Message,
    peerName: String,
    canReply: Boolean,
    selecting: Boolean,
    onClick: (LayoutCoordinates?, Offset?) -> Unit,
    onLongPress: () -> Unit,
    onReply: () -> Unit,
    onQuoteClick: () -> Unit,
    /** Null: reactions are only shown, "+N" too. */
    onReactionClick: ((String) -> Unit)?,
    onMoreReactionsClick: () -> Unit,
    onSendAgainClick: () -> Unit,
    modifier: Modifier = Modifier,
    searchQuery: String? = null,
    canSelect: Boolean = true,
    /** No bubble of the same run follows. */
    endsRun: Boolean = true,
    onAuthorClick: () -> Unit = {},
    authorMenu: (@Composable () -> Unit)? = null,
    /** A long press on a link in the text; [linkMenu] opens at the touch. */
    onLinkLongPress: (MessageLink) -> Unit = {},
    linkMenu: (@Composable () -> Unit)? = null,
    /** The play circle of a voice message. */
    onVoiceClick: () -> Unit = {},
    /** A tap on one of the photos ([Body.Photos]). */
    onPhotoClick: (MessageKey) -> Unit = {},
    /** A tap on a file with a [Body.File.tap]. */
    onFileClick: () -> Unit = {},
    /** Cancel under a file on its way. */
    onFileCancelClick: () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    val swipe = rememberReplySwipe(onReply)
    val coordinates = remember { CoordinatesHolder() }
    val swipeEnabled = canReply && !selecting

    val label = messageLabel(message, message.author?.let { peerNameSpoken(it.name, it.verified) } ?: peerName)
    val actionsLabel = stringResource(Res.string.chat_message_actions)
    val selectLabel = stringResource(Res.string.chat_action_select)
    val replyLabel = stringResource(Res.string.chat_action_reply)
    val voice = message.body as? Body.Voice
    val voiceLabel = voice?.let { stringResource(if (it.playing) Res.string.chat_voice_pause else Res.string.chat_voice_play) }
    // Screen readers can't reach the links inside the bubble's text, so each one has its actions on the bubble.
    val uriHandler = LocalUriHandler.current
    val links = rememberMessageLinks(message.body)
    val linkLabels = links?.found.orEmpty().map { stringResource(Res.string.chat_action_open_link, it.text) }
    val linkMenuLabels = links?.found.orEmpty().map { stringResource(Res.string.chat_action_link_menu, it.text) }
    val activeLinks by rememberUpdatedState(links.takeUnless { selecting })
    val currentOnLinkLongPress by rememberUpdatedState(onLinkLongPress)
    val playback = rememberEmojiPlayback((message.body as? Body.Text)?.bigEmoji.orEmpty())
    // A tap on big emoji plays them, and a chat without selection has nothing else for a long press: both open the menu.
    // So does one on a photo.
    val album = message.body as? Body.Photos
    // A tap shows a covered one, and opens one that is here in full size.
    val tappable = album?.photos.orEmpty().filter { album?.covered == true || it.arrival == null }
    val tiles = remember(tappable.isNotEmpty()) { if (tappable.isNotEmpty()) PhotoTiles() else null }
    val file = message.body as? Body.File
    val fileTap = file?.tap
    val filePlace = remember(fileTap != null) { if (fileTap != null) CoordinatesHolder() else null }
    val fileLabel = fileTap?.let { stringResource(if (it == FileTap.Download) Res.string.file_download else Res.string.file_open) }
    val fileProgress = file?.let { fileProgressText(it, message.mine) }
    val longPressOpensMenu = playback != null || tiles != null || filePlace != null || !canSelect
    val photoActions = when {
        album == null -> emptyList()
        album.covered -> tappable.take(1).map { it.key to showPhotosText(album.photos.size) }
        album.photos.size == 1 -> tappable.map { it.key to stringResource(Res.string.chat_photo_open) }
        else -> tappable.map { it.key to stringResource(Res.string.chat_photo_open_of, album.photos.indexOf(it) + 1, album.photos.size) }
    }
    val playable = playback?.playableOnce().orEmpty()
    val playLabels = playable.map { stringResource(Res.string.chat_emoji_play, emojiName(playback!!.emoji[it])) }
    val interactions = remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    val highlight = rememberHighlightAlpha(message.highlighted, message.highlight)
    val shape = BubbleDefaults.shape(message.mine, message.joined)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(if (message.selected) Modifier.background(colors.primary.copy(alpha = 0.12f)) else Modifier)
            .replySwipe(swipe, swipeEnabled),
    ) {
        ReplySwipeIcon(swipe)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .swipedBy(swipe)
                .padding(horizontal = 16.dp)
                .padding(start = if (message.author != null) AvatarSize.Small + AvatarGap else 0.dp),
            horizontalAlignment = if (message.mine) Alignment.End else Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            message.author?.takeUnless { message.joined }?.let { author ->
                Box {
                    AuthorLine(author, onAuthorClick)
                    authorMenu?.invoke()
                }
            }
            message.quote?.let { QuoteBlock(it, peerName, onQuoteClick) }
            Box {
                MessageBubble(
                    body = message.body,
                    mine = message.mine,
                    time = message.time,
                    status = message.status,
                    joined = message.joined,
                    searchQuery = searchQuery,
                    links = links.takeUnless { selecting },
                    header = message.forwardedFrom?.let { stringResource(Res.string.saved_forwarded_from, it) },
                    playback = playback,
                    onVoiceClick = onVoiceClick,
                    edited = message.edited,
                    tiles = tiles,
                    fileWords = file?.let { fileStateText(it, message.mine, peerName) },
                    fileModifier = if (filePlace == null) Modifier else Modifier.onPlaced { filePlace.value = it },
                    modifier = Modifier
                        // onPlaced, not onGloballyPositioned: the menu only needs the node, and global position callbacks
                        // would run for every visible bubble on every scroll frame.
                        .onPlaced { coordinates.value = it }
                        // Notes where a touch lands, in the same coordinates, without taking it from the click below. A
                        // touch that turns into a scroll is forgotten, so a later keyboard or screen-reader click has none.
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position
                                coordinates.tap = down
                                val link = activeLinks?.at(coordinates.value, down)
                                if (link == null) {
                                    if (waitForUpOrCancellation(PointerEventPass.Initial) == null) coordinates.tap = null
                                    return@awaitEachGesture
                                }
                                // The link takes the touch from the bubble and has no long press of its own, so the bubble
                                // times it here and then takes the rest of the touch: the lift does not open the link.
                                var ended = false
                                withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                    waitForUpOrCancellation(PointerEventPass.Initial)
                                    ended = true
                                }
                                coordinates.tap = null
                                if (ended) return@awaitEachGesture
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                coordinates.link = down
                                currentOnLinkLongPress(link)
                                do {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    event.changes.forEach { it.consume() }
                                } while (event.changes.any { it.pressed })
                            }
                        }
                        .focusRing(focused, shape, colors.primary)
                        .focusRing(highlight > 0f, shape, colors.primary.copy(alpha = highlight), width = 2.dp)
                        .clip(shape)
                        .combinedClickable(
                            interactionSource = interactions,
                            indication = if (playback != null && !selecting) null else ripple(),
                            onClickLabel = if (selecting) null else actionsLabel,
                            onLongClickLabel = if (selecting) null else if (longPressOpensMenu) actionsLabel else selectLabel,
                            onLongClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                if (longPressOpensMenu && !selecting) onClick(coordinates.value, coordinates.tap) else onLongPress()
                                coordinates.tap = null
                            },
                            onClick = {
                                val tap = coordinates.tap
                                coordinates.tap = null
                                val photo = if (selecting) null else tiles?.at(coordinates.value, tap)?.takeIf { at -> tappable.any { it.key == at } }
                                if (photo != null) return@combinedClickable onPhotoClick(photo)
                                if (!selecting && filePlace?.reachesTo(coordinates.value, tap) == true) return@combinedClickable onFileClick()
                                val onMessage = selecting || playback == null || tap == null ||
                                    playback.onTap(playback.indexAt(coordinates.value, tap))
                                if (onMessage) onClick(coordinates.value, tap)
                            },
                        )
                        .semantics {
                            contentDescription = label
                            fileProgress?.let { stateDescription = it }
                            if (selecting) selected = message.selected
                            val actions = buildList {
                                if (swipeEnabled) add(CustomAccessibilityAction(replyLabel) { onReply(); true })
                                if (!selecting) {
                                    fileLabel?.let { add(CustomAccessibilityAction(it) { onFileClick(); true }) }
                                    voiceLabel?.let { add(CustomAccessibilityAction(it) { onVoiceClick(); true }) }
                                    if (longPressOpensMenu && canSelect) add(CustomAccessibilityAction(selectLabel) { onLongPress(); true })
                                    photoActions.forEach { (photo, words) -> add(CustomAccessibilityAction(words) { onPhotoClick(photo); true }) }
                                    if (playback != null) {
                                        playable.forEachIndexed { i, emoji ->
                                            add(CustomAccessibilityAction(playLabels[i]) { playback.play(emoji); true })
                                        }
                                    }
                                    links?.found.orEmpty().forEachIndexed { i, link ->
                                        add(CustomAccessibilityAction(linkLabels[i]) { uriHandler.open(link.url); true })
                                        add(CustomAccessibilityAction(linkMenuLabels[i]) { currentOnLinkLongPress(link); true })
                                    }
                                }
                            }
                            if (actions.isNotEmpty()) customActions = actions
                        },
                )
                linkMenu?.let { menu ->
                    Box(Modifier.absoluteOffset { IntOffset(coordinates.link.x.roundToInt(), coordinates.link.y.roundToInt()) }) { menu() }
                }
            }
            message.reactions?.let { reactions ->
                MessageReactions(
                    reactions = reactions,
                    peerName = peerName,
                    onReactionClick = onReactionClick,
                    onMoreClick = onMoreReactionsClick,
                    modifier = Modifier.overlapAbove(12.dp),
                )
            }
            message.note?.let { NoteLine(it, message.body, peerName) }
            if (file?.transfer?.cancellable == true) CancelButton(file, shown = !selecting, onClick = onFileCancelClick)
            if (message.sendAgain) {
                SendAgainButton(message.body, shown = !selecting, onClick = onSendAgainClick)
            }
        }
        message.author?.takeIf { endsRun }?.let { author ->
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .swipedBy(swipe)
                    .padding(start = 16.dp),
            ) {
                PeerAvatar(
                    author.avatar,
                    author.initial,
                    AvatarSize.Small,
                    Modifier.clearAndSetSemantics { }.clip(CircleShape).clickable(onClick = onAuthorClick),
                )
                // The name is above another bubble: the menu opens here.
                if (message.joined) authorMenu?.invoke()
            }
        }
    }
}

/** Lays the content out [amount] higher than its place, taking that much less height (CSS negative margin). */
private fun Modifier.overlapAbove(amount: Dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val shift = amount.roundToPx()
    layout(placeable.width, (placeable.height - shift).coerceAtLeast(0)) {
        placeable.place(0, -shift)
    }
}

/** The tapped quote's original: a 2 dp primary outline for 1 s that fades (instant on and off under reduce motion), again for each [time]. */
@Composable
private fun rememberHighlightAlpha(highlighted: Boolean, time: Int): Float {
    val motion = rememberAppMotion()
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(highlighted, time) {
        if (!highlighted) {
            alpha.snapTo(0f)
            return@LaunchedEffect
        }
        alpha.snapTo(1f)
        delay(HIGHLIGHT_MILLIS)
        if (motion.reduceMotion) alpha.snapTo(0f) else alpha.animateTo(0f, tween(300, easing = LinearEasing))
    }
    return alpha.value
}

private const val HIGHLIGHT_MILLIS = 1_000L

private class CoordinatesHolder {
    var value: LayoutCoordinates? = null

    /** The last touch on the bubble, until a click uses it. */
    var tap: Offset? = null

    /** The last long press on a link. */
    var link: Offset = Offset.Zero

    /** [tap] in [bubble] is on this part of it or above; false for a click without a place (a keyboard, a screen reader). */
    fun reachesTo(bubble: LayoutCoordinates?, tap: Offset?): Boolean {
        val part = value ?: return false
        if (bubble == null || tap == null || !bubble.isAttached || !part.isAttached) return false
        return tap.y <= bubble.localBoundingBoxOf(part, clipBounds = false).bottom
    }
}

/** "You: Yes, at the east side. 14:03. Read 14:04." with the status, note and reactions in words. */
@Composable
private fun messageLabel(message: Item.Message, peerName: String): String {
    val sender = if (message.mine) stringResource(Res.string.chat_you) else peerName
    val content = bodyLabel(message.body, message.mine, peerName)
    val main = stringResource(Res.string.chat_bubble_label, sender, content)
    val note = message.note
    val status = message.status?.takeIf { note !is Note.Read && note !is Note.Queued }?.let { statusText(it) }
    val noteText = note?.let { noteText(it, message.body, peerName) }
    val reactions = message.reactions?.let { reactions ->
        val names = reactions.chips.map { emojiName(it.emoji) }
        val more = if (reactions.more > 0) pluralStringResource(Res.plurals.common_reactions_more, reactions.more, reactions.more) else null
        stringResource(Res.string.chat_reactions_label, (names + listOfNotNull(more)).joinToString(", "))
    }
    val selected = if (message.selected) stringResource(Res.string.chat_selected_state) else null
    val forwarded = message.forwardedFrom?.let { stringResource(Res.string.saved_forwarded_from, it) }
    val edited = if (message.edited) stringResource(Res.string.chat_edited) else null
    return spokenLine(selected, forwarded, main, edited, message.time, status, noteText, reactions)
}

/** What a body says to a screen reader: the text, "File trail-map.pdf, 840 KB, Fast transfer", "3 photos. Water point". */
@Composable
internal fun bodyLabel(body: Body, mine: Boolean, peerName: String): String = when (body) {
    is Body.Text -> body.text
    is Body.File -> {
        val size = body.bytes?.let { bytesText(it) }
        val how = body.transport?.let { transportText(it) }
        val line = if (size != null && how != null) stringResource(Res.string.chat_meta_join, size, how) else size ?: how
        val label = line?.let { stringResource(if (body.photo) Res.string.chat_photo_label else Res.string.chat_file_label, body.name, it) }
            ?: fileSpoken(body.name, caption = "")
        spokenLine(label, fileStateText(body, mine, peerName), body.caption.ifEmpty { null })
    }
    is Body.Photos -> spokenLine(
        if (body.photos.size > 1) {
            pluralStringResource(Res.plurals.chat_photos, body.photos.size, body.photos.size)
        } else {
            stringResource(Res.string.chat_kind_photo)
        },
        if (body.covered) stringResource(Res.string.chat_photo_hidden) else photosArrivalText(body),
        body.caption.ifEmpty { null },
    )
    is Body.Voice -> spokenLine(
        stringResource(Res.string.chat_voice_label, body.duration),
        body.arrival?.let { arrivalText(it) }
            ?: if (!mine && !body.played) stringResource(Res.string.chat_voice_unplayed) else null,
    )
    Body.NeedsUpdate -> stringResource(Res.string.chat_body_needs_update)
}

/** "3 of 34 received" for one photo, "2 received" for an album, "Not enough space" for both; null when all of it is here. */
@Composable
private fun photosArrivalText(body: Body.Photos): String? {
    val here = body.photos.count { it.arrival == null }
    return when {
        here == body.photos.size -> null
        body.photos.any { it.arrival == Arrival.NoSpace } -> spokenLine(
            if (body.photos.size > 1) stringResource(Res.string.chat_photos_received, here) else null,
            stringResource(Res.string.chat_no_space),
        )
        body.photos.size == 1 -> body.photos[0].arrival?.let { arrivalText(it) }
        else -> stringResource(Res.string.chat_photos_received, here)
    }
}

@Composable
private fun noteText(note: Note, body: Body, peerName: String): String = when (note) {
    is Note.Read -> stringResource(Res.string.chat_note_read, note.time)
    is Note.Queued -> note.failsInHours?.let { stringResource(Res.string.chat_note_queued_fails, it) }
        ?: stringResource(Res.string.chat_note_queued)
    Note.WaitsForNearby -> stringResource(
        when {
            body is Body.File && body.photo -> Res.string.chat_note_waits_photo
            body is Body.File -> Res.string.chat_note_waits_file
            body is Body.Photos -> if (body.photos.size > 1) Res.string.chat_note_waits_photos else Res.string.chat_note_waits_photo
            else -> Res.string.chat_note_waits_message
        },
        peerName,
    )
    Note.Failed -> stringResource(Res.string.chat_note_failed)
    Note.TooOldToSendAgain -> stringResource(Res.string.chat_note_too_old)
    Note.NotSent -> stringResource(Res.string.live_not_sent)
    Note.Paused -> stringResource(Res.string.chat_note_paused, peerName)
}

/** The small line under a bubble; Failed in the error colour. Part of the bubble's label, so hidden here. */
@Composable
private fun NoteLine(note: Note, body: Body, peerName: String) {
    val error = note is Note.Failed || note is Note.TooOldToSendAgain || note is Note.NotSent
    val color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier.padding(horizontal = 4.dp).clearAndSetSemantics { },
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (error) {
            Icon(painterResource(Res.drawable.ic_error), contentDescription = null, tint = color, modifier = Modifier.size(ButtonDefaults.SmallIconSize))
        }
        Text(noteText(note, body, peerName), style = MaterialTheme.typography.labelMedium, color = color)
    }
}

/**
 * A small text button "Send again" (send icon) with a 48 dp touch area. Not [shown] while messages are selected: it keeps
 * its place then, so the list does not move, and a tap goes to the row.
 */
@Composable
private fun SendAgainButton(body: Body, shown: Boolean, onClick: () -> Unit) {
    val label = stringResource(Res.string.chat_send_again_label, bodySummary(body))
    TextButton(
        onClick = onClick,
        enabled = shown,
        contentPadding = ButtonDefaults.SmallContentPadding,
        modifier = Modifier
            .padding(start = 4.dp)
            .then(if (shown) Modifier.semantics { contentDescription = label } else Modifier.alpha(0f).clearAndSetSemantics { }),
    ) {
        Icon(painterResource(Res.drawable.ic_send), contentDescription = null, modifier = Modifier.size(ButtonDefaults.SmallIconSize))
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text(stringResource(Res.string.chat_send_again), modifier = Modifier.clearAndSetSemantics { })
    }
}

/** "Cancel" under a file on its way, as [SendAgainButton]. */
@Composable
private fun CancelButton(file: Body.File, shown: Boolean, onClick: () -> Unit) {
    val label = stringResource(Res.string.file_cancel_label, file.name)
    TextButton(
        onClick = onClick,
        enabled = shown,
        contentPadding = ButtonDefaults.SmallContentPadding,
        modifier = Modifier
            .padding(start = 4.dp)
            .then(if (shown) Modifier.semantics { contentDescription = label } else Modifier.alpha(0f).clearAndSetSemantics { }),
    ) {
        Icon(painterResource(Res.drawable.ic_close), contentDescription = null, modifier = Modifier.size(ButtonDefaults.SmallIconSize))
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text(stringResource(Res.string.common_cancel), modifier = Modifier.clearAndSetSemantics { })
    }
}

/**
 * Who wrote the messages under it, where several people write: a 48 dp high button with the name, its code and the
 * verified icon. The avatar is beside the last bubble. Read as "Alex, fingerprint starts B71C" with "Open options".
 */
@Composable
private fun AuthorLine(author: Author, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val interactions = remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    val shape = RoundedCornerShape(AppTokens.Corner.small)
    val description = peerNameSpoken(author.name, author.verified)
    val options = stringResource(Res.string.live_nickname_options)
    Row(
        modifier = Modifier
            // The name lines up with the bubble; the 4 dp around it are touch area.
            .offset(x = (-4).dp)
            .heightIn(min = AppTokens.Size.touchTarget)
            .focusRing(focused, shape, colors.primary)
            .clip(shape)
            .clearAndSetSemantics {
                contentDescription = description
                role = Role.Button
                onClick(label = options) {
                    onClick()
                    true
                }
            }
            .clickable(interactionSource = interactions, indication = ripple(), onClick = onClick)
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PeerNameLine(author.name, MaterialTheme.typography.titleSmall, Modifier.weight(1f, fill = false), color = colors.onSurface)
        if (author.verified) {
            Icon(
                painterResource(Res.drawable.ic_verified_filled),
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(AppTokens.Size.iconMedium),
            )
        }
    }
}

/** Who wrote the quoted message, as said: the author of a forwarded copy, you, the author where several write, or the peer. */
@Composable
internal fun Quote.who(peerName: String): String =
    from ?: if (mine) stringResource(Res.string.chat_you) else author?.let { peerNameSpoken(it) } ?: peerName

/** [Quote.who] as drawn: a person is the name with its code, after their avatar where several people write. */
@Composable
internal fun QuoteWho(quote: Quote, peerName: String, color: Color) {
    val style = MaterialTheme.typography.titleSmall
    val author = quote.author.takeIf { quote.from == null && !quote.mine }
    if (author != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            quote.avatar?.let { PeerAvatar(it, author.initial, QuoteAvatarSize) }
            PeerNameLine(author, style, Modifier.weight(1f, fill = false), color = color)
        }
    } else {
        Text(quote.who(peerName), style = style, color = color, maxLines = 1)
    }
}

/** As high as the line of the name. */
private val QuoteAvatarSize = 20.dp

/**
 * The quote above a reply: reply icon, who and one line of the original on surface-container-highest,
 * 48 dp minimum height. A tap shows the original ([onClick]); the list scrolls to it.
 */
@Composable
internal fun QuoteBlock(quote: Quote, peerName: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    if (!quote.isHere) return MissingQuote(modifier)
    val colors = MaterialTheme.colorScheme
    val who = quote.who(peerName)
    val text = bodySummary(quote.body)
    val label = stringResource(Res.string.chat_quote_label, who, text)
    val interactions = remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    val shape = RoundedCornerShape(AppTokens.Corner.medium)
    Row(
        modifier = modifier
            .widthIn(max = BubbleDefaults.MaxWidth)
            .heightIn(min = AppTokens.Size.touchTarget)
            .focusRing(focused, shape, colors.primary)
            .clip(shape)
            .background(colors.surfaceContainerHighest)
            .clickable(
                interactionSource = interactions,
                indication = ripple(),
                onClickLabel = stringResource(Res.string.chat_show_original),
                role = Role.Button,
                onClick = onClick,
            )
            .clearAndSetSemantics {
                contentDescription = label
            }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(Res.drawable.ic_reply),
            contentDescription = null,
            tint = colors.onSurface,
            modifier = Modifier.size(AppTokens.Size.iconMedium),
        )
        Column(Modifier.weight(1f, fill = false)) {
            QuoteWho(quote, peerName, colors.onSurface)
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** In place of a quote whose original is not on this phone; there is nothing to go to. */
@Composable
private fun MissingQuote(modifier: Modifier) {
    Text(
        stringResource(Res.string.chat_quote_missing),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
            .widthIn(max = BubbleDefaults.MaxWidth)
            .clip(RoundedCornerShape(AppTokens.Corner.medium))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

/**
 * Reaction chips under a bubble: up to 5, else 4 and "+N" ([Reactions.more], opens who reacted). Each chip
 * is a button labelled as the design says ("Sam reacted thumbs up. Double tap to add the same"), and only text where [onReactionClick] is null.
 */
@Composable
internal fun MessageReactions(
    reactions: Reactions,
    peerName: String,
    onReactionClick: ((String) -> Unit)?,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val items = reactions.chips.map { chip ->
        val name = emojiName(chip.emoji)
        val description = when {
            onReactionClick == null && chip.mine && chip.count > 1 -> stringResource(Res.string.chat_reaction_both_shown, peerName, name)
            onReactionClick == null && chip.mine -> stringResource(Res.string.chat_reaction_mine_shown, name)
            onReactionClick == null -> stringResource(Res.string.chat_reaction_peer_shown, peerName, name)
            chip.mine && chip.count > 1 -> stringResource(Res.string.chat_reaction_both, peerName, name)
            chip.mine && chip.pending -> stringResource(Res.string.chat_reaction_mine_pending, name)
            chip.mine -> stringResource(Res.string.chat_reaction_mine, name)
            else -> stringResource(Res.string.chat_reaction_peer, peerName, name)
        }
        ReactionChipItem(
            key = chip.emoji,
            emoji = chip.emoji,
            count = chip.count,
            selected = chip.mine,
            contentDescription = description,
            pending = chip.pending,
        )
    }
    Row(
        modifier = modifier.padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ReactionChipRow(
            items = items,
            onChipClick = onReactionClick?.let { click -> { click(it.emoji) } },
            onOverflowClick = onMoreClick,
            maxChips = Int.MAX_VALUE,
        )
        if (reactions.more > 0) ReactionOverflowChip(reactions.more, onClick = onMoreClick.takeIf { onReactionClick != null })
    }
}
