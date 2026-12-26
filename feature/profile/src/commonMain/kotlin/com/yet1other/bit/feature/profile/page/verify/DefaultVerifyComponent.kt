package com.yet1other.bit.feature.profile.page.verify

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.value.Value
import com.arkivanov.decompose.value.operator.map
import com.arkivanov.essenty.lifecycle.subscribe
import com.arkivanov.mvikotlin.core.instancekeeper.getStore
import com.arkivanov.mvikotlin.extensions.coroutines.labels
import com.yet1other.bit.common.decompose.asValue
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.verify.VerificationRepository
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
import com.yet1other.bit.feature.verify.confirmCodeSlot
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal class DefaultVerifyComponent(
    componentContext: ComponentContext,
    storeFactory: VerifyStoreFactory,
    confirmCode: ConfirmCodeComponent.Factory,
    verification: VerificationRepository,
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

    override val dialogSlot: Value<ChildSlot<*, Dialog>> =
        confirmCodeSlot(key = "dialog", verification, confirmCode, dialog = Dialog::ConfirmCode, onAnswered = ::onAnswered)

    init {
        lifecycle.subscribe(
            onStart = { store.accept(VerifyStore.Intent.Started(true)) },
            onStop = { store.accept(VerifyStore.Intent.Started(false)) },
        )
    }

    private fun onAnswered(answer: ConfirmCodeComponent.Output.Answered) = store.accept(
        when (answer) {
            is ConfirmCodeComponent.Output.Matched -> VerifyStore.Intent.Answered(VerifyResult.VerifiedEachOther, answer.peer)
            is ConfirmCodeComponent.Output.Different ->
                VerifyStore.Intent.Answered(VerifyResult.CodesDifferent, answer.peer, markStays = answer.markStays)
            is ConfirmCodeComponent.Output.TooLate -> VerifyStore.Intent.Answered(VerifyResult.AnswerTooLate, answer.peer)
        },
    )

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
