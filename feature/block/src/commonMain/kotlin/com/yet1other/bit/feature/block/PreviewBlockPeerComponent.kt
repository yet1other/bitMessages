package com.yet1other.bit.feature.block

import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.feature.block.BlockPeerComponent.Output

/** For Compose previews and UI tests. */
class PreviewBlockPeerComponent(
    name: PeerName = PeerName("Sam", "7C41"),
    private val onOutput: (Output) -> Unit = {},
) : BlockPeerComponent {

    override val model: Value<BlockPeerComponent.Model> = MutableValue(BlockPeerComponent.Model(name))

    override fun onBlockClicked() = onOutput(Output.Blocked)

    override fun onCancelClicked() = onOutput(Output.Cancelled)
}
