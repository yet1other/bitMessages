package com.yet1other.bit.ui.screens.tab.settings.page.privacy

import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import com.arkivanov.decompose.extensions.compose.subscribeAsState
import com.yet1other.bit.feature.tab.settings.page.privacy.PreviewPrivacyComponent
import com.yet1other.bit.feature.tab.settings.page.privacy.PrivacyComponent
import com.yet1other.bit.resources.AppTheme
import com.yet1other.bit.resources.Res
import com.yet1other.bit.resources.ic_block
import com.yet1other.bit.resources.ic_bookmark
import com.yet1other.bit.resources.ic_done_all
import com.yet1other.bit.resources.ic_edit
import com.yet1other.bit.resources.ic_info
import com.yet1other.bit.resources.saved_wipe_erase
import com.yet1other.bit.resources.saved_wipe_erase_off
import com.yet1other.bit.resources.saved_wipe_erase_on
import com.yet1other.bit.resources.saved_wipe_header
import com.yet1other.bit.resources.saved_wipe_note
import com.yet1other.bit.resources.settings_blocked
import com.yet1other.bit.resources.settings_blocked_count
import com.yet1other.bit.resources.settings_blocked_none
import com.yet1other.bit.resources.settings_open_profile_label
import com.yet1other.bit.resources.settings_privacy
import com.yet1other.bit.resources.settings_read_receipts
import com.yet1other.bit.resources.settings_read_receipts_summary
import com.yet1other.bit.resources.settings_typing_indicator
import com.yet1other.bit.resources.settings_typing_indicator_summary
import com.yet1other.bit.resources.settings_verified_header
import com.yet1other.bit.resources.settings_verified_since
import com.yet1other.bit.ui.common.AvatarSize
import com.yet1other.bit.ui.common.GroupedListItem
import com.yet1other.bit.ui.common.GroupedListSection
import com.yet1other.bit.ui.common.GroupedSwitchListItem
import com.yet1other.bit.ui.common.IdentityAvatar
import com.yet1other.bit.ui.screens.tab.settings.component.SettingsChevron
import com.yet1other.bit.ui.screens.tab.settings.component.SettingsNote
import com.yet1other.bit.ui.screens.tab.settings.component.SettingsPage
import com.yet1other.bit.ui.screens.tab.settings.component.SettingsRowIcon
import com.yet1other.bit.ui.screens.tab.settings.component.SettingsRowMinHeight
import com.yet1other.bit.ui.screens.tab.settings.component.settingsDate
import com.yet1other.bit.ui.screens.tab.settings.page.privacy.sheet.blocked.BlockedPeersSheet
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * C10 Privacy and security: Read receipts and Typing indicator (switches) and Blocked peers (opens the list sheet;
 * left out while [PrivacyComponent.Model.blocked] is null), then Verified peers, each opening its profile, then the
 * Emergency wipe group with "Also erase Saved messages" and its note (C16).
 * [showBack]: false when the page sits beside the settings list.
 */
@Composable
internal fun PrivacyContent(component: PrivacyComponent, modifier: Modifier = Modifier, showBack: Boolean = true) {
    val model by component.model.subscribeAsState()
    val rowModifier = Modifier.heightIn(min = SettingsRowMinHeight)

    SettingsPage(
        title = stringResource(Res.string.settings_privacy),
        onBack = if (showBack) component::onBackClicked else null,
        modifier = modifier,
        notSaved = component.notSaved,
    ) {
        val blocked = model.blocked
        val count = if (blocked == null) 2 else 3
        GroupedListSection {
            GroupedSwitchListItem(
                index = 0,
                count = count,
                checked = model.readReceipts,
                onCheckedChange = { component.onReadReceiptsToggled() },
                modifier = rowModifier,
                leadingContent = { SettingsRowIcon(painterResource(Res.drawable.ic_done_all)) },
                supportingContent = { Text(stringResource(Res.string.settings_read_receipts_summary)) },
            ) { Text(stringResource(Res.string.settings_read_receipts)) }
            GroupedSwitchListItem(
                index = 1,
                count = count,
                checked = model.typingIndicator,
                onCheckedChange = { component.onTypingIndicatorToggled() },
                modifier = rowModifier,
                leadingContent = { SettingsRowIcon(painterResource(Res.drawable.ic_edit)) },
                supportingContent = { Text(stringResource(Res.string.settings_typing_indicator_summary)) },
            ) { Text(stringResource(Res.string.settings_typing_indicator)) }
            if (blocked != null) {
                // Opens a sheet, so no chevron.
                GroupedListItem(
                    index = 2,
                    count = count,
                    onClick = component::onBlockedClicked,
                    modifier = rowModifier,
                    leadingContent = { SettingsRowIcon(painterResource(Res.drawable.ic_block)) },
                    supportingContent = {
                        Text(
                            if (blocked > 0) {
                                pluralStringResource(Res.plurals.settings_blocked_count, blocked, blocked)
                            } else {
                                stringResource(Res.string.settings_blocked_none)
                            },
                        )
                    },
                ) { Text(stringResource(Res.string.settings_blocked)) }
            }
        }

        if (model.verified.isNotEmpty()) {
            GroupedListSection(header = stringResource(Res.string.settings_verified_header)) {
                model.verified.forEachIndexed { index, peer ->
                    val openLabel = stringResource(Res.string.settings_open_profile_label, peer.name)
                    GroupedListItem(
                        index = index,
                        count = model.verified.size,
                        onClick = { component.onVerifiedPeerClicked(peer.chat) },
                        modifier = rowModifier.semantics {
                            onClick(label = openLabel) {
                                component.onVerifiedPeerClicked(peer.chat)
                                true
                            }
                        },
                        leadingContent = { IdentityAvatar(peer.initial, peer.colorIndex, AvatarSize.Medium) },
                        supportingContent = { Text(stringResource(Res.string.settings_verified_since, settingsDate(peer.since))) },
                        trailingContent = { SettingsChevron() },
                    ) { Text(peer.name) }
                }
            }
        }

        GroupedListSection(header = stringResource(Res.string.saved_wipe_header)) {
            GroupedSwitchListItem(
                index = 0,
                count = 1,
                checked = model.eraseSaved,
                onCheckedChange = { component.onEraseSavedToggled() },
                modifier = rowModifier,
                leadingContent = { SettingsRowIcon(painterResource(Res.drawable.ic_bookmark)) },
                supportingContent = {
                    Text(
                        stringResource(
                            if (model.eraseSaved) Res.string.saved_wipe_erase_on else Res.string.saved_wipe_erase_off,
                        ),
                    )
                },
            ) { Text(stringResource(Res.string.saved_wipe_erase)) }
        }
        SettingsNote(painterResource(Res.drawable.ic_info), stringResource(Res.string.saved_wipe_note))
    }

    val sheetSlot by component.sheetSlot.subscribeAsState()
    sheetSlot.child?.instance?.let { sheet ->
        when (sheet) {
            is PrivacyComponent.Sheet.Blocked -> BlockedPeersSheet(sheet.component)
        }
    }
}

@Preview
@Composable
private fun PrivacyLightPreview() {
    AppTheme(darkTheme = false) { PrivacyContent(PreviewPrivacyComponent()) }
}

@Preview
@Composable
private fun PrivacyDarkPreview() {
    AppTheme(darkTheme = true) { PrivacyContent(PreviewPrivacyComponent()) }
}

@Preview
@Composable
private fun PrivacyBlockedOpenPreview() {
    AppTheme(darkTheme = false) { PrivacyContent(PreviewPrivacyComponent(blockedOpen = true)) }
}
