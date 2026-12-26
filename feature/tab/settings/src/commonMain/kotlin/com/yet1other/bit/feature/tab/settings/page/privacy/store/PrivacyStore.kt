package com.yet1other.bit.feature.tab.settings.page.privacy.store

import com.arkivanov.mvikotlin.core.store.Store

internal interface PrivacyStore : Store<PrivacyStore.Intent, PrivacyStore.State, PrivacyStore.Label> {

    sealed interface Intent {
        data object ToggleReadReceipts : Intent
        data object ToggleTypingIndicator : Intent
        data object ToggleEraseSaved : Intent
    }

    data class State(
        val readReceipts: Boolean = true,
        val typingIndicator: Boolean = true,
        val eraseSaved: Boolean = true,
        /** How many peers are blocked. Null until it is loaded. */
        val blocked: Int? = null,
        /** How many are verified; null as [blocked]. */
        val verified: Int? = null,
    )

    sealed interface Label {
        /** The phone could not store the change; the state still shows what is stored. */
        data object NotSaved : Label
    }

    sealed interface Action {
        data object Observe : Action
    }

    sealed interface Msg {
        data class ReadReceiptsLoaded(val on: Boolean) : Msg
        data class TypingIndicatorLoaded(val on: Boolean) : Msg
        data class EraseSavedLoaded(val on: Boolean) : Msg
        data class BlockedLoaded(val count: Int) : Msg
        data class VerifiedLoaded(val count: Int) : Msg
    }
}
