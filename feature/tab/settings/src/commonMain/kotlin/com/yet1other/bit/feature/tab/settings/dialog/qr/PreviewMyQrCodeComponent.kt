package com.yet1other.bit.feature.tab.settings.dialog.qr

import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.feature.block.BlockPeerComponent
import com.yet1other.bit.feature.tab.settings.dialog.qr.MyQrCodeComponent.Dialog
import com.yet1other.bit.feature.tab.settings.dialog.qr.MyQrCodeComponent.Outcome

/** For Compose previews and UI tests: the code, or [outcome]. */
class PreviewMyQrCodeComponent(outcome: Outcome? = null) : MyQrCodeComponent {
    private val state = MutableValue(
        MyQrCodeComponent.Model(
            identity = MyQrCodeComponent.Identity(
                nickname = "Ruslan",
                initial = "R",
                avatar = Avatar.Shape(index = 19, color = 15),
                fingerprint = "3F2A 9C1E 77B0 D45A 0E8C 21F7 B9A3 6D0C",
            ),
            // As long as a real one: 222 characters.
            qrText = "BM1:" + "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ \$%*+-./:".repeat(5).take(218),
            outcome = outcome,
        ),
    )
    override val model: Value<MyQrCodeComponent.Model> = state

    override val dialogSlot: Value<ChildSlot<*, Dialog>> = MutableValue(ChildSlot<Any, Dialog>())

    override val blockSlot: Value<ChildSlot<*, BlockPeerComponent>> = MutableValue(ChildSlot<Any, BlockPeerComponent>())

    override fun onBlockClicked() = Unit

    override fun onShowCodeClicked() {
        state.value = state.value.copy(outcome = null)
    }

    override fun onCloseClicked() = Unit
}
