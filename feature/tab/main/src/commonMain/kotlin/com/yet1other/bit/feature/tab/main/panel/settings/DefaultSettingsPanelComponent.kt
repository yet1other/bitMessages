package com.yet1other.bit.feature.tab.main.panel.settings

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.router.panels.ChildPanels
import com.arkivanov.decompose.router.panels.ChildPanelsMode
import com.arkivanov.decompose.router.panels.Panels
import com.arkivanov.decompose.router.panels.PanelsNavigation
import com.arkivanov.decompose.router.panels.childPanels
import com.arkivanov.decompose.router.panels.setMode
import com.arkivanov.decompose.value.Value
import com.arkivanov.essenty.statekeeper.SerializableContainer
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.feature.profile.ProfileComponent
import com.yet1other.bit.feature.tab.main.panel.settings.SettingsPanelComponent.Details
import com.yet1other.bit.feature.tab.main.panel.settings.SettingsPanelComponent.Extra
import com.yet1other.bit.feature.tab.settings.list.SettingsComponent
import com.yet1other.bit.feature.tab.settings.list.SettingsComponent.Page
import com.yet1other.bit.feature.tab.settings.page.about.AboutComponent
import com.yet1other.bit.feature.tab.settings.page.appearance.AppearanceComponent
import com.yet1other.bit.feature.tab.settings.page.backgrounds.ChatBackgroundsComponent
import com.yet1other.bit.feature.tab.settings.page.chats.ChatsAndMediaComponent
import com.yet1other.bit.feature.tab.settings.page.licenses.LicensesComponent
import com.yet1other.bit.feature.tab.settings.page.network.NetworkComponent
import com.yet1other.bit.feature.tab.settings.page.notifications.NotificationsComponent
import com.yet1other.bit.feature.tab.settings.page.privacy.PrivacyComponent
import dev.zacsweers.metro.Inject
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.serializer

internal class DefaultSettingsPanelComponent(
    componentContext: ComponentContext,
    private val settings: SettingsComponent.Factory,
    private val privacy: PrivacyComponent.Factory,
    private val notifications: NotificationsComponent.Factory,
    private val network: NetworkComponent.Factory,
    private val chatsAndMedia: ChatsAndMediaComponent.Factory,
    private val appearance: AppearanceComponent.Factory,
    private val about: AboutComponent.Factory,
    private val licenses: LicensesComponent.Factory,
    private val backgrounds: ChatBackgroundsComponent.Factory,
    private val profile: ProfileComponent.Factory,
    private val onOutput: (SettingsPanelComponent.Output) -> Unit,
) : SettingsPanelComponent, ComponentContext by componentContext {

    /** A subpage is the details configuration; a page opened from it is the extra one. */
    private val navigation = PanelsNavigation<Unit, Page, ExtraConfig>()

    override val panels: Value<ChildPanels<*, SettingsComponent, *, Details, *, Extra>> =
        childPanels(
            source = navigation,
            initialPanels = { Panels(main = Unit) },
            savePanels = { SerializableContainer(it, panelsSerializer) },
            restorePanels = ::restore,
            handleBackButton = true,
            mainFactory = { _, context -> settings(context, ::onSettingsOutput) },
            detailsFactory = { page, context ->
                when (page) {
                    Page.Privacy -> Details.Privacy(privacy(context, ::onPrivacyOutput))
                    Page.Notifications -> Details.Notifications(
                        notifications(context) { output ->
                            when (output) {
                                NotificationsComponent.Output.Back -> onBackClicked()
                            }
                        },
                    )
                    Page.Network -> Details.Network(
                        network(context) { output ->
                            when (output) {
                                NetworkComponent.Output.Back -> onBackClicked()
                            }
                        },
                    )
                    Page.ChatsAndMedia -> Details.ChatsAndMedia(
                        chatsAndMedia(context) { output ->
                            when (output) {
                                ChatsAndMediaComponent.Output.Back -> onBackClicked()
                            }
                        },
                    )
                    Page.Appearance -> Details.Appearance(appearance(context, ::onAppearanceOutput))
                    Page.About -> Details.About(about(context, ::onAboutOutput))
                }
            },
            extraFactory = { config, context ->
                when (config) {
                    ExtraConfig.Licenses -> Extra.Licenses(licenses(context, onBack = ::onBackClicked))
                    ExtraConfig.Backgrounds -> Extra.Backgrounds(
                        backgrounds(context) { output ->
                            when (output) {
                                // Back to Appearance either way; it confirms a background that was set.
                                ChatBackgroundsComponent.Output.Back,
                                ChatBackgroundsComponent.Output.BackgroundSet,
                                -> onBackClicked()
                            }
                        },
                    )
                    is ExtraConfig.Profile -> Extra.Profile(profile(context, ChatId(config.chatId), ::onProfileOutput))
                }
            },
        )

    private fun onSettingsOutput(output: SettingsComponent.Output) {
        when (output) {
            is SettingsComponent.Output.OpenPage -> navigate { it.copy(details = output.page, extra = null) }
            SettingsComponent.Output.EmergencyWipe -> onOutput(SettingsPanelComponent.Output.EmergencyWipe)
        }
    }

    private fun onPrivacyOutput(output: PrivacyComponent.Output) {
        when (output) {
            PrivacyComponent.Output.Back -> onBackClicked()
            is PrivacyComponent.Output.OpenProfile ->
                navigate { it.copy(details = Page.Privacy, extra = ExtraConfig.Profile(output.chat.value)) }
        }
    }

    private fun onProfileOutput(output: ProfileComponent.Output) {
        when (output) {
            ProfileComponent.Output.Back -> onBackClicked()
            is ProfileComponent.Output.OpenChat -> onOutput(SettingsPanelComponent.Output.OpenChat(output.chat))
        }
    }

    private fun onAboutOutput(output: AboutComponent.Output) {
        when (output) {
            AboutComponent.Output.Back -> onBackClicked()
            AboutComponent.Output.OpenLicenses ->
                navigate { it.copy(details = Page.About, extra = ExtraConfig.Licenses) }
        }
    }

    private fun onAppearanceOutput(output: AppearanceComponent.Output) {
        when (output) {
            AppearanceComponent.Output.Back -> onBackClicked()
            AppearanceComponent.Output.OpenBackgrounds ->
                navigate { it.copy(details = Page.Appearance, extra = ExtraConfig.Backgrounds) }
        }
    }

    override fun setMode(mode: ChildPanelsMode) = navigation.setMode(mode)

    override fun onBackClicked() =
        navigate { if (it.extra != null) it.copy(extra = null) else it.copy(details = null) }

    private fun navigate(transform: (Panels<Unit, Page, ExtraConfig>) -> Panels<Unit, Page, ExtraConfig>) {
        navigation.navigate(transform) { _, _ -> }
    }

    /** A state saved by an older version named its extra page in another way: then the list opens. */
    private fun restore(saved: SerializableContainer): Panels<Unit, Page, ExtraConfig>? =
        try {
            saved.consume(panelsSerializer)
        } catch (_: SerializationException) {
            null
        }

    @Serializable
    private sealed interface ExtraConfig {
        @Serializable
        data object Licenses : ExtraConfig

        @Serializable
        data object Backgrounds : ExtraConfig

        @Serializable
        data class Profile(val chatId: Long) : ExtraConfig
    }

    private companion object {
        val panelsSerializer = Panels.serializer(Unit.serializer(), Page.serializer(), ExtraConfig.serializer())
    }
}

@Inject
internal class DefaultSettingsPanelComponentFactory(
    private val settings: SettingsComponent.Factory,
    private val privacy: PrivacyComponent.Factory,
    private val notifications: NotificationsComponent.Factory,
    private val network: NetworkComponent.Factory,
    private val chatsAndMedia: ChatsAndMediaComponent.Factory,
    private val appearance: AppearanceComponent.Factory,
    private val about: AboutComponent.Factory,
    private val licenses: LicensesComponent.Factory,
    private val backgrounds: ChatBackgroundsComponent.Factory,
    private val profile: ProfileComponent.Factory,
) : SettingsPanelComponent.Factory {
    override fun invoke(
        componentContext: ComponentContext,
        onOutput: (SettingsPanelComponent.Output) -> Unit,
    ): SettingsPanelComponent =
        DefaultSettingsPanelComponent(
            componentContext, settings, privacy, notifications, network, chatsAndMedia, appearance, about, licenses,
            backgrounds, profile, onOutput,
        )
}
