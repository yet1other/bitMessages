package com.yet1other.bit.ui.screens.chat.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.feature.chat.ChatComponent.Body
import com.yet1other.bit.feature.chat.ChatComponent.Composer
import com.yet1other.bit.feature.chat.ChatComponent.Counter
import com.yet1other.bit.feature.chat.ChatComponent.Editing
import com.yet1other.bit.feature.chat.ChatComponent.Quote
import com.yet1other.bit.feature.chat.ChatComponent.Voice
import com.yet1other.bit.resources.*
import com.yet1other.bit.resources.saved_composer_hint
import com.yet1other.bit.ui.common.CircleIconButton
import com.yet1other.bit.ui.common.CircleIconButtonStyle
import com.yet1other.bit.ui.common.FloatingBarDefaults
import com.yet1other.bit.ui.common.FloatingComposerBar
import com.yet1other.bit.ui.common.FloatingComposerField
import com.yet1other.bit.ui.common.FloatingComposerSurface
import com.yet1other.bit.ui.common.TextBesideButton
import com.yet1other.bit.ui.common.rememberAppMotion
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The floating composer: Attach (when [Composer.canAttach]), the field (reply preview above the text, byte
 * counter below it), and Send while there is text, else the mic. Placeholder "Message (goes to Outbox)" while
 * the peer is out of range. [micModifier] goes on the mic when voice is available: the hold gesture
 * (VoiceRecorder.kt) starts there and takes every touch; [onMicClick] is the mic's click for screen readers and
 * keyboards (hands free). With a hardware keyboard, Ctrl+Enter (Cmd+Enter on an iPhone) sends when Send
 * could; a plain Enter stays a new line, as on the phone.
 *
 * With [Composer.editing] the field has the text of a message: a strip above it names the message, a check mark takes
 * Send's place, and the keyboard opens once with the cursor at the end.
 *
 * [words] name whom the text is for. With nobody in the Live area a line above the text says so ([Composer.nobodyNear]);
 * the field stays on. A chat that takes no voice ([Voice.None]) shows Send at all times.
 *
 * The emoji button at the field's end opens the emoji section ([emojiOpen]) in the keyboard's place; it then shows a
 * keyboard icon that brings the keyboard back. Opening the section takes focus from the field, so a tap on the field
 * focuses it again and [onFocused] closes the section. The attach button does the same for its section ([attachOpen]). [windowInsets] are the bar's (no bottom inset while the
 * section is open, since the section pads for the navigation bar).
 */
@Composable
internal fun ChatComposer(
    composer: Composer,
    words: ComposerWords,
    peerName: String,
    onTextChange: (text: String, edited: MessageKey?) -> Unit,
    onSendClick: () -> Unit,
    onAttachClick: () -> Unit,
    onMicClick: () -> Unit,
    onReplyCancel: () -> Unit,
    onEditCancel: () -> Unit,
    onEditedClick: () -> Unit,
    modifier: Modifier = Modifier,
    micModifier: Modifier = Modifier,
    emojiOpen: Boolean = false,
    attachOpen: Boolean = false,
    onEmojiClick: () -> Unit = {},
    onFocused: () -> Unit = {},
    onCursorChange: (start: Int, end: Int, edited: MessageKey?) -> Unit = { _, _, _ -> },
    windowInsets: WindowInsets = FloatingBarDefaults.bottomWindowInsets,
) {
    val reply = composer.reply
    val counter = composer.counter
    // The field owns its cursor; a text that came from elsewhere (the emoji section, Send) moves it along.
    // The text of an edit is another one: the cursor starts at its end, and at the draft's when that is back.
    val editing = composer.editing
    var typed by rememberSaveable(editing?.key?.value, stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(composer.text, TextRange(composer.text.length)))
    }
    val field = if (typed.text == composer.text) {
        typed
    } else {
        TextFieldValue(composer.text, TextRange(cursorAfter(typed.text, typed.selection.max, composer.text)))
    }
    SideEffect { if (typed != field) typed = field }
    LaunchedEffect(editing?.key, field.text, field.selection) { onCursorChange(field.selection.min, field.selection.max, editing?.key) }
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // Once per edit, not again after a rotation or with the emoji section open.
    var openedFor by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(editing?.key) {
        if (openedFor == editing?.key?.value) return@LaunchedEffect
        openedFor = editing?.key?.value
        if (editing != null) {
            focusRequester.requestFocus()
            keyboard?.show()
        }
    }
    // A section takes the keyboard's place, and the button that opened it brings the keyboard back.
    val toggle: (Boolean, () -> Unit) -> Unit = { open, onClick ->
        if (open) {
            onClick()
            focusRequester.requestFocus()
            keyboard?.show()
        } else {
            keyboard?.hide()
            focusManager.clearFocus()
            onClick()
        }
    }
    FloatingComposerBar(
        modifier = modifier,
        windowInsets = windowInsets,
        actions = {
            SendOrMic(
                button = when {
                    editing != null -> ComposerButton.Save
                    composer.text.isNotEmpty() || composer.voice == Voice.None -> ComposerButton.Send
                    else -> ComposerButton.Mic
                },
                canSend = composer.canSend,
                label = if (counter?.over == true && editing == null) stringResource(Res.string.chat_send_too_long) else words.send,
                voice = composer.voice,
                onSendClick = onSendClick,
                onMicClick = onMicClick,
                micModifier = micModifier,
            )
        },
        field = {
            FloatingComposerField(
                value = field,
                onValueChange = { next ->
                    val changed = next.text != typed.text
                    typed = next
                    if (changed) onTextChange(next.text, editing?.key)
                    onCursorChange(next.selection.min, next.selection.max, editing?.key)
                },
                placeholder = words.hint,
                accessibilityLabel = words.label,
                textFieldModifier = Modifier
                    .focusRequester(focusRequester)
                    .onFocusChanged { if (it.isFocused) onFocused() }
                    .onPreviewKeyEvent { event ->
                        if (!event.isSendShortcut()) return@onPreviewKeyEvent false
                        if (composer.canSend) onSendClick()
                        true
                    },
                trailing = {
                    EmojiToggle(open = emojiOpen, onClick = { toggle(emojiOpen, onEmojiClick) })
                },
                leading = if (composer.canAttach) {
                    { AttachToggle(open = attachOpen, onClick = { toggle(attachOpen, onAttachClick) }) }
                } else {
                    null
                },
                top = if (reply != null || editing != null || composer.nobodyNear) {
                    {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (composer.nobodyNear) ComposerNote(stringResource(Res.string.live_nobody_near))
                            if (reply != null) ReplyPreview(reply, peerName, onReplyCancel)
                            if (editing != null) EditStrip(editing, onEditedClick, onEditCancel)
                        }
                    }
                } else {
                    null
                },
                bottom = if (counter != null) {
                    { ByteCounter(counter, words.tooLong, words.limitHint) }
                } else {
                    null
                },
            )
        },
    )
}

/**
 * Where the cursor goes when [old], with its cursor at [cursor], became [new] without the field: what follows the
 * cursor stays after it, so it lands behind an emoji put there or where one was deleted. Any other text: the end.
 */
internal fun cursorAfter(old: String, cursor: Int, new: String): Int {
    val tail = old.substring(cursor.coerceIn(0, old.length))
    return if (new.endsWith(tail)) new.length - tail.length else new.length
}

/** The smile, or the keyboard while the emoji section is open. */
@Composable
private fun EmojiToggle(open: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            painterResource(if (open) Res.drawable.ic_keyboard else Res.drawable.ic_sentiment_satisfied),
            contentDescription = stringResource(if (open) Res.string.chat_emoji_keyboard else Res.string.chat_emoji_open),
            modifier = Modifier.size(AppTokens.Size.icon),
        )
    }
}

/** The paper clip, or the keyboard while the attach section is open; its name stays, and its state says which. */
@Composable
private fun AttachToggle(open: Boolean, onClick: () -> Unit) {
    val state = stringResource(if (open) Res.string.chat_attach_open else Res.string.chat_attach_closed)
    IconButton(onClick = onClick, modifier = Modifier.semantics { stateDescription = state }) {
        Icon(
            painterResource(if (open) Res.drawable.ic_keyboard else Res.drawable.ic_attach_file),
            contentDescription = stringResource(Res.string.chat_attach),
            modifier = Modifier.size(AppTokens.Size.icon),
        )
    }
}

/** Ctrl+Enter or Cmd+Enter, on key down. */
internal fun KeyEvent.isSendShortcut(): Boolean =
    type == KeyEventType.KeyDown && (key == Key.Enter || key == Key.NumPadEnter) && (isCtrlPressed || isMetaPressed)

private enum class ComposerButton { Send, Save, Mic }

/**
 * Send (filled) while there is text, a check mark for an edit, the mic (tonal) otherwise. The mic leaves with fast effects to 60 %, Send
 * comes in on the expressive fast spring from 60 %; under reduce motion they swap at once.
 */
@Composable
private fun SendOrMic(
    button: ComposerButton,
    canSend: Boolean,
    label: String,
    voice: Voice,
    onSendClick: () -> Unit,
    onMicClick: () -> Unit,
    micModifier: Modifier,
) {
    val motion = rememberAppMotion()
    AnimatedContent(
        targetState = button,
        transitionSpec = {
            if (motion.reduceMotion) {
                EnterTransition.None togetherWith ExitTransition.None
            } else {
                (scaleIn(motion.fastSpatial(), initialScale = 0.6f) + fadeIn(motion.fastEffects())) togetherWith
                    (scaleOut(motion.fastEffects(), targetScale = 0.6f) + fadeOut(motion.fastEffects()))
            }
        },
        label = "sendOrMic",
    ) { shown ->
        if (shown != ComposerButton.Mic) {
            CircleIconButton(
                painter = painterResource(if (shown == ComposerButton.Save) Res.drawable.ic_check else Res.drawable.ic_send),
                contentDescription = label,
                onClick = onSendClick,
                enabled = canSend,
                style = CircleIconButtonStyle.Filled,
            )
        } else {
            MicButton(voice, onMicClick, micModifier)
        }
    }
}

/**
 * The mic. [Voice.Available]: pressing it starts the recorder (the hold gesture lives in [modifier] and takes the
 * touch); a screen reader's double tap or a keyboard clicks it, [onMicClick], hands free. [Voice.NotAvailable] (ADR-017): drawn disabled; a tap or long press shows the
 * "Voice messages are not available yet" tooltip.
 */
@Composable
private fun MicButton(voice: Voice, onMicClick: () -> Unit, modifier: Modifier) {
    when (voice) {
        Voice.None -> Unit
        Voice.Available -> CircleIconButton(
            painter = painterResource(Res.drawable.ic_mic),
            contentDescription = stringResource(Res.string.chat_record_voice),
            onClick = onMicClick,
            modifier = modifier,
        )
        Voice.NotAvailable -> {
            val tooltip = rememberTooltipState(isPersistent = false)
            val scope = rememberCoroutineScope()
            val label = stringResource(Res.string.chat_voice_unavailable_label)
            TooltipBox(
                positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
                tooltip = { PlainTooltip { Text(stringResource(Res.string.chat_voice_unavailable)) } },
                state = tooltip,
            ) {
                Box(
                    modifier = Modifier
                        .pointerInput(Unit) { detectTapGestures(onTap = { scope.launch { tooltip.show() } }) }
                        .clearAndSetSemantics {
                            contentDescription = label
                            role = Role.Button
                            disabled()
                            onClick { scope.launch { tooltip.show() }; true }
                        },
                ) {
                    CircleIconButton(
                        painter = painterResource(Res.drawable.ic_mic),
                        contentDescription = null,
                        onClick = {},
                        enabled = false,
                    )
                }
            }
        }
    }
}

/** A line above the text: nobody is near right now. Sending stays on. */
@Composable
private fun ComposerNote(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** "Replying to Sam": reply icon and who in primary, one line of the original, and Cancel reply (xs). */
@Composable
private fun ReplyPreview(reply: Quote, peerName: String, onCancel: () -> Unit) {
    val text = bodySummary(reply.body)
    ComposerStrip(
        icon = Res.drawable.ic_reply,
        text = text,
        label = stringResource(Res.string.chat_replying_to, reply.who(peerName), text),
        cancelLabel = stringResource(Res.string.chat_cancel_reply),
        onCancel = onCancel,
    ) { color -> QuoteWho(reply, peerName, color) }
}

/** "Edit message" or "Edit caption" with one line of the message as it still is in the chat. A tap shows that message. */
@Composable
private fun EditStrip(editing: Editing, onClick: () -> Unit, onCancel: () -> Unit) {
    val text = bodySummary(editing.before)
    ComposerStrip(
        icon = Res.drawable.ic_edit,
        text = text,
        label = stringResource(if (editing.caption) Res.string.chat_edit_caption_strip else Res.string.chat_edit_strip, text),
        cancelLabel = stringResource(Res.string.chat_edit_cancel),
        onCancel = onCancel,
        onClick = onClick,
        clickLabel = stringResource(Res.string.chat_edit_show),
    ) { color ->
        Text(
            stringResource(if (editing.caption) Res.string.chat_edit_caption_title else Res.string.chat_edit_title),
            style = MaterialTheme.typography.titleSmall,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** What the text in the field belongs to: an icon, a [title] over one line of [text], and a cross. */
@Composable
private fun ComposerStrip(
    icon: DrawableResource,
    text: String,
    label: String,
    cancelLabel: String,
    onCancel: () -> Unit,
    onClick: (() -> Unit)? = null,
    clickLabel: String? = null,
    title: @Composable (Color) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 4.dp)
            .clip(RoundedCornerShape(AppTokens.Corner.medium))
            .background(colors.surfaceContainerHighest)
            .padding(start = 8.dp, top = 4.dp, end = 4.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clearAndSetSemantics {
                    contentDescription = label
                    if (onClick != null) {
                        role = Role.Button
                        onClick(label = clickLabel) { onClick(); true }
                    }
                }
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(icon),
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(AppTokens.Size.iconMedium),
            )
            Column(Modifier.weight(1f)) {
                title(colors.primary)
                Text(
                    text,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(onClick = onCancel, modifier = Modifier.size(32.dp)) {
            Icon(
                painterResource(Res.drawable.ic_close),
                contentDescription = cancelLabel,
                modifier = Modifier.size(AppTokens.Size.iconMedium),
            )
        }
    }
}

/**
 * From 80 % of the limit: "312 left", or "−24" in the error colour with "Too long to send. Shorten it or send
 * it in two parts." (Limits). Read politely as it changes.
 */
@Composable
internal fun ByteCounter(counter: Counter, tooLong: String, hint: String? = null) {
    val colors = MaterialTheme.colorScheme
    val spoken = if (counter.over) {
        spokenLine(
            pluralStringResource(Res.plurals.chat_counter_over_label, -counter.left, -counter.left),
            tooLong,
        )
    } else {
        pluralStringResource(Res.plurals.chat_counter_left_label, counter.left, counter.left)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .clearAndSetSemantics {
                contentDescription = spoken
                liveRegion = LiveRegionMode.Polite
            },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        if (counter.over) {
            Text(
                tooLong,
                style = MaterialTheme.typography.bodySmall,
                color = colors.error,
                modifier = Modifier.weight(1f),
            )
        } else {
            Text(
                hint.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            text = if (counter.over) {
                stringResource(Res.string.chat_counter_over, -counter.left)
            } else {
                stringResource(Res.string.chat_counter_left, counter.left)
            },
            style = MaterialTheme.typography.labelMedium,
            color = if (counter.over) colors.error else colors.onSurfaceVariant,
        )
    }
}

/** The room of the composer, empty: before the chat's header is known. */
@Composable
internal fun ComposerPlace() {
    FloatingComposerBar(windowInsets = WindowInsets(0)) { Spacer(Modifier.height(AppTokens.Size.composerField)) }
}

/** "You blocked Sam": in place of the composer, with Unblock (tonal, small); Unblock is under the text where it leaves no room for it. */
@Composable
internal fun BlockedComposer(peerName: String, onUnblockClick: () -> Unit, modifier: Modifier = Modifier) {
    FloatingComposerBar(modifier = modifier) {
        FloatingComposerSurface {
            Icon(
                painterResource(Res.drawable.ic_block),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(AppTokens.Size.icon),
            )
            // The text is as far from the icon as the icon is from the edge of the bar.
            TextBesideButton(minTextWidth = 170.dp, Modifier.padding(start = 4.dp).weight(1f)) {
                Column(
                    modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(stringResource(Res.string.chat_blocked_title, peerName), style = MaterialTheme.typography.titleSmall)
                    Text(
                        stringResource(Res.string.chat_blocked_body, peerName),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FilledTonalButton(onClick = onUnblockClick, contentPadding = ButtonDefaults.SmallContentPadding) {
                    Text(stringResource(Res.string.chat_unblock))
                }
            }
        }
    }
}
