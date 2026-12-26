package com.yet1other.bit.feature.tab.settings.page.privacy

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.feature.tab.settings.page.privacy.sheet.blocked.BlockedPeersComponent
import com.yet1other.bit.feature.tab.settings.page.privacy.sheet.verified.VerifiedPeersComponent
import kotlinx.coroutines.flow.Flow

/**
 * C10 Privacy and security: Read receipts and Typing indicator (switches, both ways), Blocked peers and Verified peers (each opens a list
 * sheet), and in the Emergency wipe group "Also erase Saved messages" (C16).
 */
interface PrivacyComponent {
    val model: Value<Model>

    /** A choice the phone could not store; [model] shows the stored one again. */
    val notSaved: Flow<Unit>

    val sheetSlot: Value<ChildSlot<*, Sheet>>

    fun onReadReceiptsToggled()

    fun onTypingIndicatorToggled()

    /** "Also erase Saved messages": on, an emergency wipe erases them with the chats; off, it keeps them. */
    fun onEraseSavedToggled()

    fun onBlockedClicked()

    fun onVerifiedClicked()

    fun onBackClicked()

    data class Model(
        val readReceipts: Boolean,
        val typingIndicator: Boolean,
        /** On by default (C16). */
        val eraseSaved: Boolean,
        /** The Blocked peers row: "1 peer" or "None"; null until it is known: no row. */
        val blocked: Int?,
        /** The Verified peers row, as [blocked]. */
        val verified: Int?,
    )

    sealed interface Sheet {
        class Blocked(val component: BlockedPeersComponent) : Sheet
        class Verified(val component: VerifiedPeersComponent) : Sheet
    }

    sealed interface Output {
        data object Back : Output
        data class OpenProfile(val chat: ChatId) : Output
    }

    fun interface Factory {
        operator fun invoke(componentContext: ComponentContext, onOutput: (Output) -> Unit): PrivacyComponent
    }
}
