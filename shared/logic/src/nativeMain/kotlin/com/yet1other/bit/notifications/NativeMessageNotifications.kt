package com.yet1other.bit.notifications

import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.feature.root.link.AppLink
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotification
import platform.UserNotifications.UNNotificationAction
import platform.UserNotifications.UNNotificationActionOptionAuthenticationRequired
import platform.UserNotifications.UNNotificationCategory
import platform.UserNotifications.UNNotificationCategoryOptionHiddenPreviewsShowTitle
import platform.UserNotifications.UNNotificationInterruptionLevel
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNNotificationResponse
import platform.UserNotifications.UNNotificationSound
import platform.UserNotifications.UNShowPreviewsSetting
import platform.UserNotifications.UNTextInputNotificationAction
import platform.UserNotifications.UNTextInputNotificationResponse
import platform.UserNotifications.UNUserNotificationCenter
import kotlin.coroutines.resume

/**
 * One notification per chat in Notification Center (ADR-058). While previews are hidden the system shows the name and
 * [MessageNotification.label] instead of the text. The app's notification delegate (Swift) gets a tap and gives
 * [LINK] of its `userInfo` to `AppRoot.openLink`. Without the permission the system drops it.
 */
class NativeMessageNotifications : MessageNotificationPresenter {
    private val center = UNUserNotificationCenter.currentNotificationCenter()
    private var registered: Pair<String, ActionLabels>? = null

    override fun show(notification: MessageNotification, done: () -> Unit) {
        register(notification.label, notification.actions)
        val content = UNMutableNotificationContent().apply {
            setTitle(notification.name)
            // The system shows one text: what happened to the reply comes first.
            setBody(listOfNotNull(notification.notSent, notification.text ?: notification.label).joinToString("\n"))
            setCategoryIdentifier(if (notification.answers != null) ANSWERED else CATEGORY)
            setThreadIdentifier(notification.chat.identifier)
            setUserInfo(
                buildMap<Any?, Any?> {
                    put(LINK, AppLink.Chat(notification.chat).url)
                    notification.answers?.let { put(UP_TO, it.value) }
                },
            )
            if (notification.alert) {
                setSound(UNNotificationSound.defaultSound)
            } else {
                // A redraw of one that is there: into the list, with no sound and no banner.
                setInterruptionLevel(UNNotificationInterruptionLevel.UNNotificationInterruptionLevelPassive)
            }
        }
        // The same identifier replaces the notification of this chat.
        center.addNotificationRequest(
            UNNotificationRequest.requestWithIdentifier(notification.chat.identifier, content, trigger = null),
            withCompletionHandler = { _ -> done() },
        )
    }

    override fun clear(chat: ChatId) {
        center.removePendingNotificationRequestsWithIdentifiers(listOf(chat.identifier))
        center.removeDeliveredNotificationsWithIdentifiers(listOf(chat.identifier))
    }

    override suspend fun shown(): Set<ChatId> = suspendCancellableCoroutine { continuation ->
        center.getDeliveredNotificationsWithCompletionHandler { delivered ->
            continuation.resume(
                delivered.orEmpty().mapNotNullTo(HashSet()) { (it as? UNNotification)?.request?.identifier?.chat() },
            )
        }
    }

    override suspend fun showsText(): Boolean = suspendCancellableCoroutine { continuation ->
        center.getNotificationSettingsWithCompletionHandler { settings ->
            continuation.resume(settings?.showPreviewsSetting != UNShowPreviewsSetting.UNShowPreviewsSettingNever)
        }
    }

    /** The categories hold what replaces a hidden text; again when the language changed. */
    private fun register(label: String, actions: ActionLabels) {
        if (label to actions == registered) return
        registered = label to actions
        center.setNotificationCategories(setOf(category(CATEGORY, label), category(ANSWERED, label, actions.toNative())))
    }

    private fun category(identifier: String, label: String, actions: List<UNNotificationAction> = emptyList()) =
        UNNotificationCategory.categoryWithIdentifier(
            identifier = identifier,
            actions = actions,
            intentIdentifiers = emptyList<Any?>(),
            hiddenPreviewsBodyPlaceholder = label,
            options = UNNotificationCategoryOptionHiddenPreviewsShowTitle,
        )

    /** Both ask to unlock the iPhone, and neither opens the app. */
    private fun ActionLabels.toNative(): List<UNNotificationAction> = listOf(
        UNTextInputNotificationAction.actionWithIdentifier(
            identifier = REPLY,
            title = reply,
            options = UNNotificationActionOptionAuthenticationRequired,
            textInputButtonTitle = send,
            textInputPlaceholder = hint,
        ),
        UNNotificationAction.actionWithIdentifier(
            identifier = MARK_READ,
            title = markRead,
            options = UNNotificationActionOptionAuthenticationRequired,
        ),
    )

    private val ChatId.identifier get() = "$PREFIX$value"

    private fun String.chat(): ChatId? = takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)?.toLongOrNull()?.let(::ChatId)

    internal companion object {
        /** Also in `AppDelegate` (iOSApp.swift). */
        const val LINK = "link"
        const val UP_TO = "upTo"
        const val REPLY = "reply"
        const val MARK_READ = "markRead"
        const val CATEGORY = "message"

        /** With the two actions. */
        const val ANSWERED = "message.answered"
        const val PREFIX = "chat/"
    }
}

/** What the notification's own `userInfo` and the typed text say. [done] runs once, also for a response that is no action of ours. */
fun MessageActions.answer(response: UNNotificationResponse, done: () -> Unit) {
    val info = response.notification.request.content.userInfo
    val chat = ((info[NativeMessageNotifications.LINK] as? String)?.let(AppLink::parse) as? AppLink.Chat)?.id
    val upTo = (info[NativeMessageNotifications.UP_TO] as? String)?.let(::MessageKey)
    when {
        chat == null || upTo == null -> done()
        response.actionIdentifier == NativeMessageNotifications.REPLY ->
            reply(chat, upTo, (response as? UNTextInputNotificationResponse)?.userText.orEmpty(), done)
        response.actionIdentifier == NativeMessageNotifications.MARK_READ -> markRead(chat, upTo, done)
        else -> done()
    }
}
