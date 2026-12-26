package com.yet1other.bit.feature.profile

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.router.slot.SlotNavigation
import com.arkivanov.decompose.router.slot.activate
import com.arkivanov.decompose.router.slot.childSlot
import com.arkivanov.decompose.router.slot.dismiss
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
import com.yet1other.bit.feature.profile.dialog.unverify.UnverifyComponent
import com.yet1other.bit.feature.profile.mapper.toModel
import com.yet1other.bit.feature.profile.menu.more.ProfileMenuComponent
import com.yet1other.bit.feature.profile.menu.more.ProfileMenuComponent.ProfileMenuItem
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent
import com.yet1other.bit.feature.profile.store.ProfileStore
import com.yet1other.bit.feature.profile.store.ProfileStoreFactory
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.serialization.Serializable

/**
 * Who they are, their reach, Message, Verify, Block and Unblock. The menu is there for a verified peer: Remove verification.
 */
internal class DefaultProfileComponent(
    componentContext: ComponentContext,
    storeFactory: ProfileStoreFactory,
    private val blockPeer: BlockPeerComponent.Factory,
    private val verify: VerifyComponent.Factory,
    private val moreMenu: ProfileMenuComponent.Factory,
    private val unverify: UnverifyComponent.Factory,
    private val chat: ChatId,
    private val onOutput: (Output) -> Unit,
) : ProfileComponent, ComponentContext by componentContext {

    private val store = instanceKeeper.getStore { storeFactory.create(chat) }

    override val model: Value<ProfileComponent.Model> = store.asValue().map { it.toModel() }

    private val menuNavigation = SlotNavigation<MenuConfig>()

    override val menuSlot: Value<ChildSlot<*, Menu>> = childSlot(
        source = menuNavigation,
        serializer = MenuConfig.serializer(),
        key = "menu",
        handleBackButton = true,
        childFactory = { _, context -> Menu.More(moreMenu(context, listOf(ProfileMenuItem.RemoveVerification), ::onMenuOutput)) },
    )

    private val dialogNavigation = SlotNavigation<DialogConfig>()

    override val dialogSlot: Value<ChildSlot<*, Dialog>> = childSlot(
        source = dialogNavigation,
        serializer = DialogConfig.serializer(),
        key = "dialog",
        handleBackButton = true,
        childFactory = ::dialog,
    )

    /** What a dialog says; the store says it for Unblock. */
    private val dialogNotSaved = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    override val notSaved: Flow<Unit> = merge(
        dialogNotSaved,
        store.labels.map { label ->
            when (label) {
                ProfileStore.Label.NotSaved -> Unit
            }
        },
    )

    private val pageNavigation = SlotNavigation<PageConfig>()

    override val pageSlot: Value<ChildSlot<*, Page>> = childSlot(
        source = pageNavigation,
        serializer = PageConfig.serializer(),
        key = "page",
        handleBackButton = true,
        childFactory = ::page,
    )

    override fun onBackClicked() = onOutput(Output.Back)

    override fun onActionClicked(action: ProfileAction) {
        val button = model.value.actions.firstOrNull { it.action == action } ?: return
        if (!button.enabled) return
        when (action) {
            ProfileAction.Message -> onOutput(Output.OpenChat(chat))
            ProfileAction.Verify -> store.state.header?.peer?.let { pageNavigation.activate(PageConfig.Verify(it.id)) }
            ProfileAction.Favorite -> Unit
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
                    if (output == BlockPeerComponent.Output.NotSaved) dialogNotSaved.tryEmit(Unit)
                },
            )
            is DialogConfig.Unverify -> Dialog.Unverify(
                unverify(context, config.peer, config.nickname) { output ->
                    dialogNavigation.dismiss()
                    if (output == UnverifyComponent.Output.NotSaved) dialogNotSaved.tryEmit(Unit)
                },
            )
        }

    private fun page(config: PageConfig, context: ComponentContext): Page =
        when (config) {
            is PageConfig.Verify -> Page.Verify(verify(context, config.peer, ::onVerifyOutput))
        }

    private fun onVerifyOutput(output: VerifyComponent.Output) {
        pageNavigation.dismiss()
        when (output) {
            VerifyComponent.Output.Closed -> Unit
            VerifyComponent.Output.OpenChat -> onOutput(Output.OpenChat(chat))
            is VerifyComponent.Output.Block -> dialogNavigation.activate(DialogConfig.Block(output.peer, output.nickname))
        }
    }

    override fun onMoreClicked() {
        if (model.value.hasMenu) menuNavigation.activate(MenuConfig.More)
    }

    private fun onMenuOutput(output: ProfileMenuComponent.Output) {
        menuNavigation.dismiss()
        when (output) {
            is ProfileMenuComponent.Output.ItemClicked -> when (output.item) {
                ProfileMenuItem.RemoveVerification ->
                    store.state.header?.peer?.let { dialogNavigation.activate(DialogConfig.Unverify(it.id, it.nickname)) }
                ProfileMenuItem.UnpairFastTransfer -> Unit
            }
            ProfileMenuComponent.Output.Dismissed -> Unit
        }
    }

    @Serializable
    private sealed interface MenuConfig {
        @Serializable
        data object More : MenuConfig
    }

    /** Only who: a new process starts the verification from the beginning. */
    @Serializable
    private sealed interface PageConfig {
        @Serializable
        data class Verify(val peer: PeerId) : PageConfig
    }

    @Serializable
    private sealed interface DialogConfig {
        @Serializable
        data class Block(val peer: PeerId, val nickname: String?) : DialogConfig

        @Serializable
        data class Unverify(val peer: PeerId, val nickname: String?) : DialogConfig
    }
}

@Inject
internal class DefaultProfileComponentFactory(
    private val storeFactory: ProfileStoreFactory,
    private val blockPeer: BlockPeerComponent.Factory,
    private val verify: VerifyComponent.Factory,
    private val moreMenu: ProfileMenuComponent.Factory,
    private val unverify: UnverifyComponent.Factory,
) : ProfileComponent.Factory {
    override fun invoke(componentContext: ComponentContext, chat: ChatId, onOutput: (Output) -> Unit): ProfileComponent =
        DefaultProfileComponent(componentContext, storeFactory, blockPeer, verify, moreMenu, unverify, chat, onOutput)
}
