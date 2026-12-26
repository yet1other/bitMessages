package com.yet1other.bit.feature.tab.settings.dialog.qr

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.feature.block.BlockPeerComponent
import com.yet1other.bit.feature.verify.ConfirmCodeComponent

/**
 * C10 My QR code dialog: your avatar, the nickname, the QR code of now and the fingerprint (ADR-013). While it is open and the app is in
 * front somebody can scan the code: then [dialogSlot] asks for the check code, and the answer takes the place of the code.
 */
interface MyQrCodeComponent {
    val model: Value<Model>

    /** "Sam scanned your code." */
    val dialogSlot: Value<ChildSlot<*, Dialog>>

    /** "Block Sam?" */
    val blockSlot: Value<ChildSlot<*, BlockPeerComponent>>

    /** "Block Sam" of an [Outcome.canBlock]. */
    fun onBlockClicked()

    /** After an [Outcome]: the code again. */
    fun onShowCodeClicked()

    fun onCloseClicked()

    data class Model(
        val identity: Identity,
        /** Null until there is one, and while nobody can see it. Good for a minute, and once. */
        val qrText: String?,
        /** Null while the code shows. */
        val outcome: Outcome?,
    ) {
        override fun toString(): String = "Model(***)"
    }

    data class Identity(
        val nickname: String,
        val initial: String,
        val avatar: Avatar?,
        /** 8 groups of 4 hex digits. */
        val fingerprint: String,
    )

    /** What came of the question about [peer]. Anybody may have scanned, so the UI shows the code with the nickname. */
    data class Outcome(
        val kind: Kind,
        val peer: PeerId,
        val name: PeerName,
        /** The phone could not store the block. */
        val blockNotSaved: Boolean = false,
    ) {
        val canBlock: Boolean get() = kind == Kind.Different || kind == Kind.DifferentMarkStays

        enum class Kind {
            /** You verified each other. */
            Verified,

            /** The codes are different: maybe not their phone. */
            Different,

            /** The same, and an earlier mark is still there: the phone could not remove it. */
            DifferentMarkStays,

            /** You blocked them after that. */
            Blocked,

            /** It was over before the answer, or could not be stored. */
            TooLate,
        }
    }

    sealed interface Dialog {
        class ConfirmCode(val component: ConfirmCodeComponent) : Dialog
    }

    fun interface Factory {
        /** [identity]: as the parent knows it, so the dialog follows a rename. */
        operator fun invoke(
            componentContext: ComponentContext,
            identity: Value<Identity>,
            onClose: () -> Unit,
        ): MyQrCodeComponent
    }
}
