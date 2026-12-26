package com.yet1other.bit.feature.verify

import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.Peer
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.feature.verify.ConfirmCodeComponent.Output

/** For Compose previews and UI tests: Sam scanned your code. */
class PreviewConfirmCodeComponent(private val onOutput: (Output) -> Unit = {}) : ConfirmCodeComponent {

    override val model: Value<ConfirmCodeComponent.Model> = MutableValue(ConfirmCodeComponent.Model(SAM.toVerify(), CHECK_CODE))

    override fun onMatchClicked() = onOutput(Output.Matched(SAM))

    override fun onDifferentClicked() = onOutput(Output.Different(SAM))

    companion object {
        val SAM: Peer = Peer(
            id = PeerId(0x7C41E0B25A9D33F8),
            nickname = "Sam K.",
            avatar = Avatar.Emoji(index = 5, color = 13),
            verified = false,
            favorite = false,
            blocked = false,
            lastSeen = null,
            known = true,
        )

        val CHECK_CODE: List<String> = listOf("A7F3", "09C2")
    }
}
