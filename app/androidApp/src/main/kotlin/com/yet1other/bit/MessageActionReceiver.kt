package com.yet1other.bit

import android.app.KeyguardManager
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.feature.root.link.AppLink
import com.yet1other.bit.notifications.ActionBroadcast
import com.yet1other.bit.notifications.MessageActions
import kotlinx.coroutines.MainScope
import kotlin.time.Duration.Companion.seconds

/**
 * "Reply" and "Mark as read" of a message notification (ADR-058), also in a process that starts for it. Not exported: only our
 * own pending intents reach it. A locked phone answers nothing: from API 31 the system asks to unlock it first, before that
 * SystemUI does so for a reply.
 */
internal class MessageActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val chat = (intent.dataString?.let(AppLink::parse) as? AppLink.Chat)?.id ?: return
        val upTo = intent.getStringExtra(UP_TO)?.let(::MessageKey) ?: return
        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(TEXT)?.toString().orEmpty()
        val app = context.applicationContext as BitMessageApplication
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        ActionBroadcast(MainScope(), locked = { keyguard.isDeviceLocked }, finish = goAsync()::finish).answer(
            unlockLimit = if (intent.action == REPLY) REPLY_WAITS_FOR_UNLOCK else WAIT_FOR_UNLOCK,
            refused = { done -> app.actions()?.refuseLocked(chat, reply = intent.action == REPLY, done) ?: done() },
            work = listOf(
                { done ->
                    val actions = app.actions()
                    when {
                        actions == null -> done()
                        intent.action == REPLY -> actions.reply(chat, upTo, text, done)
                        intent.action == MARK_READ -> actions.markRead(chat, upTo, done)
                        else -> done()
                    }
                },
                // In a process that starts for this, the mesh has to take the reply or the receipt out. Runs already: changes
                // nothing. Work in the background is off: nothing starts, and they go when the app is opened.
                { done -> app.meshService.startFromSystem(done) },
            ),
        )
    }

    /** Null without a graph (a wipe that did not finish): there is nothing to act on. */
    private fun BitMessageApplication.actions(): MessageActions? {
        // Before the graph, as at every start without an activity.
        meshService.radioState.startedBySystem()
        return if (start is AppStart.Ready) messageActions else null
    }

    companion object {
        /** Where the system puts the typed text. */
        const val TEXT = "text"

        private const val REPLY = "com.yet1other.bit.action.REPLY"
        private const val MARK_READ = "com.yet1other.bit.action.MARK_READ"
        private const val UP_TO = "upTo"
        private val WAIT_FOR_UNLOCK = 2.seconds

        /** Somebody typed it. What is left of the 8 s is for "Not sent". */
        private val REPLY_WAITS_FOR_UNLOCK = 5.seconds

        fun reply(context: Context, chat: ChatId, upTo: MessageKey): Intent = intent(context, REPLY, chat, upTo)

        fun markRead(context: Context, chat: ChatId, upTo: MessageKey): Intent = intent(context, MARK_READ, chat, upTo)

        /** By class name. The link makes the intents of two chats different ones. */
        private fun intent(context: Context, action: String, chat: ChatId, upTo: MessageKey): Intent =
            Intent(action, Uri.parse(AppLink.Chat(chat).url), context, MessageActionReceiver::class.java).putExtra(UP_TO, upTo.value)
    }
}
