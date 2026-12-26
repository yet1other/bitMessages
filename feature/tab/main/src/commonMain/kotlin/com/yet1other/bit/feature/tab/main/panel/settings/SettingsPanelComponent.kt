package com.yet1other.bit.feature.tab.main.panel.settings

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.router.panels.ChildPanels
import com.arkivanov.decompose.router.panels.ChildPanelsMode
import com.arkivanov.decompose.value.Value
import com.arkivanov.essenty.backhandler.BackHandlerOwner
import com.yet1other.bit.feature.tab.settings.list.SettingsComponent
import com.yet1other.bit.feature.tab.settings.page.about.AboutComponent
import com.yet1other.bit.feature.tab.settings.page.appearance.AppearanceComponent
import com.yet1other.bit.feature.tab.settings.page.backgrounds.ChatBackgroundsComponent
import com.yet1other.bit.feature.tab.settings.page.chats.ChatsAndMediaComponent
import com.yet1other.bit.feature.tab.settings.page.licenses.LicensesComponent
import com.yet1other.bit.feature.tab.settings.page.network.NetworkComponent
import com.yet1other.bit.feature.tab.settings.page.notifications.NotificationsComponent
import com.yet1other.bit.feature.tab.settings.page.privacy.PrivacyComponent

/**
 * The Settings tab: the settings list (C10), the open subpage and a page opened from that subpage in the extra
 * panel (the open-source licenses, from About; the chat backgrounds, from Appearance). In [ChildPanelsMode.SINGLE] each covers the one before; in
 * [ChildPanelsMode.DUAL] the list stays beside the newest page. [backHandler] drives the back gesture animation.
 */
interface SettingsPanelComponent : BackHandlerOwner {
    val panels: Value<ChildPanels<*, SettingsComponent, *, Details, *, Extra>>

    fun setMode(mode: ChildPanelsMode)

    /** Closes the extra page if one is open, otherwise the subpage. */
    fun onBackClicked()

    /**
     * The open subpage; [page] lets the list mark it when both are shown. Only pages with a Default are here.
     */
    sealed class Details(val page: SettingsComponent.Page) {
        class Privacy(val component: PrivacyComponent) : Details(SettingsComponent.Page.Privacy)
        class Notifications(val component: NotificationsComponent) : Details(SettingsComponent.Page.Notifications)
        class Network(val component: NetworkComponent) : Details(SettingsComponent.Page.Network)
        class ChatsAndMedia(val component: ChatsAndMediaComponent) : Details(SettingsComponent.Page.ChatsAndMedia)
        class Appearance(val component: AppearanceComponent) : Details(SettingsComponent.Page.Appearance)
        class About(val component: AboutComponent) : Details(SettingsComponent.Page.About)
    }

    /** A page opened from a subpage. */
    sealed interface Extra {
        class Licenses(val component: LicensesComponent) : Extra
        class Backgrounds(val component: ChatBackgroundsComponent) : Extra
    }

    sealed interface Output {
        /** From the list's Emergency wipe row: the root opens C11. */
        data object EmergencyWipe : Output
    }

    fun interface Factory {
        operator fun invoke(componentContext: ComponentContext, onOutput: (Output) -> Unit): SettingsPanelComponent
    }
}
