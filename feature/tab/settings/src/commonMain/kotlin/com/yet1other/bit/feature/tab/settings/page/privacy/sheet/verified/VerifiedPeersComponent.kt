package com.yet1other.bit.feature.tab.settings.page.privacy.sheet.verified

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.peer.PeerName
import kotlinx.datetime.LocalDate

/** The Verified peers sheet (ADR-013): each with the day, or "No verified peers yet." A tap opens the profile, where the verification can be removed. */
interface VerifiedPeersComponent {
    /** The newest first. */
    val model: Value<Model>

    fun onPeerClicked(peer: PeerId)

    fun onDismissed()

    /** [peers] is null until they are loaded. */
    data class Model(val peers: List<Item>?)

    data class Item(
        val peer: PeerId,
        val name: PeerName,
        val initial: String,
        val avatar: Avatar,
        /** "Verified 25 Dec". */
        val since: LocalDate,
    )

    sealed interface Output {
        data object Dismissed : Output

        data class OpenProfile(val chat: ChatId) : Output
    }

    fun interface Factory {
        operator fun invoke(componentContext: ComponentContext, onOutput: (Output) -> Unit): VerifiedPeersComponent
    }
}
