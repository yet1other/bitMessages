package com.yet1other.bit.feature.profile.page.verify

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.feature.verify.ConfirmCodeComponent
import com.yet1other.bit.feature.verify.PersonToVerify
import kotlinx.coroutines.flow.Flow

/**
 * Verify a peer (Profile.dc.html scan states, Flow-verify, ADR-013): the mutual scan (Scan code / My code), the
 * camera permission, the safety number to compare, waiting for the peer with the check code, the question on
 * the scanned phone, and the results with their actions.
 *
 * "Scan any" (a QR code from Settings or People, no peer yet) is not here: this page always verifies one peer. Anybody can scan the code it
 * shows, though, so a result can be about somebody else ([Model.peer]). A new process starts at [Step.Scan]: no old code comes back.
 */
interface VerifyComponent {
    val model: Value<Model>

    /** The verification by safety number could not be stored. */
    val notSaved: Flow<Unit>

    /** [Dialog.ConfirmCode] opens when somebody scanned your code. */
    val dialogSlot: Value<ChildSlot<*, Dialog>>

    /** close in the top bar ("Close"). */
    fun onCloseClicked()

    /** The segmented button on [Step.Scan] and [Step.MyCode]. */
    fun onMethodSelected(method: Method)

    /** "Compare safety number instead", at [Step.Scan] in every state of the camera, and at [Step.MyCode] of a phone without one. */
    fun onCompareClicked()

    /** The camera found a QR code; [text] is what it holds, unchanged. Only [Step.Scan] takes it, and only one. */
    fun onCodeScanned(text: String)

    /** What the system says about the camera: at first, after its question, and again when the app comes back. */
    fun onCameraChanged(access: CameraAccess)

    fun onActionClicked(action: VerifyAction)

    data class Model(
        /** Who the step is about. */
        val peer: PersonToVerify,
        val step: Step,
        /** False on a phone without a camera: no Scan code / My code, the page opens on [Step.MyCode]. */
        val canScan: Boolean,
        /** The buttons under the step, primary first; Block in the error colour. */
        val actions: List<VerifyAction>,
    )

    sealed interface Step {
        /** Title "Verify Sam": the camera ("Point the camera at Sam's QR code.") and the compare link. */
        data class Scan(val camera: Camera) : Step

        /**
         * Title "My QR code": your QR ("Friends scan this code to verify you.", "The code changes every 30 seconds.")
         * and your fingerprint in 8 groups. [code] is null until there is one, and while nobody can see it.
         */
        data class MyCode(val code: ShownCode?) : Step

        /** Title "Compare safety number": "Compare this number with Sam. It is the same on both phones." */
        data class Compare(val number: SafetyNumberState) : Step

        /**
         * "Show this code to Sam:", the check code (2 groups of 4 hex), "Waiting for Sam to confirm…". [checkCode] is null while it is
         * computed: up to a second on a slow phone.
         */
        data class Waiting(val checkCode: List<String>?) : Step

        /** [other]: whose code it was, for [VerifyResult.OtherPerson]. */
        data class Result(
            val result: VerifyResult,
            val other: PeerName? = null,
            /** Somebody else than the person of the page is in it, maybe with the same nickname: every name goes with its code. */
            val withCodes: Boolean = false,
            /** [VerifyResult.CodesDifferent]: an earlier mark is still there, the phone could not remove it. */
            val markStays: Boolean = false,
        ) : Step
    }

    /** Its text is good for a minute, and once. */
    data class ShownCode(val qrText: String, val fingerprint: List<String>) {
        override fun toString(): String = "ShownCode(***)"
    }

    sealed interface SafetyNumberState {
        /** Slow on purpose. */
        data object Loading : SafetyNumberState

        /** This phone never had a session with them. */
        data object NoKeys : SafetyNumberState

        /** 12 groups of 5 digits ("Read them aloud in turns."). */
        data class Ready(val groups: List<String>) : SafetyNumberState
    }

    enum class Camera {
        /** Not known yet, or the system permission dialog is up. */
        Asking,
        Allowed,

        /** Refused: the camera area explains and offers the system settings (the UI opens them). */
        Refused,

        /** Allowed, but it does not open: another app has it, or it is broken. Try again says [CameraAccess.Allowed]. */
        Failed,
    }

    enum class CameraAccess {
        Allowed,
        Refused,

        /** The phone has no camera. */
        Missing,

        /** It did not open. */
        Failed,
    }

    enum class Method { ScanCode, MyCode }

    enum class VerifyResult {
        /** verified: "You and Sam verified each other." */
        VerifiedEachOther,

        /** gpp_bad: "Not verified. Sam saw a different code. This may not be Sam's phone." */
        TheySawDifferentCode,

        /** gpp_bad: "Not verified. The codes are different. This may not be Sam's phone." */
        CodesDifferent,

        /** verified: "You verified Sam. Sam must also tap They match on Sam's phone." */
        YouVerified,

        /** error: "The codes do not match. This may not be Sam's phone." */
        Mismatch,

        /** gpp_bad: the code belongs to somebody else ([Step.Result.other]). */
        OtherPerson,

        /** Not a code of this app, or of a newer version. */
        NotACode,

        /** Your own code. */
        Yours,

        /** No direct connection to their phone. */
        NotNear,

        /** The code was too old for their phone. */
        TooOld,

        /** They did not answer in a minute, or left. */
        NoAnswer,

        /** This phone could not store it. */
        NotStored,

        /** You blocked them. */
        Blocked,

        /** You answered their question, but it was over by then or could not be stored. */
        AnswerTooLate,
    }

    enum class VerifyAction {
        TheyMatch,
        TheyDoNotMatch,
        TryAgain,
        ShowMyCodeAgain,
        Cancel,
        Done,

        /** "Message Sam". */
        MessagePeer,

        /** "Block Sam", error colour. */
        BlockPeer,
    }

    sealed interface Dialog {
        class ConfirmCode(val component: ConfirmCodeComponent) : Dialog
    }

    sealed interface Output {
        /** Close, Cancel or Done. */
        data object Closed : Output

        /** Message Sam. */
        data object OpenChat : Output

        /** Block: the profile asks to confirm. Not always the one of the page: see [Model.peer]. */
        data class Block(val peer: PeerId, val nickname: String?) : Output
    }

    fun interface Factory {
        operator fun invoke(componentContext: ComponentContext, peer: PeerId, onOutput: (Output) -> Unit): VerifyComponent
    }
}
