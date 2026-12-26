package com.yet1other.bit.feature.tab.settings.page.network.store

import com.arkivanov.mvikotlin.core.store.Store

internal interface NetworkStore : Store<NetworkStore.Intent, NetworkStore.State, NetworkStore.Label> {

    sealed interface Intent {
        data object ToggleBackground : Intent
    }

    data class State(val background: Boolean = true)

    sealed interface Label {
        /** The phone could not store the change; the state still shows what is stored. */
        data object NotSaved : Label
    }

    sealed interface Action {
        data object Observe : Action
    }

    sealed interface Msg {
        data class BackgroundLoaded(val on: Boolean) : Msg
    }
}
