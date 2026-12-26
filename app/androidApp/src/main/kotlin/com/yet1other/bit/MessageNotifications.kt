package com.yet1other.bit

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.feature.root.link.AppLink
import com.yet1other.bit.notifications.MessageNotification
import com.yet1other.bit.notifications.MessageNotificationPresenter
import com.yet1other.bit.notifications.RepliedNotifications
import com.yet1other.bit.notifications.keptAfterReply
import com.yet1other.bit.resources.Res
import com.yet1other.bit.resources.notification_messages_channel
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString

/**
 * One notification per chat in the "Messages" channel (ADR-058). A tap starts [MainActivity] by name with the link to
 * the chat. Local only: not bridged to a watch. Without POST_NOTIFICATIONS the system drops it.
 */
internal class AndroidMessageNotifications(private val context: Context) : MessageNotificationPresenter {
    private val manager = context.getSystemService(NotificationManager::class.java)

    private val replied = RepliedNotifications(
        MainScope(),
        object : RepliedNotifications.Shade {
            override fun kept(chat: ChatId) = posted(chat)?.keptAfterReply

            override fun postAnswered(chat: ChatId) {
                val left = posted(chat) ?: return
                val answered = Notification.Builder.recoverBuilder(context, left).setOnlyAlertOnce(true).build().apply { actions = null }
                manager.notify(tag(chat), NOTIFICATION_ID, answered)
            }

            override fun cancel(chat: ChatId) = manager.cancel(tag(chat), NOTIFICATION_ID)
        },
    )

    private fun posted(chat: ChatId): Notification? =
        manager.activeNotifications.firstOrNull { it.id == NOTIFICATION_ID && it.tag == tag(chat) }?.notification

    override fun show(notification: MessageNotification, done: () -> Unit) {
        replied.shown(notification.chat)
        // Blocking: one string of the app's own assets, as MeshService does. An existing channel only gets its name.
        val channel = runBlocking { getString(Res.string.notification_messages_channel) }
        manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, channel, NotificationManager.IMPORTANCE_HIGH))
        manager.notify(tag(notification.chat), NOTIFICATION_ID, notification.build())
        done()
    }

    override fun clear(chat: ChatId) = replied.clear(chat)

    override fun stop() = replied.stop()

    override suspend fun shown(): Set<ChatId> = manager.activeNotifications
        .filter { it.id == NOTIFICATION_ID }
        .mapNotNullTo(HashSet()) { it.tag?.removePrefix(TAG)?.toLongOrNull()?.let(::ChatId) }

    private fun MessageNotification.build(): Notification {
        val sender = Person.Builder().setName(name).build()
        // The style wants a name for the user too; it shows only beside the user's own messages, and there are none.
        val style = Notification.MessagingStyle(Person.Builder().setName(context.getString(R.string.app_name)).build())
            .addMessage(text ?: label, at.toEpochMilliseconds(), sender)
        // From the app itself, in the user's place.
        notSent?.let { style.addMessage(it, System.currentTimeMillis(), null as Person?) }
        val builder = base()
            .setStyle(style)
            .setNumber(unread)
            // A redraw of one that is there makes no sound.
            .setOnlyAlertOnce(!alert)
            // Private: a lock screen that hides sensitive text shows the public version. One that shows everything is
            // why [text] is not here at all while the phone is locked (ADR-058).
            .setVisibility(if (textOnLockScreen) Notification.VISIBILITY_PUBLIC else Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(base().setContentTitle(name).setContentText(label).build())
            // The system adds nothing of its own to a private message.
            .setAllowSystemGeneratedContextualActions(false)
        answers?.let { builder.addAction(replyAction(it)).addAction(markReadAction(it)) }
        return builder.build()
    }

    private fun MessageNotification.replyAction(upTo: MessageKey): Notification.Action =
        Notification.Action.Builder(null, actions.reply, act(MessageActionReceiver.reply(context, chat, upTo), upTo, takesText = true))
            .addRemoteInput(RemoteInput.Builder(MessageActionReceiver.TEXT).setLabel(actions.hint).build())
            .setAllowGeneratedReplies(false)
            .setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY)
            .unlocked()
            .build()

    private fun MessageNotification.markReadAction(upTo: MessageKey): Notification.Action =
        Notification.Action.Builder(null, actions.markRead, act(MessageActionReceiver.markRead(context, chat, upTo), upTo, takesText = false))
            .setSemanticAction(Notification.Action.SEMANTIC_ACTION_MARK_AS_READ)
            .unlocked()
            .build()

    /** Before API 31 the receiver alone refuses a locked phone. */
    private fun Notification.Action.Builder.unlocked() =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setAuthenticationRequired(true) else this

    /**
     * One per message, by the request code: a tap on what is still shown may not name the message that just replaced it. Only the
     * one of a reply can be changed, because the system puts the text into it.
     */
    private fun act(intent: Intent, upTo: MessageKey, takesText: Boolean): PendingIntent {
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (takesText) mutable else PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(context, upTo.hashCode(), intent, flags)
    }

    private fun MessageNotification.base(): Notification.Builder =
        Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_message)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setWhen(at.toEpochMilliseconds())
            .setShowWhen(true)
            .setLocalOnly(true)
            .setAutoCancel(true)
            .setContentIntent(open(chat))

    private fun open(chat: ChatId): PendingIntent {
        // The link makes the intents of two chats different ones. singleTop: a running activity gets onNewIntent.
        val intent = Intent(context, MainActivity::class.java)
            .setData(Uri.parse(AppLink.Chat(chat).url))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
    }

    private fun tag(chat: ChatId) = "$TAG${chat.value}"

    private companion object {
        const val CHANNEL_ID = "messages"
        const val TAG = "chat/"

        /** [MeshService] has 1. */
        const val NOTIFICATION_ID = 2
    }
}

/**
 * Is the lock screen in front. With the screen off it counts as locked at once: the lock may come a few seconds later,
 * with no broadcast of its own.
 */
internal fun Context.phoneLocked(): Flow<Boolean> = callbackFlow {
    val keyguard = getSystemService(KeyguardManager::class.java)
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            trySend(intent.action == Intent.ACTION_SCREEN_OFF || keyguard.isKeyguardLocked)
        }
    }
    val screen = IntentFilter().apply {
        addAction(Intent.ACTION_SCREEN_OFF)
        addAction(Intent.ACTION_SCREEN_ON)
        addAction(Intent.ACTION_USER_PRESENT)
    }
    registerReceiver(receiver, screen)
    trySend(keyguard.isKeyguardLocked || !getSystemService(PowerManager::class.java).isInteractive)
    awaitClose { unregisterReceiver(receiver) }
}.distinctUntilChanged()
