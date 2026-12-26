package com.yet1other.bit.ui.screens.tab.outbox

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.arkivanov.decompose.extensions.compose.subscribeAsState
import com.yet1other.bit.feature.tab.outbox.OutboxComponent
import com.yet1other.bit.feature.tab.outbox.OutboxComponent.Reason
import com.yet1other.bit.feature.tab.outbox.OutboxComponent.Recipient
import com.yet1other.bit.feature.tab.outbox.OutboxComponent.TimeLeft
import com.yet1other.bit.feature.tab.outbox.PreviewOutboxComponent
import com.yet1other.bit.resources.AppTheme
import com.yet1other.bit.resources.AppTokens
import com.yet1other.bit.resources.Res
import com.yet1other.bit.resources.home_preview_voice
import com.yet1other.bit.resources.ic_error
import com.yet1other.bit.resources.ic_group
import com.yet1other.bit.resources.ic_link_off
import com.yet1other.bit.resources.ic_outbox
import com.yet1other.bit.resources.ic_radar
import com.yet1other.bit.resources.ic_schedule
import com.yet1other.bit.resources.ic_status_sending
import com.yet1other.bit.resources.ic_status_sent
import com.yet1other.bit.resources.outbox_cancel
import com.yet1other.bit.resources.outbox_cancel_label
import com.yet1other.bit.resources.outbox_card_group_label
import com.yet1other.bit.resources.outbox_card_label
import com.yet1other.bit.resources.outbox_delete
import com.yet1other.bit.resources.outbox_delete_failed
import com.yet1other.bit.resources.outbox_delete_label
import com.yet1other.bit.resources.outbox_failed
import com.yet1other.bit.resources.outbox_fails_in
import com.yet1other.bit.resources.outbox_fails_in_label
import com.yet1other.bit.resources.outbox_line_android
import com.yet1other.bit.resources.outbox_line_empty
import com.yet1other.bit.resources.outbox_line_ios
import com.yet1other.bit.resources.outbox_nothing
import com.yet1other.bit.resources.outbox_partly_delivered
import com.yet1other.bit.resources.outbox_reason_delivered
import com.yet1other.bit.resources.outbox_reason_failed
import com.yet1other.bit.resources.outbox_reason_in_range_not_sent
import com.yet1other.bit.resources.outbox_reason_no_peers
import com.yet1other.bit.resources.outbox_reason_not_delivered
import com.yet1other.bit.resources.outbox_reason_out_of_range
import com.yet1other.bit.resources.outbox_reason_out_of_range_now
import com.yet1other.bit.resources.outbox_reason_photo
import com.yet1other.bit.resources.outbox_reason_sending
import com.yet1other.bit.resources.outbox_reason_waiting_members
import com.yet1other.bit.resources.outbox_reason_waiting_recipient
import com.yet1other.bit.resources.outbox_retry
import com.yet1other.bit.resources.outbox_retry_label
import com.yet1other.bit.resources.outbox_send_again
import com.yet1other.bit.resources.outbox_send_again_failed
import com.yet1other.bit.resources.outbox_send_again_group_label
import com.yet1other.bit.resources.outbox_send_again_label
import com.yet1other.bit.resources.outbox_send_again_too_old
import com.yet1other.bit.resources.outbox_summary
import com.yet1other.bit.resources.outbox_summary_label
import com.yet1other.bit.resources.outbox_too_old
import com.yet1other.bit.resources.outbox_waiting
import com.yet1other.bit.resources.tab_outbox
import com.yet1other.bit.ui.common.AvatarSize
import com.yet1other.bit.ui.common.EmptyPage
import com.yet1other.bit.ui.common.EmptyState
import com.yet1other.bit.ui.common.LocalFloatingBarInsets
import com.yet1other.bit.ui.common.PeerAvatar
import com.yet1other.bit.ui.common.PeerNameLine
import com.yet1other.bit.ui.common.fileSpoken
import com.yet1other.bit.ui.common.fileText
import com.yet1other.bit.ui.common.isApplePlatform
import com.yet1other.bit.ui.common.isLargeText
import com.yet1other.bit.ui.common.peerNameSpoken
import com.yet1other.bit.ui.common.peerNameText
import com.yet1other.bit.ui.common.photoSpoken
import com.yet1other.bit.ui.common.photoText
import com.yet1other.bit.ui.screens.tab.chats.component.rowAnimation
import com.yet1other.bit.ui.screens.tab.main.TabHeading
import kotlinx.coroutines.flow.collectLatest
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * C9 Outbox: "Nothing waiting" in the middle of the screen, or the summary ("2 waiting · 1 failed") with one line under it, then an outlined
 * card per message that waits, oldest first: who it goes to, the text or "Photo · Water point", why it waits (with the
 * group's progress), the time left, and Cancel / Retry now, or Delete / Send again once it failed. Each card is
 * one stop for screen readers, then its two buttons. What went wrong shows in a snackbar.
 */
@Composable
fun OutboxContent(component: OutboxComponent, modifier: Modifier = Modifier) {
    val model by component.model.subscribeAsState()
    val layoutDirection = LocalLayoutDirection.current
    val snackbar = remember { SnackbarHostState() }
    NoticeEffect(component, snackbar)
    Scaffold(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.surface,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbar, Modifier.padding(bottom = LocalFloatingBarInsets.current.current)) },
    ) { padding ->
        Box(Modifier.fillMaxSize()) {
            TabHeading(stringResource(Res.string.tab_outbox))
            val below = LocalFloatingBarInsets.current.room + AppTokens.Spacing.space200
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = padding.calculateStartPadding(layoutDirection) + AppTokens.Spacing.space200,
                    end = padding.calculateEndPadding(layoutDirection) + AppTokens.Spacing.space200,
                    top = padding.calculateTopPadding(),
                    bottom = padding.calculateBottomPadding() + below,
                ),
                verticalArrangement = Arrangement.spacedBy(AppTokens.Spacing.space150),
            ) {
                if (model.items.isEmpty()) {
                    item(key = "empty", contentType = "empty") {
                        EmptyPage(above = 0.dp, below = below) {
                            EmptyState(
                                title = stringResource(Res.string.outbox_nothing),
                                icon = painterResource(Res.drawable.ic_outbox),
                                body = stringResource(Res.string.outbox_line_empty),
                            )
                        }
                    }
                    return@LazyColumn
                }
                item(key = "summary", contentType = "summary") {
                    Summary(model)
                }
                items(model.items, key = { it.key.value }, contentType = { "card" }) { item ->
                    OutboxCard(
                        item = item,
                        onCancel = { component.onCancelClicked(item.key) },
                        onRetry = { component.onRetryClicked(item.key) },
                        modifier = rowAnimation(),
                    )
                }
            }
        }
    }
}

/** Shows each notice once; the newest takes the place of one that is showing. */
@Composable
private fun NoticeEffect(component: OutboxComponent, host: SnackbarHostState) {
    LaunchedEffect(component, host) {
        component.notices.collectLatest { notice ->
            host.showSnackbar(
                getString(
                    when (notice) {
                        OutboxComponent.Notice.NotDeleted -> Res.string.outbox_delete_failed
                        OutboxComponent.Notice.NotSentAgain -> Res.string.outbox_send_again_failed
                        OutboxComponent.Notice.TooOldToSendAgain -> Res.string.outbox_send_again_too_old
                    },
                ),
            )
        }
    }
}

/** "2 waiting · 1 failed" (read "2 waiting, 1 failed") and the line under it. */
@Composable
private fun Summary(model: OutboxComponent.Model) {
    val colors = MaterialTheme.colorScheme
    val waiting = pluralStringResource(Res.plurals.outbox_waiting, model.waiting, model.waiting)
    val failed = if (model.failed > 0) pluralStringResource(Res.plurals.outbox_failed, model.failed, model.failed) else null
    val title = if (failed != null) stringResource(Res.string.outbox_summary, waiting, failed) else waiting
    val label = if (failed != null) stringResource(Res.string.outbox_summary_label, waiting, failed) else title
    val line = if (isApplePlatform) Res.string.outbox_line_ios else Res.string.outbox_line_android
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = AppTokens.Spacing.space200, bottom = AppTokens.Spacing.space50),
        verticalArrangement = Arrangement.spacedBy(AppTokens.Spacing.space50),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            color = colors.onSurface,
            modifier = Modifier.semantics {
                heading()
                contentDescription = label
            },
        )
        Text(text = stringResource(line), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    }
}

@Composable
private fun OutboxCard(
    item: OutboxComponent.Item,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val reason = item.reason
    val progress = item.progress
    val timeLeft = item.timeLeft
    val name = item.recipient.text()
    val reasonText = reason.text(name)
    val label = stringResource(
        if (item.recipient is Recipient.Group) Res.string.outbox_card_group_label else Res.string.outbox_card_label,
        (item.recipient as? Recipient.Person)?.let { peerNameSpoken(it.name) } ?: name,
        item.preview.label(),
        listOfNotNull(reasonText.trimEnd('.'), timeLeft?.label()).joinToString(". "),
    )
    OutlinedCard(modifier = modifier.fillMaxWidth().semantics { isTraversalGroup = true }) {
        Column(
            modifier = Modifier.padding(AppTokens.Spacing.space200),
            verticalArrangement = Arrangement.spacedBy(AppTokens.Spacing.space150),
        ) {
            Column(
                modifier = Modifier.clearAndSetSemantics { contentDescription = label },
                verticalArrangement = Arrangement.spacedBy(AppTokens.Spacing.space150),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(AppTokens.Spacing.space150),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PeerAvatar(item.avatar, item.initials, item.colorIndex, AvatarSize.Medium)
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(AppTokens.Spacing.space25),
                    ) {
                        RecipientName(item.recipient)
                        Text(
                            text = item.preview.text(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                            maxLines = if (isLargeText) 2 else 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(AppTokens.Spacing.space50)) {
                    InfoLine(
                        icon = if (item.failed) Res.drawable.ic_error else reason.icon(),
                        text = reasonText,
                        color = if (item.failed) colors.error else colors.onSurfaceVariant,
                    )
                    if (progress != null) {
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    }
                    if (timeLeft != null) {
                        InfoLine(
                            icon = if (item.failed) Res.drawable.ic_schedule else Res.drawable.ic_outbox,
                            text = timeLeft.text(),
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }
            CardButtons(item = item, name = name, onCancel = onCancel, onRetry = onRetry)
        }
    }
}

@Composable
private fun RecipientName(recipient: Recipient) {
    val style = MaterialTheme.typography.titleMedium
    val color = MaterialTheme.colorScheme.onSurface
    when (recipient) {
        is Recipient.Person -> PeerNameLine(recipient.name, style, color = color)
        is Recipient.Group -> Text(
            text = recipient.title,
            style = style,
            color = color,
            maxLines = if (isLargeText) 2 else 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The name inside a sentence. */
@Composable
private fun Recipient.text(): String = when (this) {
    is Recipient.Person -> peerNameText(name)
    is Recipient.Group -> title
}

/** A body-small line with its 20 dp icon: why it waits, or the time left. */
@Composable
private fun InfoLine(icon: DrawableResource, text: String, color: Color) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(AppTokens.Spacing.space75),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(AppTokens.Size.iconMedium),
        )
        Text(text = text, style = MaterialTheme.typography.bodySmall, color = color)
    }
}

/** Cancel / Retry now (tonal) while it waits; Delete / Send again (filled) once it failed, only Delete when it is too old. They wrap with large text. */
@Composable
private fun CardButtons(item: OutboxComponent.Item, name: String, onCancel: () -> Unit, onRetry: () -> Unit) {
    val reason = item.reason
    val cancelLabel = stringResource(
        if (item.failed) Res.string.outbox_delete_label else Res.string.outbox_cancel_label,
        name,
    )
    val retryLabel = when {
        !item.failed -> stringResource(Res.string.outbox_retry_label, name)
        item.recipient is Recipient.Group && reason is Reason.NotDeliveredTo ->
            pluralStringResource(Res.plurals.outbox_send_again_group_label, reason.members, reason.members, name)
        else -> stringResource(Res.string.outbox_send_again_label, name)
    }
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(AppTokens.Spacing.space100, Alignment.End),
        verticalArrangement = Arrangement.spacedBy(AppTokens.Spacing.space100),
    ) {
        TextButton(
            onClick = onCancel,
            shapes = ButtonDefaults.shapes(),
            modifier = Modifier.semantics { contentDescription = cancelLabel },
        ) {
            Text(stringResource(if (item.failed) Res.string.outbox_delete else Res.string.outbox_cancel))
        }
        if (!item.canRetry) return@FlowRow
        if (item.failed) {
            Button(
                onClick = onRetry,
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.semantics { contentDescription = retryLabel },
            ) {
                Text(stringResource(Res.string.outbox_send_again))
            }
        } else {
            FilledTonalButton(
                onClick = onRetry,
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.semantics { contentDescription = retryLabel },
            ) {
                Text(stringResource(Res.string.outbox_retry))
            }
        }
    }
}

/** The message text, "Voice message, 0:12" or "Photo · Water point". */
@Composable
private fun OutboxComponent.Preview.text(): String = when (this) {
    is OutboxComponent.Preview.Text -> text
    is OutboxComponent.Preview.Voice -> stringResource(Res.string.home_preview_voice, length)
    is OutboxComponent.Preview.Photo -> photoText(caption)
    is OutboxComponent.Preview.File -> fileText(name, caption)
}

/** As [text], read "Photo, Water point". */
@Composable
private fun OutboxComponent.Preview.label(): String = when (this) {
    is OutboxComponent.Preview.Text -> text
    is OutboxComponent.Preview.Voice -> stringResource(Res.string.home_preview_voice, length)
    is OutboxComponent.Preview.Photo -> photoSpoken(caption)
    is OutboxComponent.Preview.File -> fileSpoken(name, caption)
}

/** "Peer out of range since 13:05", "Delivered to 3 of 7", "Not delivered"… */
@Composable
private fun Reason.text(name: String): String = when (this) {
    is Reason.PeerOutOfRange ->
        since?.let { stringResource(Res.string.outbox_reason_out_of_range, it) }
            ?: stringResource(Res.string.outbox_reason_out_of_range_now)
    Reason.Sending -> stringResource(Res.string.outbox_reason_sending)
    Reason.WaitingForRecipient -> stringResource(Res.string.outbox_reason_waiting_recipient)
    Reason.InRangeNotSent -> stringResource(Res.string.outbox_reason_in_range_not_sent)
    is Reason.NoPeersNearby -> stringResource(Res.string.outbox_reason_no_peers, since)
    Reason.WaitsUntilNearby -> stringResource(Res.string.outbox_reason_photo, name)
    is Reason.DeliveredTo -> stringResource(Res.string.outbox_reason_delivered, delivered, members)
    is Reason.WaitingForMembers -> pluralStringResource(Res.plurals.outbox_reason_waiting_members, members, members)
    Reason.NotDelivered -> stringResource(Res.string.outbox_reason_failed)
    is Reason.NotDeliveredTo -> pluralStringResource(Res.plurals.outbox_reason_not_delivered, members, members)
}

/**
 * link_off out of range, radar while nobody is near, group for members, the Sending status icon on the way, the Sent
 * one while the recipient's phone has not confirmed it, schedule while it waits in range; a failed card shows error
 * instead.
 */
private fun Reason.icon(): DrawableResource = when (this) {
    is Reason.PeerOutOfRange -> Res.drawable.ic_link_off
    Reason.Sending -> Res.drawable.ic_status_sending
    Reason.WaitingForRecipient -> Res.drawable.ic_status_sent
    Reason.InRangeNotSent -> Res.drawable.ic_schedule
    is Reason.NoPeersNearby, Reason.WaitsUntilNearby -> Res.drawable.ic_radar
    is Reason.DeliveredTo, is Reason.WaitingForMembers -> Res.drawable.ic_group
    Reason.NotDelivered, is Reason.NotDeliveredTo -> Res.drawable.ic_error
}

/** "Fails in 70 h", "Too old to send again", "Delivered to 3 of 7. The Outbox time limit ended". */
@Composable
private fun TimeLeft.text(): String = when (this) {
    is TimeLeft.FailsIn -> stringResource(Res.string.outbox_fails_in, hours)
    TimeLeft.TooOldToSendAgain -> stringResource(Res.string.outbox_too_old)
    is TimeLeft.PartlyDelivered -> stringResource(Res.string.outbox_partly_delivered, delivered, members)
}

/** As [text] with the hours in words ("Fails in 70 hours"). */
@Composable
private fun TimeLeft.label(): String = when (this) {
    is TimeLeft.FailsIn -> pluralStringResource(Res.plurals.outbox_fails_in_label, hours, hours)
    TimeLeft.TooOldToSendAgain -> stringResource(Res.string.outbox_too_old)
    is TimeLeft.PartlyDelivered -> stringResource(Res.string.outbox_partly_delivered, delivered, members)
}

@Preview
@Composable
private fun OutboxLightPreview() {
    AppTheme(darkTheme = false) { OutboxContent(PreviewOutboxComponent()) }
}

@Preview
@Composable
private fun OutboxDarkPreview() {
    AppTheme(darkTheme = true) { OutboxContent(PreviewOutboxComponent()) }
}

@Preview
@Composable
private fun OutboxEmptyPreview() {
    AppTheme(darkTheme = false) { OutboxContent(PreviewOutboxComponent(PreviewOutboxComponent.State.Empty)) }
}

@Preview
@Composable
private fun OutboxEmptyDarkPreview() {
    AppTheme(darkTheme = true) { OutboxContent(PreviewOutboxComponent(PreviewOutboxComponent.State.Empty)) }
}

@Preview
@Composable
private fun OutboxNoPeersPreview() {
    AppTheme(darkTheme = false) { OutboxContent(PreviewOutboxComponent(PreviewOutboxComponent.State.NoPeers)) }
}

@Preview
@Composable
private fun OutboxErrorPreview() {
    AppTheme(darkTheme = false) { OutboxContent(PreviewOutboxComponent(PreviewOutboxComponent.State.Error)) }
}

@Preview
@Composable
private fun OutboxErrorDarkPreview() {
    AppTheme(darkTheme = true) { OutboxContent(PreviewOutboxComponent(PreviewOutboxComponent.State.Error)) }
}

@Preview(widthDp = 320, heightDp = 568, fontScale = 2f)
@Composable
private fun OutboxEmptySmallLargeTextPreview() {
    AppTheme(darkTheme = false) { OutboxContent(PreviewOutboxComponent(PreviewOutboxComponent.State.Empty)) }
}
