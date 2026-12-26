package com.yet1other.bit.notifications

/** The words of the notifications in the language of the phone, each read when it is needed: the language can change while the app runs. */
interface NotificationTexts {
    /** "New message": in place of a text that may not show. */
    suspend fun newMessage(): String

    /** A voice note as the chat list shows it, "Voice message, 0:12", for its [length] "0:12". */
    suspend fun voiceMessage(length: String): String

    /** Content this build cannot open, as the chat list and the chat show it. */
    suspend fun needsUpdate(): String

    /** "Photo", or "Photo · Water point" with a [caption]. */
    suspend fun photoMessage(caption: String): String

    /** "trail-map.pdf", or "trail-map.pdf · Water point" with a [caption]. */
    suspend fun fileMessage(name: String, caption: String): String

    suspend fun actions(): ActionLabels

    /** A reply was not sent. [kept]: its text is in the composer of the chat. */
    suspend fun notSent(kept: Boolean): String
}

/** [hint] stands in the empty field of [reply], [send] is its button. */
data class ActionLabels(val reply: String, val hint: String, val send: String, val markRead: String)
