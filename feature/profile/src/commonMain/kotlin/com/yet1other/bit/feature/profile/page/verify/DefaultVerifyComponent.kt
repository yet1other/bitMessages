package com.yet1other.bit.feature.profile.page.verify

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
import com.yet1other.bit.common.decompose.coroutineScope
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.verify.VerificationRepository
import com.yet1other.bit.domain.verify.VerifyRequest
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.CameraAccess
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.Dialog
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.Method
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.Output
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.VerifyAction
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.VerifyResult
import com.yet1other.bit.feature.profile.page.verify.mapper.toModel
import com.yet1other.bit.feature.profile.page.verify.store.VerifyStore
import com.yet1other.bit.feature.profile.page.verify.store.VerifyStoreFactory
import com.yet1other.bit.feature.verify.ConfirmCodeComponent
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

internal class DefaultVerifyComponent(
    componentContext: ComponentContext,
    storeFactory: VerifyStoreFactory,
    private val confirmCode: ConfirmCodeComponent.Factory,
    private val verification: VerificationRepository,
    private val peer: PeerId,
    private val onOutput: (Output) -> Unit,
) : VerifyComponent, ComponentContext by componentContext {

    private val store = instanceKeeper.getStore { storeFactory.create(peer) }

    override val model: Value<VerifyComponent.Model> = store.asValue().map { it.toModel() }

    override val notSaved: Flow<Unit> = store.labels.map { label ->
        when (label) {
            VerifyStore.Label.NotSaved -> Unit
        }
    }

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
        when (output) {
            is ConfirmCodeComponent.Output.Matched -> store.accept(VerifyStore.Intent.Answered(VerifyResult.VerifiedEachOther, output.peer))
            is ConfirmCodeComponent.Output.Different -> store.accept(VerifyStore.Intent.Answered(VerifyResult.CodesDifferent, output.peer))
            is ConfirmCodeComponent.Output.TooLate -> store.accept(VerifyStore.Intent.Answered(VerifyResult.AnswerTooLate, output.peer))
            ConfirmCodeComponent.Output.Gone -> Unit
        }
    }

    override fun onCloseClicked() = onOutput(Output.Closed)

    override fun onMethodSelected(method: Method) = store.accept(
        when (method) {
            Method.ScanCode -> VerifyStore.Intent.Scan
            Method.MyCode -> VerifyStore.Intent.ShowMyCode
        },
    )

    override fun onCompareClicked() = store.accept(VerifyStore.Intent.Compare)

    /** The camera still runs behind the question, which comes first. */
    override fun onCodeScanned(text: String) {
        if (dialogSlot.value.child == null) store.accept(VerifyStore.Intent.CodeScanned(text))
    }

    override fun onCameraChanged(access: CameraAccess) = store.accept(VerifyStore.Intent.CameraChanged(access))

    override fun onActionClicked(action: VerifyAction) {
        val now = model.value
        if (action !in now.actions) return
        when (action) {
            VerifyAction.TheyMatch -> store.accept(VerifyStore.Intent.NumbersMatch)
            VerifyAction.TheyDoNotMatch -> store.accept(VerifyStore.Intent.NumbersDiffer)
            VerifyAction.TryAgain -> store.accept(VerifyStore.Intent.Scan)
            VerifyAction.ShowMyCodeAgain -> store.accept(VerifyStore.Intent.ShowMyCode)
            VerifyAction.Cancel, VerifyAction.Done -> onOutput(Output.Closed)
            VerifyAction.MessagePeer -> onOutput(Output.OpenChat)
            VerifyAction.BlockPeer -> {
                val about = (store.state.step as? VerifyStore.Step.Result)?.about
                onOutput(Output.Block(about?.id ?: peer, now.peer.name.nickname))
            }
        }
    }

    /** One question is one dialog, also when a name arrives and the request comes again. */
    private class Question(val request: VerifyRequest) {
        override fun equals(other: Any?): Boolean = other is Question && other.request.id == request.id

        override fun hashCode(): Int = request.id.hashCode()
    }
}

@Inject
internal class DefaultVerifyComponentFactory(
    private val storeFactory: VerifyStoreFactory,
    private val confirmCode: ConfirmCodeComponent.Factory,
    private val verification: VerificationRepository,
) : VerifyComponent.Factory {
    override fun invoke(componentContext: ComponentContext, peer: PeerId, onOutput: (Output) -> Unit): VerifyComponent =
        DefaultVerifyComponent(componentContext, storeFactory, confirmCode, verification, peer, onOutput)
}
