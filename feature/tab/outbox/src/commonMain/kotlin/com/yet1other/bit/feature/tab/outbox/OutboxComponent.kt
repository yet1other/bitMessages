package com.yet1other.bit.feature.tab.outbox

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.PeerName
import kotlinx.coroutines.flow.Flow

/**
 * C9 Outbox: the summary ("2 waiting · 1 failed" or "Nothing waiting"), one platform line, and a card per message
 * that waits: who it goes to, the text or "Photo", why it waits (with group progress), the time left, and
 * Cancel / Retry now (Delete / Send again once it failed). The failed count is the Outbox badge in the navigation
 * bar (TabComponent.Model.outboxFailed).
 *
 * The Default has private texts and voice messages. [Reason.PeerOutOfRange] has no time, as nobody records when the peer
 * left. Groups (M6) and photos (M7) come later.
 * [PreviewOutboxComponent] draws the design.
 */
interface OutboxComponent {
    val model: Value<Model>

    /** What went wrong, once each; nothing is kept for a later collector. */
    val notices: Flow<Notice>

    /** Cancel while it waits, Delete once it failed. */
    fun onCancelClicked(key: MessageKey)

    /** Retry now while it waits, Send again once it failed. */
    fun onRetryClicked(key: MessageKey)

    data class Model(
        /** Oldest first. Empty: "Nothing waiting" and the line that explains what waits here. */
        val items: List<Item>,
        val waiting: Int,
        val failed: Int,
    )

    data class Item(
        val key: MessageKey,
        val chat: ChatId,
        val recipient: Recipient,
        /** One letter for a person, two for a group. */
        val initials: String,
        val colorIndex: Int?,
        val preview: Preview,
        val reason: Reason,
        /** Group delivery 0..1 for the progress bar; null for no bar. */
        val progress: Float?,
        /** Null: nothing more to say than [reason]. */
        val timeLeft: TimeLeft?,
        val failed: Boolean,
        /** Null when it is not known: [initials] on [colorIndex]. */
        val avatar: Avatar? = null,
    ) {
        /** Retry now or Send again; without it a failed card has only Delete. */
        val canRetry: Boolean get() = timeLeft != TimeLeft.TooOldToSendAgain
    }

    sealed interface Recipient {
        data class Person(val name: PeerName) : Recipient
        data class Group(val title: String) : Recipient
    }

    sealed interface Preview {
        data class Text(val text: String) : Preview

        /** "Voice message, 0:12". */
        data class Voice(val length: String) : Preview

        /** "Photo", or "Photo · Water point" with a [caption]. */
        data class Photo(val caption: String) : Preview

        /** "trail-map.pdf", or "trail-map.pdf · Water point" with a [caption]. */
        data class File(val name: String, val caption: String) : Preview
    }

    /** Why it waits, or why it failed. [since] is the formatted clock ("13:05"). */
    sealed interface Reason {
        /** "Peer out of range since 13:05", or "Peer out of range" when [since] is not known. */
        data class PeerOutOfRange(val since: String?) : Reason

        /** "Sending now": on its way to the next phone, which has not acknowledged it yet. */
        data object Sending : Reason

        /**
         * "Waiting for the recipient's phone": the next phone has it (Sent, a hop ack), but the recipient has not
         * confirmed storing it. A relay's ack never ends the wait (ADR-028); only Delivered or Read does.
         */
        data object WaitingForRecipient : Reason

        /**
         * "Peer in range, not sent yet": Queued while the peer is nearby (an Established session over a Ready link).
         * It was just queued, waits out a backoff, or got no hop ack; it promises no next try. With no path at all the
         * peer is not nearby, and the reason is [PeerOutOfRange].
         */
        data object InRangeNotSent : Reason

        /** "No peers nearby since 14:40". */
        data class NoPeersNearby(val since: String) : Reason

        /** "This photo goes when Sam is nearby.": photos and files go only over a direct link. */
        data object WaitsUntilNearby : Reason

        /** "Delivered to 3 of 7". */
        data class DeliveredTo(val delivered: Int, val members: Int) : Reason

        /** "Waiting for 7 members". */
        data class WaitingForMembers(val members: Int) : Reason

        /** "Not delivered". It does not say why: the time limit and a block of the peer end a message the same way. */
        data object NotDelivered : Reason

        /** "Not delivered to 4 members". */
        data class NotDeliveredTo(val members: Int) : Reason
    }

    sealed interface TimeLeft {
        /** "Fails in 70 h". */
        data class FailsIn(val hours: Int) : TimeLeft

        /** "Too old to send again": failed, and past the limit for Send again. */
        data object TooOldToSendAgain : TimeLeft

        /** "Delivered to 3 of 7. The Outbox time limit ended". */
        data class PartlyDelivered(val delivered: Int, val members: Int) : TimeLeft
    }

    enum class Notice {
        /** Cancel or Delete did not work: the message is still here. */
        NotDeleted,

        /** Retry now or Send again did not work. */
        NotSentAgain,

        /** The message got too old for Send again while it was on screen; it stays failed. */
        TooOldToSendAgain,
    }

    fun interface Factory {
        operator fun invoke(componentContext: ComponentContext): OutboxComponent
    }
}
