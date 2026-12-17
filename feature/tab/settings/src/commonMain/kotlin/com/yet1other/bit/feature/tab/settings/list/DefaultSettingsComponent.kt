package com.yet1other.bit.feature.tab.settings.list

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.router.slot.SlotNavigation
import com.arkivanov.decompose.router.slot.activate
import com.arkivanov.decompose.router.slot.childSlot
import com.arkivanov.decompose.router.slot.dismiss
import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.arkivanov.decompose.value.operator.map
import com.arkivanov.mvikotlin.core.instancekeeper.getStore
import com.yet1other.bit.common.decompose.asValue
import com.yet1other.bit.domain.settings.SettingsRepository
import com.yet1other.bit.feature.tab.settings.dialog.nickname.EditNicknameComponent
import com.yet1other.bit.feature.tab.settings.dialog.qr.MyQrCodeComponent
import com.yet1other.bit.feature.tab.settings.list.SettingsComponent.Dialog
import com.yet1other.bit.feature.tab.settings.list.SettingsComponent.Output
import com.yet1other.bit.feature.tab.settings.list.SettingsComponent.Page
import com.yet1other.bit.feature.tab.settings.list.SettingsComponent.Sheet
import com.yet1other.bit.feature.tab.settings.list.mapper.toModel
import com.yet1other.bit.feature.tab.settings.list.mapper.toQrModel
import com.yet1other.bit.feature.tab.settings.list.store.SettingsStore
import com.yet1other.bit.feature.tab.settings.list.store.SettingsStoreFactory
import dev.zacsweers.metro.Inject
import kotlinx.serialization.Serializable

/**
 * The identity card, Privacy and security, Chats and media, Appearance and About. The rows and the photo sheet the Model leaves out are never
 * clicked, so their intents do nothing here.
 */
internal class DefaultSettingsComponent(
    componentContext: ComponentContext,
    storeFactory: SettingsStoreFactory,
    private val dialogs: SettingsDialogFactories,
    settings: SettingsRepository,
    private val onOutput: (Output) -> Unit,
) : SettingsComponent, ComponentContext by componentContext {

    private val store = instanceKeeper.getStore { storeFactory.create() }
    private val dialogNavigation = SlotNavigation<DialogConfig>()

    override val model: Value<SettingsComponent.Model> = store.asValue().map { it.toModel(settings.about) }

    override val dialogSlot: Value<ChildSlot<*, Dialog>> = childSlot(
        source = dialogNavigation,
        serializer = DialogConfig.serializer(),
        key = "dialog",
        handleBackButton = true,
        childFactory = ::dialog,
    )

    /** No photo sheet until profile photos exist (M7). */
    override val sheetSlot: Value<ChildSlot<*, Sheet>> = MutableValue(ChildSlot<Nothing, Sheet>())

    private fun dialog(config: DialogConfig, context: ComponentContext): Dialog =
        when (config) {
            DialogConfig.MyQrCode -> Dialog.MyQrCode(
                dialogs.myQrCode(context, store.asValue().map { it.toQrModel() }, onClose = dialogNavigation::dismiss),
            )
            is DialogConfig.EditNickname -> Dialog.EditNickname(
                dialogs.editNickname(context, config.nickname, onFinished = dialogNavigation::dismiss),
            )
        }

    override fun onFingerprintToggled() = store.accept(SettingsStore.Intent.ToggleFingerprint)

    override fun onMyQrCodeClicked() = dialogNavigation.activate(DialogConfig.MyQrCode)

    override fun onEditClicked() =
        dialogNavigation.activate(DialogConfig.EditNickname(store.state.identity?.nickname.orEmpty()))

    override fun onPhotoClicked() = Unit

    override fun onPrivacyClicked() = onOutput(Output.OpenPage(Page.Privacy))

    override fun onNotificationsClicked() = Unit

    override fun onNetworkClicked() = Unit

    override fun onChatsAndMediaClicked() = onOutput(Output.OpenPage(Page.ChatsAndMedia))

    override fun onAppearanceClicked() = onOutput(Output.OpenPage(Page.Appearance))

    override fun onAboutClicked() = onOutput(Output.OpenPage(Page.About))

    override fun onEmergencyWipeClicked() = onOutput(Output.EmergencyWipe)

    override fun onDialogDismissed() = dialogNavigation.dismiss()

    override fun onSheetDismissed() = Unit

    @Serializable
    private sealed interface DialogConfig {
        @Serializable
        data object MyQrCode : DialogConfig

        /** [nickname]: the text the field starts with. */
        @Serializable
        data class EditNickname(val nickname: String) : DialogConfig
    }
}

/** The dialog factories, so the component factory takes one dependency for them. */
@Inject
internal class SettingsDialogFactories(
    val myQrCode: MyQrCodeComponent.Factory,
    val editNickname: EditNicknameComponent.Factory,
)

@Inject
internal class DefaultSettingsComponentFactory(
    private val storeFactory: SettingsStoreFactory,
    private val dialogs: SettingsDialogFactories,
    private val settings: SettingsRepository,
) : SettingsComponent.Factory {
    override fun invoke(componentContext: ComponentContext, onOutput: (Output) -> Unit): SettingsComponent =
        DefaultSettingsComponent(componentContext, storeFactory, dialogs, settings, onOutput)
}
