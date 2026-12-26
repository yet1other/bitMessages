package com.yet1other.bit.feature.verify

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.peer.Peer
import com.yet1other.bit.domain.verify.VerifyRequest

/**
 * The question on the phone whose code was scanned (ADR-013; Profile.dc.html "scanned-confirm"): "Sam scanned your code.", who it is with
 * the start of the fingerprint, the check code, then "Codes are different" and "Codes match". Every screen that shows your code asks it: it
 * keeps this in its own dialog slot, opens it for each new `VerificationRepository.request` and closes it on every [Output].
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
        /** The answer is on its way: another tap does nothing. */
        val answering: Boolean = false,
    )

    sealed interface Output {
        /** They are verified on this phone. */
        data class Matched(val peer: Peer) : Output

        data class Different(val peer: Peer) : Output

        /** Answered, but it was over by then or could not be stored: nothing changed. */
        data class TooLate(val peer: Peer) : Output

        /** Over without an answer: the minute, a block, no connection any more. */
        data object Gone : Output
    }

    fun interface Factory {
        operator fun invoke(componentContext: ComponentContext, request: VerifyRequest, onOutput: (Output) -> Unit): ConfirmCodeComponent
    }
}
