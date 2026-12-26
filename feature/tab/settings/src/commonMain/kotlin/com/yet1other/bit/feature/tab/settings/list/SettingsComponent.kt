package com.yet1other.bit.feature.tab.settings.list

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.settings.LiveHistory
import com.yet1other.bit.domain.settings.ThemeMode
import com.yet1other.bit.feature.avatar.AvatarPickerComponent
import com.yet1other.bit.feature.tab.settings.dialog.nickname.EditNicknameComponent
import com.yet1other.bit.feature.tab.settings.dialog.qr.MyQrCodeComponent
import com.yet1other.bit.feature.tab.settings.page.chats.ChatsAndMediaComponent
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/**
 * C10 Settings list: the identity card (avatar, nickname, status, fingerprint, My QR code, Edit), the "only on this
 * phone" note, one group of rows ([Model.rows]) and Emergency wipe in a group of its own.
 *
 * A row is in [Model.rows] only when its page or dialog exists: the Default has Privacy and security (page: read
 * receipts and typing), Notifications (page: messages and the lock screen text), Network (page: work in the background;
 * only where the user has that choice), Chats and media (page: the Live area
 * history), Appearance (page: theme, colour, chat background and text size) and About (page).
 * Emergency wipe opens C11 (feature:wipe, M9). [PreviewSettingsComponent] draws every row.
 *
 * Dialogs live in [dialogSlot], the avatar picker in [sheetSlot]. A subpage ([Page]) leaves through
 * [Output.OpenPage]; the parent shows it over the list on a phone and beside it on a wide window.
 */
interface SettingsComponent {
    val model: Value<Model>

    /** A choice the phone could not store; [model] shows the stored one again. */
    val notSaved: Flow<Unit>

    val dialogSlot: Value<ChildSlot<*, Dialog>>

    val sheetSlot: Value<ChildSlot<*, Sheet>>

    fun onFingerprintToggled()

    fun onMyQrCodeClicked()

    fun onEditClicked()

    /** The avatar on the identity card: opens the picker. */
    fun onAvatarClicked()

    fun onPrivacyClicked()

    fun onNotificationsClicked()

    fun onNetworkClicked()

    fun onChatsAndMediaClicked()

    fun onAppearanceClicked()

    fun onAboutClicked()

    /** Only when [Model.canEmergencyWipe]. */
    fun onEmergencyWipeClicked()

    fun onDialogDismissed()

    /** The settings subpages that have a Default. */
    @Serializable
    enum class Page { Privacy, Notifications, Network, ChatsAndMedia, Appearance, About }

    data class Model(
        val nickname: String,
        /** What an avatar of the kind Letter shows. */
        val initial: String,
        /** Null until the identity is read. */
        val avatar: Avatar?,
        /** 8 groups of 4 hex digits; the UI shows the first 2 groups while [fingerprintOpen] is false. */
        val fingerprint: String,
        val fingerprintOpen: Boolean,
        /** "At camp B until Sunday"; null: no status line (statuses are beyond the code). */
        val status: String?,
        val canShowMyQrCode: Boolean,
        /** The rows of the first group, in the design's order; see [Row]. */
        val rows: List<Row>,
        val canEmergencyWipe: Boolean,
    )

    /** A row with its summary line. */
    sealed interface Row {
        /** "Read receipts on · 1 blocked · 2 verified". */
        data class Privacy(val readReceipts: Boolean, val blocked: Int, val verified: Int) : Row

        /**
         * "Messages, groups, reactions · text hidden when locked": what the phone will notify about, so all false
         * without the system's permission. [textOnLockScreen] null on iPhone.
         */
        data class Notifications(
            val messages: Boolean,
            val groups: Boolean,
            val reactions: Boolean,
            val textOnLockScreen: Boolean?,
        ) : Row

        /**
         * "Bluetooth mesh and fast transfer on · 2 paired", or the warning "Bluetooth is off". Until fast transfer exists
         * (null) the line names [background]: "Works in the background".
         */
        data class Network(val bluetoothOn: Boolean, val background: Boolean, val fastTransfer: Boolean?, val paired: Int) : Row

        /**
         * "History 7 days · Outbox 72 h" once groups and the Outbox period exist; until then (null) the line names the
         * Live area history, "Live area cleared when you leave".
         */
        data class ChatsAndMedia(
            val groupHistory: ChatsAndMediaComponent.GroupHistory?,
            val outboxPeriod: ChatsAndMediaComponent.OutboxPeriod?,
            val liveHistory: LiveHistory,
        ) : Row

        /** "Same as system". */
        data class Appearance(val theme: ThemeMode) : Row

        /** "Version 1.0". */
        data class About(val version: String) : Row
    }

    sealed interface Dialog {
        class MyQrCode(val component: MyQrCodeComponent) : Dialog
        class EditNickname(val component: EditNicknameComponent) : Dialog
    }

    sealed interface Sheet {
        class AvatarPicker(val component: AvatarPickerComponent) : Sheet
    }

    sealed interface Output {
        data class OpenPage(val page: Page) : Output

        /** Emergency wipe: the root opens C11 over everything (M9). */
        data object EmergencyWipe : Output
    }

    fun interface Factory {
        operator fun invoke(componentContext: ComponentContext, onOutput: (Output) -> Unit): SettingsComponent
    }
}
