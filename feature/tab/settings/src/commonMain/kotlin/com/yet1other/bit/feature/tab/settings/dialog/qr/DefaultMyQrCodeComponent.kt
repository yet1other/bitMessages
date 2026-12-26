package com.yet1other.bit.feature.tab.settings.dialog.qr

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.router.slot.SlotNavigation
import com.arkivanov.decompose.router.slot.activate
import com.arkivanov.decompose.router.slot.childSlot
import com.arkivanov.decompose.router.slot.dismiss
import com.arkivanov.decompose.value.Value
import com.arkivanov.mvikotlin.core.instancekeeper.getStore
import com.yet1other.bit.common.decompose.asValue
import com.yet1other.bit.common.decompose.combine
import com.yet1other.bit.common.decompose.coroutineScope
import com.yet1other.bit.domain.verify.VerificationRepository
import com.yet1other.bit.domain.verify.VerifyRequest
import com.yet1other.bit.feature.tab.settings.dialog.qr.MyQrCodeComponent.Dialog
import com.yet1other.bit.feature.tab.settings.dialog.qr.MyQrCodeComponent.Outcome
import com.yet1other.bit.feature.tab.settings.dialog.qr.mapper.toModel
import com.yet1other.bit.feature.tab.settings.dialog.qr.store.MyQrCodeStore
import com.yet1other.bit.feature.tab.settings.dialog.qr.store.MyQrCodeStoreFactory
import com.yet1other.bit.feature.verify.ConfirmCodeComponent
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.launch

internal class DefaultMyQrCodeComponent(
    componentContext: ComponentContext,
    storeFactory: MyQrCodeStoreFactory,
    private val confirmCode: ConfirmCodeComponent.Factory,
    verification: VerificationRepository,
    identity: Value<MyQrCodeComponent.Identity>,
    private val onClose: () -> Unit,
) : MyQrCodeComponent, ComponentContext by componentContext {

    private val store = instanceKeeper.getStore { storeFactory.create() }

    override val model: Value<MyQrCodeComponent.Model> = combine(store.asValue(), identity) { state, own -> state.toModel(own) }

    private val dialogNavigation = SlotNavigation<Question>()

    /** Never saved: a question is over long before a new process could ask it. */
    override val dialogSlot: Value<ChildSlot<*, Dialog>> = childSlot(
        source = dialogNavigation,
        serializer = null,
        key = "dialog",
        childFactory = { question, context -> Dialog.ConfirmCode(confirmCode(context, question.request, ::onAnswered)) },
    )

    init {
        coroutineScope().launch {
            verification.request.collect { if (it != null) dialogNavigation.activate(Question(it)) }
        }
    }

    private fun onAnswered(output: ConfirmCodeComponent.Output) {
        dialogNavigation.dismiss()
        val outcome = when (output) {
            is ConfirmCodeComponent.Output.Matched -> Outcome(Outcome.Kind.Verified, output.peer.name)
            is ConfirmCodeComponent.Output.Different -> Outcome(Outcome.Kind.Different, output.peer.name)
            is ConfirmCodeComponent.Output.TooLate -> Outcome(Outcome.Kind.TooLate, output.peer.name)
            ConfirmCodeComponent.Output.Gone -> return
        }
        store.accept(MyQrCodeStore.Intent.Answered(outcome))
    }

    override fun onShowCodeClicked() = store.accept(MyQrCodeStore.Intent.ShowCode)

    override fun onCloseClicked() = onClose()

    /** One question is one dialog, also when a name arrives and the request comes again. */
    private class Question(val request: VerifyRequest) {
        override fun equals(other: Any?): Boolean = other is Question && other.request.id == request.id

        override fun hashCode(): Int = request.id.hashCode()
    }
}

@Inject
internal class DefaultMyQrCodeComponentFactory(
    private val storeFactory: MyQrCodeStoreFactory,
    private val confirmCode: ConfirmCodeComponent.Factory,
    private val verification: VerificationRepository,
) : MyQrCodeComponent.Factory {
    override fun invoke(
        componentContext: ComponentContext,
        identity: Value<MyQrCodeComponent.Identity>,
        onClose: () -> Unit,
    ): MyQrCodeComponent = DefaultMyQrCodeComponent(componentContext, storeFactory, confirmCode, verification, identity, onClose)
}
