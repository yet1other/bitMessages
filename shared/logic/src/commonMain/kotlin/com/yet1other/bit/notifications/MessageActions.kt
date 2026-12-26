package com.yet1other.bit.notifications

import com.yet1other.bit.domain.chat.ChatHistoryRepository
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.ChatRepository
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.domain.chat.SendResult
import com.yet1other.bit.domain.storage.NotStoredException
import com.yet1other.bit.domain.storage.storing
import com.yet1other.bit.domain.wipe.WipeState
import com.yet1other.bit.feature.chat.UnsentTexts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** What the notifications hear about an action ([MessageNotifier]). */
internal interface AnsweredNotifications {
    /** A reply is stored in [chat]. */
    fun sent(chat: ChatId)

    /** A reply to [chat] was not sent. [kept]: its text is in the composer. Returns when the notification says so, or after a while. */
    suspend fun notSent(chat: ChatId, kept: Boolean)

    /** Nothing changed: the notification of [chat] has to stand as it was. Returns when it does, or after a while. */
    suspend fun drawAgain(chat: ChatId)
}

/**
 * "Reply" and "Mark as read" of a message notification (ADR-058), the same on both platforms. Each names the message the
 * notification showed: what came after it stays unread. During a wipe, its hold and its countdown, and for a chat that is gone or
 * whose peer is blocked, nothing is sent and nothing is stored.
 *
 * Main thread. `done` runs once, when everything is stored and what the user has to know is drawn: the system may stop the app right
 * after it.
 */
class MessageActions internal constructor(
    private val chats: ChatRepository,
    private val history: ChatHistoryRepository,
    private val unsent: UnsentTexts,
    private val wipe: StateFlow<WipeState>,
    private val notifications: AnsweredNotifications,
    private val scope: CoroutineScope,
) {
    fun markRead(chat: ChatId, upTo: MessageKey, done: () -> Unit) = act(chat, done) { read(chat, upTo) }

    /** [text] is sent whole or not at all; one that is not goes to the composer of [chat]. */
    fun reply(chat: ChatId, upTo: MessageKey, text: String, done: () -> Unit) = act(chat, done) {
        val result = try {
            chats.sendText(chat, text)
        } catch (_: NotStoredException) {
            null
        }
        when (result) {
            // OutOfArea is in the chat too, as not sent; only the Live area gives it, which has no notification.
            SendResult.Committed, SendResult.OutOfArea -> {
                notifications.sent(chat)
                read(chat, upTo)
            }
            // Deleted meanwhile: its notification goes with it.
            SendResult.NoSuchChat -> notifications.drawAgain(chat)
            // Empty, too long, or no room on the phone.
            SendResult.Invalid, SendResult.NotAllowed, null ->
                notifications.notSent(chat, kept = text.isNotBlank() && unsent.add(chat, text))
        }
    }

    /**
     * The phone stayed locked: nothing is sent or stored, not even in the composer, and the notification says so for a [reply].
     */
    fun refuseLocked(chat: ChatId, reply: Boolean, done: () -> Unit) {
        scope.launch {
            try {
                if (reply) notifications.notSent(chat, kept = false) else notifications.drawAgain(chat)
            } finally {
                done()
            }
        }
    }

    private suspend fun read(chat: ChatId, upTo: MessageKey) =
        storing(onNotStored = { notifications.drawAgain(chat) }) { history.markRead(chat, upTo) }

    private fun act(chat: ChatId, done: () -> Unit, action: suspend () -> Unit) {
        scope.launch {
            try {
                if (mayAct(chat)) action() else notifications.drawAgain(chat)
            } finally {
                done()
            }
        }
    }

    private suspend fun mayAct(chat: ChatId): Boolean {
        val peer = try {
            chats.chat(chat).first()?.peer
        } catch (_: NotStoredException) {
            null
        }
        // Looked at last, right before the action.
        return peer != null && !peer.blocked && wipe.value.isQuiet
    }

    /** [WipeState.Done] too: right after a wipe on iOS a new graph starts before the state goes back to Idle. */
    private val WipeState.isQuiet get() = this is WipeState.Idle || this is WipeState.Done
}
