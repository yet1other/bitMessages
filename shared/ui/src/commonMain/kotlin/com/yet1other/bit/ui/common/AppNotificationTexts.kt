package com.yet1other.bit.ui.common

import com.yet1other.bit.notifications.ActionLabels
import com.yet1other.bit.notifications.NotificationTexts
import com.yet1other.bit.resources.Res
import com.yet1other.bit.resources.action_send
import com.yet1other.bit.resources.chat_action_reply
import com.yet1other.bit.resources.chat_body_needs_update
import com.yet1other.bit.resources.chat_kind_photo
import com.yet1other.bit.resources.composer_hint
import com.yet1other.bit.resources.home_preview_file
import com.yet1other.bit.resources.home_preview_photo
import com.yet1other.bit.resources.home_preview_voice
import com.yet1other.bit.resources.notification_mark_read
import com.yet1other.bit.resources.notification_new_message
import com.yet1other.bit.resources.notification_reply_kept
import com.yet1other.bit.resources.notification_reply_not_sent
import org.jetbrains.compose.resources.getString

/** The words of the message notifications, the same as in the chat list and the chat. */
object AppNotificationTexts : NotificationTexts {
    override suspend fun newMessage() = getString(Res.string.notification_new_message)

    override suspend fun voiceMessage(length: String) = getString(Res.string.home_preview_voice, length)

    override suspend fun needsUpdate() = getString(Res.string.chat_body_needs_update)

    override suspend fun photoMessage(caption: String) =
        if (caption.isEmpty()) getString(Res.string.chat_kind_photo) else getString(Res.string.home_preview_photo, caption)

    override suspend fun fileMessage(name: String, caption: String) =
        if (caption.isEmpty()) name else getString(Res.string.home_preview_file, name, caption)

    override suspend fun actions() = ActionLabels(
        reply = getString(Res.string.chat_action_reply),
        hint = getString(Res.string.composer_hint),
        send = getString(Res.string.action_send),
        markRead = getString(Res.string.notification_mark_read),
    )

    override suspend fun notSent(kept: Boolean) =
        getString(if (kept) Res.string.notification_reply_kept else Res.string.notification_reply_not_sent)
}
