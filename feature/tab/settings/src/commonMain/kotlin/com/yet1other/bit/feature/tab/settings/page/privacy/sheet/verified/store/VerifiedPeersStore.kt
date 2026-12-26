package com.yet1other.bit.feature.tab.settings.page.privacy.sheet.verified.store

import com.arkivanov.mvikotlin.core.store.Store
import com.yet1other.bit.domain.verify.VerifiedPeer

/** Only shows: a verification is removed in the profile, with a question. */
internal interface VerifiedPeersStore : Store<Nothing, VerifiedPeersStore.State, Nothing> {

    /** Null until they are loaded. */
    data class State(val verified: List<VerifiedPeer>? = null)

    sealed interface Action {
        data object Observe : Action
    }

    sealed interface Msg {
        data class Loaded(val verified: List<VerifiedPeer>) : Msg
    }
}
