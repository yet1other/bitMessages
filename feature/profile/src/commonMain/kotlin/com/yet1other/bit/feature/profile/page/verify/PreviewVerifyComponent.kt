package com.yet1other.bit.feature.profile.page.verify

import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.Camera
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.CameraAccess
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.Dialog
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.Method
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.Output
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.SafetyNumberState
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.ShownCode
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.Step
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.VerifyAction
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.VerifyResult
import com.yet1other.bit.feature.profile.page.verify.mapper.actions
import com.yet1other.bit.feature.profile.previewSlot
import com.yet1other.bit.feature.verify.ConfirmCodeComponent
import com.yet1other.bit.feature.verify.PreviewConfirmCodeComponent
import com.yet1other.bit.feature.verify.PreviewConfirmCodeComponent.Companion.CHECK_CODE
import com.yet1other.bit.feature.verify.PreviewConfirmCodeComponent.Companion.SAM
import com.yet1other.bit.feature.verify.toVerify
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * For Compose previews and UI tests: verifying Sam K. [step] is where it starts, [confirm] opens the question of the scanned phone. The
 * camera is never on: a test has none. The intents walk the flow (a scan waits for Sam, "They match" verifies, the question gives a result).
 */
class PreviewVerifyComponent(
    step: Step = Step.Scan(Camera.Asking),
    confirm: Boolean = false,
    private val onOutput: (Output) -> Unit = {},
) : VerifyComponent {

    private val current = MutableValue(modelOf(step))
    override val model: Value<VerifyComponent.Model> = current
    override val notSaved: Flow<Unit> = emptyFlow()

    private val dialogs = MutableValue<ChildSlot<Any, Dialog>>(ChildSlot())
    override val dialogSlot: Value<ChildSlot<*, Dialog>> = dialogs

    init {
        if (confirm) openConfirm()
    }

    override fun onCloseClicked() = onOutput(Output.Closed)

    override fun onMethodSelected(method: Method) =
        go(
            when (method) {
                Method.ScanCode -> Step.Scan(Camera.Asking)
                Method.MyCode -> MY_CODE
            },
        )

    override fun onCompareClicked() = go(COMPARE)

    override fun onCodeScanned(text: String) {
        if (current.value.step is Step.Scan) go(Step.Waiting(CHECK_CODE))
    }

    override fun onCameraChanged(access: CameraAccess) = Unit

    override fun onActionClicked(action: VerifyAction) {
        when (action) {
            VerifyAction.TheyMatch -> go(Step.Result(VerifyResult.YouVerified))
            VerifyAction.TheyDoNotMatch -> go(Step.Result(VerifyResult.Mismatch))
            VerifyAction.TryAgain -> go(Step.Scan(Camera.Asking))
            VerifyAction.ShowMyCodeAgain -> go(MY_CODE)
            VerifyAction.Cancel, VerifyAction.Done -> onOutput(Output.Closed)
            VerifyAction.MessagePeer -> onOutput(Output.OpenChat)
            VerifyAction.BlockPeer -> onOutput(Output.Block(SAM.id, SAM.nickname))
        }
    }

    private fun openConfirm() {
        val confirm = PreviewConfirmCodeComponent { output ->
            dialogs.value = ChildSlot()
            when (output) {
                is ConfirmCodeComponent.Output.Matched -> go(Step.Result(VerifyResult.VerifiedEachOther))
                is ConfirmCodeComponent.Output.Different -> go(Step.Result(VerifyResult.CodesDifferent))
                is ConfirmCodeComponent.Output.TooLate -> go(Step.Result(VerifyResult.AnswerTooLate))
                ConfirmCodeComponent.Output.Gone -> Unit
            }
        }
        dialogs.value = previewSlot(Dialog.ConfirmCode(confirm))
    }

    private fun go(step: Step) {
        current.value = modelOf(step)
    }

    private fun modelOf(step: Step) = VerifyComponent.Model(SAM.toVerify(), step, canScan = true, actions = step.actions())

    companion object {
        val COMPARE: Step.Compare = Step.Compare(
            SafetyNumberState.Ready(
                listOf("37281", "04619", "88213", "59034", "12877", "60452", "93310", "47586", "21094", "75638", "04129", "66371"),
            ),
        )

        val MY_CODE: Step.MyCode = Step.MyCode(
            ShownCode(
                // As long as a real one: 222 characters.
                qrText = "BM1:" + "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ \$%*+-./:".repeat(5).take(218),
                fingerprint = listOf("3F2A", "9C1E", "77B0", "D45A", "0E8C", "21F7", "B9A3", "6D0C"),
            ),
        )

        val WAITING: Step.Waiting = Step.Waiting(CHECK_CODE)

        /** Whose code it was, for [VerifyResult.OtherPerson]. */
        val NINO: PeerName = PeerName("Nino", "1B09")
    }
}
