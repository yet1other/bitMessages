package com.yet1other.bit.feature.profile.store

import com.arkivanov.mvikotlin.core.store.Store
import com.yet1other.bit.domain.chat.ChatHeader

/** The peer of one private chat, as `ChatRepository.chat(id)` knows it (code and reach; M5 brings `PeerRepository`). */
internal interface ProfileStore : Store<ProfileStore.Intent, ProfileStore.State, ProfileStore.Label> {

    sealed interface Intent {
        /** Nothing when the peer is not blocked. */
        data object Unblock : Intent
    }

    /** [header]: null until it loads, and if the chat is gone. */
    data class State(val header: ChatHeader? = null)

    sealed interface Label {
        /** The phone could not store it; the state still shows what is stored. */
        data object NotSaved : Label
    }

    sealed interface Action {
        data object Observe : Action
    }

    sealed interface Msg {
        data class HeaderLoaded(val header: ChatHeader?) : Msg
    }
}
