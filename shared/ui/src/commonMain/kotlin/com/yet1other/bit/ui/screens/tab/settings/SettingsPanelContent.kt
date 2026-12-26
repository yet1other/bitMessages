package com.yet1other.bit.ui.screens.tab.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.arkivanov.decompose.extensions.compose.subscribeAsState
import com.arkivanov.decompose.router.panels.ChildPanelsMode
import com.yet1other.bit.feature.tab.main.panel.settings.SettingsPanelComponent
import com.yet1other.bit.ui.common.AppChildPanels
import com.yet1other.bit.ui.screens.profile.ProfileContent
import com.yet1other.bit.ui.screens.tab.main.PanelPlaceholder
import com.yet1other.bit.ui.screens.tab.settings.list.SettingsContent
import com.yet1other.bit.ui.screens.tab.settings.page.about.AboutContent
import com.yet1other.bit.ui.screens.tab.settings.page.appearance.AppearanceContent
import com.yet1other.bit.ui.screens.tab.settings.page.backgrounds.ChatBackgroundsContent
import com.yet1other.bit.ui.screens.tab.settings.page.chats.ChatsAndMediaContent
import com.yet1other.bit.ui.screens.tab.settings.page.licenses.LicensesContent
import com.yet1other.bit.ui.screens.tab.settings.page.network.NetworkContent
import com.yet1other.bit.ui.screens.tab.settings.page.notifications.NotificationsContent
import com.yet1other.bit.ui.screens.tab.settings.page.privacy.PrivacyContent

/**
 * The Settings tab: the list, the open subpage and a page opened from it (the licenses, from About; the chat
 * backgrounds, from Appearance; a verified peer's profile, from Privacy), one over the other or side by side (the component's mode). Side by side, the open
 * page's row shows as selected and the subpage has no back button; a page opened from it always has one.
 */
@Composable
fun SettingsPanelContent(
    component: SettingsPanelComponent,
    modifier: Modifier = Modifier,
) {
    val panels by component.panels.subscribeAsState()
    val twoPanes = panels.mode != ChildPanelsMode.SINGLE

    AppChildPanels(
        panels = component.panels,
        backHandler = component.backHandler,
        onBack = component::onBackClicked,
        mainChild = {
            SettingsContent(
                component = it.instance,
                selected = if (twoPanes) panels.details?.instance?.page else null,
            )
        },
        detailsChild = {
            when (val details = it.instance) {
                is SettingsPanelComponent.Details.Privacy -> PrivacyContent(details.component, showBack = !twoPanes)
                is SettingsPanelComponent.Details.Notifications ->
                    NotificationsContent(details.component, showBack = !twoPanes)
                is SettingsPanelComponent.Details.Network -> NetworkContent(details.component, showBack = !twoPanes)
                is SettingsPanelComponent.Details.ChatsAndMedia ->
                    ChatsAndMediaContent(details.component, showBack = !twoPanes)
                is SettingsPanelComponent.Details.Appearance ->
                    AppearanceContent(details.component, showBack = !twoPanes)
                is SettingsPanelComponent.Details.About -> AboutContent(details.component, showBack = !twoPanes)
            }
        },
        extraChild = {
            when (val extra = it.instance) {
                is SettingsPanelComponent.Extra.Licenses -> LicensesContent(extra.component)
                is SettingsPanelComponent.Extra.Backgrounds -> ChatBackgroundsContent(extra.component)
                is SettingsPanelComponent.Extra.Profile -> ProfileContent(extra.component)
            }
        },
        modifier = modifier,
        secondPanelPlaceholder = { PanelPlaceholder(text = null) },
    )
}
