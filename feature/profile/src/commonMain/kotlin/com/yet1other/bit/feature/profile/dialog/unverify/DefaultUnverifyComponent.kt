package com.yet1other.bit.feature.profile.dialog.unverify

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.common.decompose.coroutineScope
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.domain.verify.VerificationRepository
import com.yet1other.bit.feature.profile.dialog.unverify.UnverifyComponent.Output
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.launch

internal class DefaultUnverifyComponent(
    componentContext: ComponentContext,
    private val verification: VerificationRepository,
    private val peer: PeerId,
    nickname: String?,
    private val onOutput: (Output) -> Unit,
) : UnverifyComponent, ComponentContext by componentContext {

    override val model: Value<UnverifyComponent.Model> = MutableValue(UnverifyComponent.Model(PeerName(nickname, peer.code)))

    private val scope = coroutineScope()

    /** Being stored: a second tap adds nothing, and Cancel could not take it back. */
    private var removing = false

    override fun onRemoveClicked() {
        if (removing) return
        removing = true
        scope.launch { onOutput(if (verification.unverify(peer)) Output.Removed else Output.NotSaved) }
    }

    override fun onCancelClicked() {
        if (!removing) onOutput(Output.Cancelled)
    }
}

@Inject
internal class DefaultUnverifyComponentFactory(private val verification: VerificationRepository) : UnverifyComponent.Factory {
    override fun invoke(componentContext: ComponentContext, peer: PeerId, nickname: String?, onOutput: (Output) -> Unit): UnverifyComponent =
        DefaultUnverifyComponent(componentContext, verification, peer, nickname, onOutput)
}
