package com.yet1other.bit.feature.tab.outbox.mapper

import com.yet1other.bit.domain.chat.DeliveryStatus
import com.yet1other.bit.domain.outbox.OutboxContent
import com.yet1other.bit.domain.outbox.OutboxItem
import com.yet1other.bit.domain.outbox.OutboxTimeLimit
import com.yet1other.bit.domain.outbox.canSendAgain
import com.yet1other.bit.domain.peer.Peer
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.feature.tab.outbox.OutboxComponent
import com.yet1other.bit.feature.tab.outbox.OutboxComponent.Preview
import com.yet1other.bit.feature.tab.outbox.OutboxComponent.Reason
import com.yet1other.bit.feature.tab.outbox.OutboxComponent.Recipient
import com.yet1other.bit.feature.tab.outbox.OutboxComponent.TimeLeft
import com.yet1other.bit.feature.tab.outbox.store.OutboxStore
import kotlin.time.Duration
import kotlin.time.Instant

/** In the repository's order, oldest first. Nobody records when a peer left, so "out of range" has no time. */
internal fun OutboxStore.State.toModel(): OutboxComponent.Model {
    val cards = items.map { it.toCard(peers[it.peer], now) }
    val failed = cards.count { it.failed }
    return OutboxComponent.Model(items = cards, waiting = cards.size - failed, failed = failed)
}

private fun OutboxItem.toCard(recipient: Peer?, now: Instant): OutboxComponent.Item {
    val name = recipient?.name ?: PeerName(nickname = null, code = peer.code)
    val failed = status == DeliveryStatus.Failed
    return OutboxComponent.Item(
        key = key,
        chat = chat,
        recipient = Recipient.Person(name),
        initials = name.initial,
        colorIndex = peer.colorIndex,
        preview = when (val content = content) {
            is OutboxContent.Text -> Preview.Text(content.text)
            is OutboxContent.Voice -> Preview.Voice(voiceLength(content.duration))
            is OutboxContent.Photo -> Preview.Photo(content.caption)
            is OutboxContent.File -> Preview.File(content.name, content.caption)
        },
        reason = reason(),
        progress = null,
        timeLeft = when {
            !failed -> TimeLeft.FailsIn(hoursUntil(expiresAt, now))
            canSendAgain(sentAt, now) -> null
            else -> TimeLeft.TooOldToSendAgain
        },
        failed = failed,
        avatar = recipient?.avatar,
    )
}

/**
 * On its way: Sending. On the next phone: waiting for the recipient's. Queued with no path (the peer is not nearby,
 * so no Established session over a Ready link): out of range. Queued while nearby: in range, not sent yet.
 */
private fun OutboxItem.reason(): Reason = when {
    status == DeliveryStatus.Failed -> Reason.NotDelivered
    status == DeliveryStatus.Sending -> Reason.Sending
    status == DeliveryStatus.Sent -> Reason.WaitingForRecipient
    !nearby -> Reason.PeerOutOfRange(since = null)
    else -> Reason.InRangeNotSent
}

/** Started hours count whole, so it reads 72 at first and never 0; a clock that was set back cannot make it more. */
private fun hoursUntil(end: Instant, now: Instant): Int =
    ((end - now).inWholeMilliseconds.coerceAtLeast(1) + HourMs - 1).div(HourMs).coerceAtMost(OutboxTimeLimit.inWholeHours).toInt()

private const val HourMs = 3_600_000L

/** "0:12", whole seconds rounded up, as in Chats. */
private fun voiceLength(length: Duration): String {
    val seconds = (length.inWholeMilliseconds + 999) / 1000
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}
