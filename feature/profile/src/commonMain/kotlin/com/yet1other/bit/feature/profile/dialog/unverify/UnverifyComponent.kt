package com.yet1other.bit.feature.profile.dialog.unverify

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.peer.PeerName

/** "Remove verification?" (ADR-013): on this phone only, and nobody is told. The profile closes it on every [Output]. */
interface UnverifyComponent {
    val model: Value<Model>

    fun onRemoveClicked()

    /** Cancel, the scrim or back. */
    fun onCancelClicked()

    data class Model(val name: PeerName)

    sealed interface Output {
        data object Removed : Output

        /** The phone could not store it: they are still verified. */
        data object NotSaved : Output

        data object Cancelled : Output
    }

    fun interface Factory {
        operator fun invoke(componentContext: ComponentContext, peer: PeerId, nickname: String?, onOutput: (Output) -> Unit): UnverifyComponent
    }
}
