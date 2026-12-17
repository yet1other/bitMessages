package com.yet1other.bit.feature.tab.settings.page.backgrounds.store

import com.arkivanov.mvikotlin.core.store.Store
import com.yet1other.bit.domain.settings.ChatBackground

internal interface ChatBackgroundsStore : Store<ChatBackgroundsStore.Intent, ChatBackgroundsStore.State, Nothing> {

    sealed interface Intent {
        data class Set(val background: ChatBackground) : Intent
    }

    data class State(
        val current: ChatBackground = ChatBackground.None,
    )

    sealed interface Action {
        data object Observe : Action
    }

    sealed interface Msg {
        data class Loaded(val background: ChatBackground) : Msg
    }
}
