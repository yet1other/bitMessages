package com.yet1other.bit.feature.tab.settings.page.network

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.feature.tab.settings.dialog.choice.ChoiceComponent
import com.yet1other.bit.feature.tab.settings.dialog.confirm.ConfirmComponent
import com.yet1other.bit.feature.tab.settings.page.PeerItem
import kotlinx.coroutines.flow.Flow

/**
 * C10 Network: Bluetooth mesh (switch; turning it off asks first), Work in the background (switch, ADR-054), Fast
 * transfer (switch), Battery mode (choice dialog), Paired devices with Unpair (asks first), and the pairing note. The title moves to the back-button line
 * when the page scrolls (UI state).
 *
 * Beyond the code: the mesh switch, fast transfer, battery modes and pairing are not built, so the Default leaves them
 * out and has Work in the background alone. The Settings list opens the page only where the user has that choice
 * ([BackgroundWork]). [PreviewNetworkComponent] draws the design.
 */
interface NetworkComponent {
    val model: Value<Model>

    /** A choice the phone could not store; [model] shows the stored one again. */
    val notSaved: Flow<Unit>

    val dialogSlot: Value<ChildSlot<*, Dialog>>

    /** On: asks with [Dialog.MeshOff]. Off: turns the mesh on at once. Only when [Model.bluetoothMesh] is not null. */
    fun onBluetoothMeshToggled()

    fun onBackgroundToggled()

    /** Only when [Model.fastTransfer] is not null. */
    fun onFastTransferToggled()

    /** Only when [Model.battery] is not null. */
    fun onBatteryModeClicked()

    fun onUnpairClicked(chat: ChatId)

    fun onBackClicked()

    fun onDialogDismissed()

    data class Model(
        /** Off: "Off. The app cannot find peers." in the error colour. Null: no row. */
        val bluetoothMesh: Boolean?,
        /** Off: messages come and go only while the app is open, and this phone passes on none for others then. */
        val background: Boolean,
        /** Null: no row, and no note about pairing. */
        val fastTransfer: Boolean?,
        /** Null: no row. */
        val battery: BatteryMode?,
        val paired: List<PeerItem>,
    )

    /** Balanced: peers in a few seconds. Battery saver: more slowly. Always on: fastest, most battery. */
    enum class BatteryMode { Balanced, BatterySaver, AlwaysOn }

    sealed interface Dialog {
        /** "Turn off Bluetooth mesh?" */
        class MeshOff(val component: ConfirmComponent) : Dialog

        /** "Unpair fast transfer with Sam?" */
        class Unpair(val peer: PeerItem, val component: ConfirmComponent) : Dialog

        class BatteryChoice(val component: ChoiceComponent<BatteryMode>) : Dialog
    }

    sealed interface Output {
        data object Back : Output
    }

    fun interface Factory {
        operator fun invoke(componentContext: ComponentContext, onOutput: (Output) -> Unit): NetworkComponent
    }
}
