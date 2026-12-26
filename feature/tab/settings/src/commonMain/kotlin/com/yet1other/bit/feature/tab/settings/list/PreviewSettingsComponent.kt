package com.yet1other.bit.feature.tab.settings.list

import com.arkivanov.decompose.Child
import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.settings.LiveHistory
import com.yet1other.bit.domain.settings.ThemeMode
import com.yet1other.bit.feature.avatar.PreviewAvatarPickerComponent
import com.yet1other.bit.feature.tab.settings.dialog.nickname.PreviewEditNicknameComponent
import com.yet1other.bit.feature.tab.settings.dialog.qr.PreviewMyQrCodeComponent
import com.yet1other.bit.feature.tab.settings.list.SettingsComponent.Dialog
import com.yet1other.bit.feature.tab.settings.list.SettingsComponent.Row
import com.yet1other.bit.feature.tab.settings.list.SettingsComponent.Sheet
import com.yet1other.bit.feature.tab.settings.page.chats.ChatsAndMediaComponent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * For Compose previews and UI tests: the design's main list with every row. [bluetoothOff] draws the Network warning;
 * [dialog] and [sheet] open one. Interactive: the fingerprint opens, the dialogs and the sheet open and close.
 */
class PreviewSettingsComponent(
    bluetoothOff: Boolean = false,
    dialog: DialogKind? = null,
    sheet: Boolean = false,
) : SettingsComponent {

    enum class DialogKind { MyQrCode, EditNickname }

    private val state = MutableValue(
        SettingsComponent.Model(
            nickname = "Ruslan",
            initial = "R",
            avatar = Avatar.Shape(index = 19, color = 15),
            fingerprint = "3F2A 9C1E 77B0 D45A 0E8C 21F7 B9A3 6D0C",
            fingerprintOpen = false,
            status = "At camp B until Sunday",
            canShowMyQrCode = true,
            rows = listOf(
                Row.Privacy(readReceipts = true, blocked = 1, verified = 2),
                Row.Notifications(messages = true, groups = true, reactions = true, textOnLockScreen = false),
                Row.Network(bluetoothOn = !bluetoothOff, background = true, fastTransfer = true, paired = 2),
                Row.ChatsAndMedia(
                    groupHistory = ChatsAndMediaComponent.GroupHistory.SevenDays,
                    outboxPeriod = ChatsAndMediaComponent.OutboxPeriod.Hours72,
                    liveHistory = LiveHistory.ClearOnLeave,
                ),
                Row.Appearance(ThemeMode.System),
                Row.About(version = "1.0"),
            ),
            canEmergencyWipe = true,
        ),
    )
    override val model: Value<SettingsComponent.Model> = state
    override val notSaved: Flow<Unit> = emptyFlow()

    private val dialogs = MutableValue(dialog?.let(::dialogFor) ?: ChildSlot<Any, Dialog>())
    override val dialogSlot: Value<ChildSlot<*, Dialog>> = dialogs

    private val sheets = MutableValue(if (sheet) avatarSheet() else ChildSlot<Any, Sheet>())
    override val sheetSlot: Value<ChildSlot<*, Sheet>> = sheets

    override fun onFingerprintToggled() {
        state.value = state.value.copy(fingerprintOpen = !state.value.fingerprintOpen)
    }

    override fun onMyQrCodeClicked() = open(DialogKind.MyQrCode)
    override fun onEditClicked() = open(DialogKind.EditNickname)

    override fun onAvatarClicked() {
        sheets.value = avatarSheet()
    }

    override fun onPrivacyClicked() = Unit
    override fun onNotificationsClicked() = Unit
    override fun onNetworkClicked() = Unit
    override fun onChatsAndMediaClicked() = Unit
    override fun onAppearanceClicked() = Unit
    override fun onAboutClicked() = Unit
    override fun onEmergencyWipeClicked() = Unit

    override fun onDialogDismissed() {
        dialogs.value = ChildSlot()
    }

    private fun open(kind: DialogKind) {
        dialogs.value = dialogFor(kind)
    }

    private fun dialogFor(kind: DialogKind): ChildSlot<Any, Dialog> {
        val dialog = when (kind) {
            DialogKind.MyQrCode -> Dialog.MyQrCode(PreviewMyQrCodeComponent())
            DialogKind.EditNickname -> Dialog.EditNickname(PreviewEditNicknameComponent())
        }
        return ChildSlot(Child.Created(configuration = kind, instance = dialog))
    }

    private fun avatarSheet(): ChildSlot<Any, Sheet> =
        ChildSlot(Child.Created(configuration = "avatar", instance = Sheet.AvatarPicker(PreviewAvatarPickerComponent())))
}
