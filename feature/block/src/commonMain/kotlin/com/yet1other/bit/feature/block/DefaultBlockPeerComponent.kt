package com.yet1other.bit.feature.block

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.common.decompose.coroutineScope
import com.yet1other.bit.domain.peer.BlockRepository
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.feature.block.BlockPeerComponent.Output
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.launch

internal class DefaultBlockPeerComponent(
    componentContext: ComponentContext,
    private val blocks: BlockRepository,
    private val peer: PeerId,
    nickname: String?,
    private val onOutput: (Output) -> Unit,
) : BlockPeerComponent, ComponentContext by componentContext {

    override val model: Value<BlockPeerComponent.Model> = MutableValue(BlockPeerComponent.Model(PeerName(nickname, peer.code)))

    private val scope = coroutineScope()

    /** Being stored: a second tap adds nothing, and Cancel could not take it back. */
    private var blocking = false

    override fun onBlockClicked() {
        if (blocking) return
        blocking = true
        scope.launch { onOutput(if (blocks.block(peer)) Output.Blocked else Output.NotSaved) }
    }

    override fun onCancelClicked() {
        if (!blocking) onOutput(Output.Cancelled)
    }
}

@Inject
internal class DefaultBlockPeerComponentFactory(private val blocks: BlockRepository) : BlockPeerComponent.Factory {
    override fun invoke(componentContext: ComponentContext, peer: PeerId, nickname: String?, onOutput: (Output) -> Unit): BlockPeerComponent =
        DefaultBlockPeerComponent(componentContext, blocks, peer, nickname, onOutput)
}
