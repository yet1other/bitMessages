package com.yet1other.bit.feature.chat

import com.yet1other.bit.domain.chat.ChatId

/** Where a text for a chat goes that was written outside of it and could not be sent (a reply in a notification, ADR-058). Main thread. */
fun interface UnsentTexts {
    /** Puts [text] into the composer of [chat], on a new line after what is there. False when the phone did not store it. */
    suspend fun add(chat: ChatId, text: String): Boolean
}
