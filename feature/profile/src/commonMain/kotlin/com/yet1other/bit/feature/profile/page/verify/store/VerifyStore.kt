package com.yet1other.bit.feature.profile.page.verify.store

import com.arkivanov.mvikotlin.core.store.Store
import com.yet1other.bit.domain.peer.Peer
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.verify.CheckCode
import com.yet1other.bit.domain.verify.MyCode
import com.yet1other.bit.domain.verify.SafetyNumber
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.CameraAccess
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.VerifyResult

/** One verification of one peer. Nothing of it is kept over a new process, and nothing is logged. */
internal interface VerifyStore : Store<VerifyStore.Intent, VerifyStore.State, VerifyStore.Label> {

    sealed interface Intent {
        /** Scan the code; without a camera the own code instead. */
        data object Scan : Intent
        data object ShowMyCode : Intent
        data object Compare : Intent
        data class CameraChanged(val access: CameraAccess) : Intent
        data class CodeScanned(val text: String) : Intent
        data object NumbersMatch : Intent
        data object NumbersDiffer : Intent

        /** The user answered the question of [peer], who scanned the code of this phone. */
        data class Answered(val result: VerifyResult, val peer: Peer, val markStays: Boolean = false) : Intent

        /** Whether the page is on screen; not so behind another tab. */
        data class Started(val started: Boolean) : Intent
    }

    data class State(
        val id: PeerId,
        /** Null until it is read. */
        val peer: Peer? = null,
        val step: Step = Step.Scan,
        /** Null until the system said. */
        val camera: CameraAccess? = null,
        /** Only at [Step.MyCode] while somebody can see it. */
        val myCode: MyCode? = null,
    )

    sealed interface Step {
        data object Scan : Step
        data object MyCode : Step

        /** [loaded] with no [number]: this phone does not have their keys. */
        data class Compare(val loaded: Boolean = false, val number: SafetyNumber? = null) : Step
        data class Waiting(val checkCode: CheckCode? = null) : Step

        /** [about]: null for the peer of the page. [other]: of [VerifyResult.OtherPerson]. */
        data class Result(
            val result: VerifyResult,
            val about: Peer? = null,
            val other: Peer? = null,
            val markStays: Boolean = false,
        ) : Step
    }

    sealed interface Label {
        /** They are not verified. */
        data object NotSaved : Label
    }

    sealed interface Action {
        data object Observe : Action
    }

    sealed interface Msg {
        data class PeerLoaded(val peer: Peer) : Msg
        data class CameraKnown(val access: CameraAccess) : Msg
        data class StepChanged(val step: Step) : Msg
        data class MyCodeChanged(val code: MyCode?) : Msg
    }
}
