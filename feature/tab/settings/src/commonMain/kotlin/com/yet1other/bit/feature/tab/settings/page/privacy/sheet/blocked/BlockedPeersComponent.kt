package com.yet1other.bit.feature.tab.settings.page.privacy.sheet.blocked

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.peer.PeerName
import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate

/**
 * The Blocked peers sheet (ADR-060): each peer with the day of the block and Unblock, or "No blocked peers." Somebody unblocked leaves
 * the list, and [notices] offers Undo.
 */
interface BlockedPeersComponent {
    /** The newest block first. */
    val model: Value<Model>

    val notices: Flow<Notice>

    fun onUnblockClicked(peer: PeerId)

    /** Of [Notice.Unblocked]: blocks them again. */
    fun onUndoClicked(peer: PeerId)

    fun onDismissed()

    /** [peers] is null until they are loaded. */
    data class Model(val peers: List<Item>?)

    data class Item(
        val peer: PeerId,
        val name: PeerName,
        val initial: String,
        val avatar: Avatar,
        /** "Blocked 25 Dec". */
        val since: LocalDate,
    )

    /** A snackbar over the sheet. */
    sealed interface Notice {
        /** "Alex unblocked", with Undo ([onUndoClicked]). */
        data class Unblocked(val peer: PeerId, val name: PeerName) : Notice

        /** The change could not be stored. */
        data object NotSaved : Notice
    }

    sealed interface Output {
        data object Dismissed : Output
    }

    fun interface Factory {
        operator fun invoke(componentContext: ComponentContext, onOutput: (Output) -> Unit): BlockedPeersComponent
    }
}
