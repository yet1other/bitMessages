package com.yet1other.bit.notifications

import android.app.Notification
import com.yet1other.bit.domain.chat.ChatId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

/**
 * Since Android 15 the system does not cancel a notification that was just replied to: it stays with its text, until the app posts it
 * once more. The value is `Notification.FLAG_LIFETIME_EXTENDED_BY_DIRECT_REPLY`, which is not in the SDK.
 */
val Notification.keptAfterReply: Boolean get() = flags and 0x00010000 != 0

/** What the system needs to post, cancel or mark one. */
private val SETTLE = 300.milliseconds

/** How often to look again. */
private const val TRIES = 5

/**
 * Takes the notification of a chat away, also one that was replied to. The system marks it a moment after our receiver ran, so this
 * looks again after [clear]. Main thread.
 */
class RepliedNotifications(private val scope: CoroutineScope, private val shade: Shade) {
    interface Shade {
        /** The notification of [chat] that is there now: [keptAfterReply], or null when there is none. */
        fun kept(chat: ChatId): Boolean?

        /** Posts it once more, without its actions and without a sound: an open shade shows it until it closes. */
        fun postAnswered(chat: ChatId)

        fun cancel(chat: ChatId)
    }

    /** Asked to go, and maybe still there. */
    private val clearing = HashMap<ChatId, Job>()
    private var stopped = false

    /** A new one is about to be posted: it stays. */
    fun shown(chat: ChatId) {
        clearing.remove(chat)?.cancel()
    }

    fun clear(chat: ChatId) {
        shade.cancel(chat)
        if (stopped) return
        shown(chat)
        clearing[chat] = scope.launch {
            repeat(TRIES) {
                delay(SETTLE)
                when (shade.kept(chat)) {
                    null -> return@launch
                    true -> shade.postAnswered(chat)
                    false -> shade.cancel(chat)
                }
            }
        }
    }

    /** The erasing has started: no old text is posted again, for good. */
    fun stop() {
        stopped = true
        clearing.values.forEach { it.cancel() }
        clearing.clear()
    }
}

/**
 * The emergency wipe: every notification goes, and no name and no text stays in one that was replied to. [cancelAll] skips those, so
 * each is replaced with an [empty] one first, and then looked at again. [left]: what is still there.
 */
internal suspend fun <T> clearForWipe(cancelAll: () -> Unit, left: () -> List<T>, kept: (T) -> Boolean, empty: (T) -> Unit) {
    cancelAll()
    repeat(TRIES) {
        val there = left()
        if (there.isEmpty()) return
        there.filter(kept).forEach(empty)
        delay(SETTLE)
        cancelAll()
    }
}
