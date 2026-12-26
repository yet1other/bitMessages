package com.yet1other.bit.feature.profile.dialog.unverify

import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.feature.profile.dialog.unverify.UnverifyComponent.Output

/** For Compose previews and UI tests. */
class PreviewUnverifyComponent(private val onOutput: (Output) -> Unit = {}) : UnverifyComponent {

    override val model: Value<UnverifyComponent.Model> = MutableValue(UnverifyComponent.Model(PeerName("Sam K.", "7C41")))

    override fun onRemoveClicked() = onOutput(Output.Removed)

    override fun onCancelClicked() = onOutput(Output.Cancelled)
}
