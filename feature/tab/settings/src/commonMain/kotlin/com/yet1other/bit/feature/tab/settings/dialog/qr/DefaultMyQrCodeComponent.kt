package com.yet1other.bit.feature.tab.settings.dialog.qr

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.router.slot.SlotNavigation
import com.arkivanov.decompose.router.slot.activate
import com.arkivanov.decompose.router.slot.childSlot
import com.arkivanov.decompose.router.slot.dismiss
import com.arkivanov.decompose.value.Value
import com.arkivanov.essenty.lifecycle.subscribe
import com.arkivanov.mvikotlin.core.instancekeeper.getStore
import com.yet1other.bit.common.decompose.asValue
import com.yet1other.bit.common.decompose.combine
import com.yet1other.bit.domain.verify.VerificationRepository
import com.yet1other.bit.feature.block.BlockPeerComponent
import com.yet1other.bit.feature.tab.settings.dialog.qr.MyQrCodeComponent.Dialog
import com.yet1other.bit.feature.tab.settings.dialog.qr.MyQrCodeComponent.Outcome
import com.yet1other.bit.feature.tab.settings.dialog.qr.mapper.toModel
import com.yet1other.bit.feature.tab.settings.dialog.qr.store.MyQrCodeStore
import com.yet1other.bit.feature.tab.settings.dialog.qr.store.MyQrCodeStoreFactory
import com.yet1other.bit.feature.verify.ConfirmCodeComponent
import com.yet1other.bit.feature.verify.confirmCodeSlot
import dev.zacsweers.metro.Inject

internal class DefaultMyQrCodeComponent(
    componentContext: ComponentContext,
    storeFactory: MyQrCodeStoreFactory,
    confirmCode: ConfirmCodeComponent.Factory,
    private val blockPeer: BlockPeerComponent.Factory,
    verification: VerificationRepository,
    identity: Value<MyQrCodeComponent.Identity>,
    private val onClose: () -> Unit,
) : MyQrCodeComponent, ComponentContext by componentContext {

    private val store = instanceKeeper.getStore { storeFactory.create() }

    override val model: Value<MyQrCodeComponent.Model> = combine(store.asValue(), identity) { state, own -> state.toModel(own) }

    override val dialogSlot: Value<ChildSlot<*, Dialog>> =
        confirmCodeSlot(key = "dialog", verification, confirmCode, dialog = Dialog::ConfirmCode, onAnswered = ::onAnswered)

    private val blockNavigation = SlotNavigation<Outcome>()

    /** Never saved, as the [Outcome] it is about. */
    override val blockSlot: Value<ChildSlot<*, BlockPeerComponent>> = childSlot(
        source = blockNavigation,
        serializer = null,
        key = "block",
        childFactory = { about, context -> blockPeer(context, about.peer, about.name.nickname) { onBlockOutput(about, it) } },
    )

    init {
        lifecycle.subscribe(
            onStart = { store.accept(MyQrCodeStore.Intent.Started(true)) },
            onStop = { store.accept(MyQrCodeStore.Intent.Started(false)) },
        )
    }

    private fun onAnswered(answer: ConfirmCodeComponent.Output.Answered) {
        val kind = when (answer) {
            is ConfirmCodeComponent.Output.Matched -> Outcome.Kind.Verified
            is ConfirmCodeComponent.Output.Different -> if (answer.markStays) Outcome.Kind.DifferentMarkStays else Outcome.Kind.Different
            is ConfirmCodeComponent.Output.TooLate -> Outcome.Kind.TooLate
        }
        store.accept(MyQrCodeStore.Intent.OutcomeChanged(Outcome(kind, answer.peer.id, answer.peer.name)))
    }

    private fun onBlockOutput(about: Outcome, output: BlockPeerComponent.Output) {
        blockNavigation.dismiss()
        when (output) {
            BlockPeerComponent.Output.Blocked -> store.accept(MyQrCodeStore.Intent.OutcomeChanged(about.copy(kind = Outcome.Kind.Blocked)))
            BlockPeerComponent.Output.NotSaved -> store.accept(MyQrCodeStore.Intent.OutcomeChanged(about.copy(blockNotSaved = true)))
            BlockPeerComponent.Output.Cancelled -> Unit
        }
    }

    override fun onBlockClicked() {
        model.value.outcome?.takeIf { it.canBlock }?.let { blockNavigation.activate(it) }
    }

    override fun onShowCodeClicked() = store.accept(MyQrCodeStore.Intent.ShowCode)

    override fun onCloseClicked() = onClose()
}

@Inject
internal class DefaultMyQrCodeComponentFactory(
    private val storeFactory: MyQrCodeStoreFactory,
    private val confirmCode: ConfirmCodeComponent.Factory,
    private val blockPeer: BlockPeerComponent.Factory,
    private val verification: VerificationRepository,
) : MyQrCodeComponent.Factory {
    override fun invoke(
        componentContext: ComponentContext,
        identity: Value<MyQrCodeComponent.Identity>,
        onClose: () -> Unit,
    ): MyQrCodeComponent =
        DefaultMyQrCodeComponent(componentContext, storeFactory, confirmCode, blockPeer, verification, identity, onClose)
}
