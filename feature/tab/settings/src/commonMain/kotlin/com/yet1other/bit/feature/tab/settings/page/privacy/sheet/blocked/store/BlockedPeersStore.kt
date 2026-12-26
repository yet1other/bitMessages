package com.yet1other.bit.feature.tab.settings.page.privacy.sheet.blocked.store

import com.arkivanov.mvikotlin.core.store.Store
import com.yet1other.bit.domain.peer.BlockedPeer
import com.yet1other.bit.domain.peer.Peer
import com.yet1other.bit.domain.peer.PeerId

internal interface BlockedPeersStore : Store<BlockedPeersStore.Intent, BlockedPeersStore.State, BlockedPeersStore.Label> {

    sealed interface Intent {
        data class Unblock(val peer: PeerId) : Intent
        data class BlockAgain(val peer: PeerId) : Intent
    }

    /** Null until they are loaded. */
    data class State(val blocked: List<BlockedPeer>? = null)

    sealed interface Label {
        data class Unblocked(val peer: Peer) : Label
        data object NotSaved : Label
    }

    sealed interface Action {
        data object Observe : Action
    }

    sealed interface Msg {
        data class Loaded(val blocked: List<BlockedPeer>) : Msg
    }
}
