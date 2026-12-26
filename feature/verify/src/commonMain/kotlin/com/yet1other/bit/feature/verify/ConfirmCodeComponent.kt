package com.yet1other.bit.feature.verify

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.peer.Peer
import com.yet1other.bit.domain.verify.VerifyRequest

/**
 * The question on the phone whose code was scanned (ADR-013; Profile.dc.html "scanned-confirm"): "Sam scanned your code.", who it is with
 * the start of the fingerprint, the check code, then "Codes are different" and "Codes match". Every screen that shows your code asks it, in a
 * dialog slot of its own ([confirmCodeSlot]): one component is one question.
 */
interface ConfirmCodeComponent {
    val model: Value<Model>

    fun onMatchClicked()

    fun onDifferentClicked()

    data class Model(
        /** Who scanned your code. */
        val peer: PersonToVerify,
        /** 2 groups of 4 hex ("A7F3", "09C2"); the screen reader spells each character. */
        val checkCode: List<String>,
        /** False for the first second: a tap that was meant for something else, the question before this one too, must not answer. */
        val ready: Boolean = true,
        /** The answer is on its way: another tap does nothing. */
        val answering: Boolean = false,
    ) {
        val canAnswer: Boolean get() = ready && !answering
    }

    sealed interface Output {
        sealed interface Answered : Output {
            val peer: Peer
        }

        /** They are verified on this phone. */
        data class Matched(override val peer: Peer) : Answered

        /**
         * The user saw two codes, so this warns also when the answer came too late. They are not verified, whatever was before; only with
         * [markStays] the phone could not take an earlier mark back.
         */
        data class Different(override val peer: Peer, val markStays: Boolean = false) : Answered

        /** "Codes match", but it was over by then or could not be stored: nothing changed. */
        data class TooLate(override val peer: Peer) : Answered

        /** Over without an answer: the minute, a block, no connection any more. */
        data object Gone : Output
    }

    fun interface Factory {
        operator fun invoke(componentContext: ComponentContext, request: VerifyRequest, onOutput: (Output) -> Unit): ConfirmCodeComponent
    }
}
