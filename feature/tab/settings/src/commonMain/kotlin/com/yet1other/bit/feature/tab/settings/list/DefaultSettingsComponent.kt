package com.yet1other.bit.feature.tab.settings.list

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.router.slot.SlotNavigation
import com.arkivanov.decompose.router.slot.activate
import com.arkivanov.decompose.router.slot.childSlot
import com.arkivanov.decompose.router.slot.dismiss
import com.arkivanov.decompose.value.Value
import com.arkivanov.decompose.value.operator.map
import com.arkivanov.mvikotlin.core.instancekeeper.getStore
import com.arkivanov.mvikotlin.extensions.coroutines.labels
import com.yet1other.bit.common.decompose.asValue
import com.yet1other.bit.domain.device.NotificationAccess
import com.yet1other.bit.domain.settings.SettingsRepository
import com.yet1other.bit.feature.avatar.AvatarPickerComponent
import com.yet1other.bit.feature.tab.settings.dialog.nickname.EditNicknameComponent
import com.yet1other.bit.feature.tab.settings.dialog.qr.MyQrCodeComponent
import com.yet1other.bit.feature.tab.settings.list.SettingsComponent.Dialog
import com.yet1other.bit.feature.tab.settings.list.SettingsComponent.Output
import com.yet1other.bit.feature.tab.settings.list.SettingsComponent.Page
import com.yet1other.bit.feature.tab.settings.list.SettingsComponent.Sheet
import com.yet1other.bit.feature.tab.settings.list.mapper.toModel
import com.yet1other.bit.feature.tab.settings.list.mapper.toQrIdentity
import com.yet1other.bit.feature.tab.settings.list.store.SettingsStore
import com.yet1other.bit.feature.tab.settings.list.store.SettingsStoreFactory
import com.yet1other.bit.feature.tab.settings.page.network.BackgroundWork
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable

/**
 * The identity card, Privacy and security, Notifications, Network, Chats and media, Appearance and About. The rows the
 * Model leaves out are never clicked, so their intents do nothing here.
 */
internal class DefaultSettingsComponent(
    componentContext: ComponentContext,
    storeFactory: SettingsStoreFactory,
    private val children: SettingsChildFactories,
    settings: SettingsRepository,
    notifications: NotificationAccess,
    backgroundWork: BackgroundWork,
    private val onOutput: (Output) -> Unit,
) : SettingsComponent, ComponentContext by componentContext {

    private val store = instanceKeeper.getStore { storeFactory.create() }
    private val dialogNavigation = SlotNavigation<DialogConfig>()
    private val sheetNavigation = SlotNavigation<SheetConfig>()

    override val model: Value<SettingsComponent.Model> =
        store.asValue().map { it.toModel(settings.about, notifications.controlsLockScreenText, backgroundWork.chosenByUser) }

    override val notSaved: Flow<Unit> = store.labels.map { label ->
        when (label) {
            SettingsStore.Label.NotSaved -> Unit
        }
    }

    override val dialogSlot: Value<ChildSlot<*, Dialog>> = childSlot(
        source = dialogNavigation,
        serializer = DialogConfig.serializer(),
        key = "dialog",
        handleBackButton = true,
        childFactory = ::dialog,
    )

    override val sheetSlot: Value<ChildSlot<*, Sheet>> = childSlot(
        source = sheetNavigation,
        serializer = SheetConfig.serializer(),
        key = "sheet",
        handleBackButton = true,
        childFactory = ::sheet,
    )

    private fun dialog(config: DialogConfig, context: ComponentContext): Dialog =
        when (config) {
            DialogConfig.MyQrCode -> Dialog.MyQrCode(
                children.myQrCode(context, store.asValue().map { it.toQrIdentity() }, onClose = dialogNavigation::dismiss),
            )
            is DialogConfig.EditNickname -> Dialog.EditNickname(
                children.editNickname(context, config.nickname, onFinished = dialogNavigation::dismiss),
            )
        }

    private fun sheet(config: SheetConfig, context: ComponentContext): Sheet =
        when (config) {
            is SheetConfig.AvatarPicker -> Sheet.AvatarPicker(children.avatarPicker(context, config.start, ::onAvatarPickerOutput))
        }

    private fun onAvatarPickerOutput(output: AvatarPickerComponent.Output) {
        if (output is AvatarPickerComponent.Output.Chosen) store.accept(SettingsStore.Intent.SetAvatar(output.avatar))
        sheetNavigation.dismiss()
    }

    override fun onFingerprintToggled() = store.accept(SettingsStore.Intent.ToggleFingerprint)

    override fun onMyQrCodeClicked() = dialogNavigation.activate(DialogConfig.MyQrCode)

    override fun onEditClicked() =
        dialogNavigation.activate(DialogConfig.EditNickname(store.state.identity?.nickname.orEmpty()))

    override fun onAvatarClicked() {
        val identity = store.state.identity ?: return
        val start = AvatarPickerComponent.Start(identity.nickname, identity.avatar, identity.keys.defaultAvatar)
        sheetNavigation.activate(SheetConfig.AvatarPicker(start))
    }

    override fun onPrivacyClicked() = onOutput(Output.OpenPage(Page.Privacy))

    override fun onNotificationsClicked() = onOutput(Output.OpenPage(Page.Notifications))

    override fun onNetworkClicked() = onOutput(Output.OpenPage(Page.Network))

    override fun onChatsAndMediaClicked() = onOutput(Output.OpenPage(Page.ChatsAndMedia))

    override fun onAppearanceClicked() = onOutput(Output.OpenPage(Page.Appearance))

    override fun onAboutClicked() = onOutput(Output.OpenPage(Page.About))

    override fun onEmergencyWipeClicked() = onOutput(Output.EmergencyWipe)

    override fun onDialogDismissed() = dialogNavigation.dismiss()

    @Serializable
    private sealed interface DialogConfig {
        @Serializable
        data object MyQrCode : DialogConfig

        /** [nickname]: the text the field starts with. */
        @Serializable
        data class EditNickname(val nickname: String) : DialogConfig
    }

    @Serializable
    private sealed interface SheetConfig {
        @Serializable
        data class AvatarPicker(val start: AvatarPickerComponent.Start) : SheetConfig
    }
}

/** The factories of the dialogs and the sheet, so the component factory takes one dependency for them. */
@Inject
internal class SettingsChildFactories(
    val myQrCode: MyQrCodeComponent.Factory,
    val editNickname: EditNicknameComponent.Factory,
    val avatarPicker: AvatarPickerComponent.Factory,
)

@Inject
internal class DefaultSettingsComponentFactory(
    private val storeFactory: SettingsStoreFactory,
    private val children: SettingsChildFactories,
    private val settings: SettingsRepository,
    private val notifications: NotificationAccess,
    private val backgroundWork: BackgroundWork,
) : SettingsComponent.Factory {
    override fun invoke(componentContext: ComponentContext, onOutput: (Output) -> Unit): SettingsComponent =
        DefaultSettingsComponent(componentContext, storeFactory, children, settings, notifications, backgroundWork, onOutput)
}
