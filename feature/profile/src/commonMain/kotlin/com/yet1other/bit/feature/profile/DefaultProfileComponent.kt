package com.yet1other.bit.feature.profile

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.router.slot.SlotNavigation
import com.arkivanov.decompose.router.slot.activate
import com.arkivanov.decompose.router.slot.childSlot
import com.arkivanov.decompose.router.slot.dismiss
import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.arkivanov.decompose.value.operator.map
import com.arkivanov.mvikotlin.core.instancekeeper.getStore
import com.arkivanov.mvikotlin.extensions.coroutines.labels
import com.yet1other.bit.common.decompose.asValue
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.feature.block.BlockPeerComponent
import com.yet1other.bit.feature.profile.ProfileComponent.Dialog
import com.yet1other.bit.feature.profile.ProfileComponent.Menu
import com.yet1other.bit.feature.profile.ProfileComponent.Output
import com.yet1other.bit.feature.profile.ProfileComponent.Page
import com.yet1other.bit.feature.profile.ProfileComponent.ProfileAction
import com.yet1other.bit.feature.profile.mapper.toModel
import com.yet1other.bit.feature.profile.store.ProfileStore
import com.yet1other.bit.feature.profile.store.ProfileStoreFactory
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.serialization.Serializable

/**
 * Who they are, their reach, Message, Block and Unblock. The menu and the verification page have no Default yet (M5, M10), so their slots
 * stay empty.
 */
internal class DefaultProfileComponent(
    componentContext: ComponentContext,
    storeFactory: ProfileStoreFactory,
    private val blockPeer: BlockPeerComponent.Factory,
    private val chat: ChatId,
    private val onOutput: (Output) -> Unit,
) : ProfileComponent, ComponentContext by componentContext {

    private val store = instanceKeeper.getStore { storeFactory.create(chat) }

    override val model: Value<ProfileComponent.Model> = store.asValue().map { it.toModel() }

    override val menuSlot: Value<ChildSlot<*, Menu>> = MutableValue(ChildSlot<Any, Menu>())

    private val dialogNavigation = SlotNavigation<DialogConfig>()

    override val dialogSlot: Value<ChildSlot<*, Dialog>> = childSlot(
        source = dialogNavigation,
        serializer = DialogConfig.serializer(),
        key = "dialog",
        handleBackButton = true,
        childFactory = ::dialog,
    )

    /** What the dialog says; the store says it for Unblock. */
    private val blockNotSaved = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    override val notSaved: Flow<Unit> = merge(
        blockNotSaved,
        store.labels.map { label ->
            when (label) {
                ProfileStore.Label.NotSaved -> Unit
            }
        },
    )

    override val pageSlot: Value<ChildSlot<*, Page>> = MutableValue(ChildSlot<Any, Page>())

    override fun onBackClicked() = onOutput(Output.Back)

    override fun onActionClicked(action: ProfileAction) {
        val button = model.value.actions.firstOrNull { it.action == action } ?: return
        if (!button.enabled) return
        when (action) {
            ProfileAction.Message -> onOutput(Output.OpenChat(chat))
            ProfileAction.Favorite, ProfileAction.Verify -> Unit
        }
    }

    override fun onFastTransferClicked() = Unit

    override fun onBlockClicked() {
        val peer = store.state.header?.peer ?: return
        if (peer.blocked) store.accept(ProfileStore.Intent.Unblock) else dialogNavigation.activate(DialogConfig.Block(peer.id, peer.nickname))
    }

    private fun dialog(config: DialogConfig, context: ComponentContext): Dialog =
        when (config) {
            is DialogConfig.Block -> Dialog.Block(
                blockPeer(context, config.peer, config.nickname) { output ->
                    dialogNavigation.dismiss()
                    if (output == BlockPeerComponent.Output.NotSaved) blockNotSaved.tryEmit(Unit)
                },
            )
        }

    override fun onMoreClicked() = Unit

    @Serializable
    private sealed interface DialogConfig {
        @Serializable
        data class Block(val peer: PeerId, val nickname: String?) : DialogConfig
    }
}

@Inject
internal class DefaultProfileComponentFactory(
    private val storeFactory: ProfileStoreFactory,
    private val blockPeer: BlockPeerComponent.Factory,
) : ProfileComponent.Factory {
    override fun invoke(componentContext: ComponentContext, chat: ChatId, onOutput: (Output) -> Unit): ProfileComponent =
        DefaultProfileComponent(componentContext, storeFactory, blockPeer, chat, onOutput)
}
