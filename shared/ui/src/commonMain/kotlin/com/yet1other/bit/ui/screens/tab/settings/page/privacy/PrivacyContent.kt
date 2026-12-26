package com.yet1other.bit.ui.screens.tab.settings.page.privacy

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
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
import com.yet1other.bit.resources.ic_verified
import com.yet1other.bit.resources.saved_wipe_erase
import com.yet1other.bit.resources.saved_wipe_erase_off
import com.yet1other.bit.resources.saved_wipe_erase_on
import com.yet1other.bit.resources.saved_wipe_header
import com.yet1other.bit.resources.saved_wipe_note
import com.yet1other.bit.resources.settings_blocked
import com.yet1other.bit.resources.settings_blocked_count
import com.yet1other.bit.resources.settings_blocked_none
import com.yet1other.bit.resources.settings_privacy
import com.yet1other.bit.resources.settings_read_receipts
import com.yet1other.bit.resources.settings_read_receipts_summary
import com.yet1other.bit.resources.settings_typing_indicator
import com.yet1other.bit.resources.settings_typing_indicator_summary
import com.yet1other.bit.resources.settings_verified_header
import com.yet1other.bit.ui.common.GroupedListItem
import com.yet1other.bit.ui.common.GroupedListSection
import com.yet1other.bit.ui.common.GroupedSwitchListItem
import com.yet1other.bit.ui.screens.tab.settings.component.SettingsNote
import com.yet1other.bit.ui.screens.tab.settings.component.SettingsPage
import com.yet1other.bit.ui.screens.tab.settings.component.SettingsRowIcon
import com.yet1other.bit.ui.screens.tab.settings.component.SettingsRowMinHeight
import com.yet1other.bit.ui.screens.tab.settings.page.privacy.sheet.blocked.BlockedPeersSheet
import com.yet1other.bit.ui.screens.tab.settings.page.privacy.sheet.verified.VerifiedPeersSheet
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * C10 Privacy and security: Read receipts and Typing indicator (switches), Blocked peers and Verified peers (each opens
 * its list sheet and is left out while its count is null), then the Emergency wipe group with "Also erase Saved messages"
 * and its note (C16).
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
        val verified = model.verified
        val count = 2 + listOfNotNull(blocked, verified).size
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
                PeersRow(2, count, Res.drawable.ic_block, Res.string.settings_blocked, blocked, onClick = component::onBlockedClicked)
            }
            if (verified != null) {
                PeersRow(count - 1, count, Res.drawable.ic_verified, Res.string.settings_verified_header, verified, onClick = component::onVerifiedClicked)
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
            is PrivacyComponent.Sheet.Verified -> VerifiedPeersSheet(sheet.component)
        }
    }
}

/** "Blocked peers", "3 peers" or "None". Opens a sheet, so no chevron. */
@Composable
private fun ColumnScope.PeersRow(index: Int, count: Int, icon: DrawableResource, title: StringResource, peers: Int, onClick: () -> Unit) {
    GroupedListItem(
        index = index,
        count = count,
        onClick = onClick,
        modifier = Modifier.heightIn(min = SettingsRowMinHeight),
        leadingContent = { SettingsRowIcon(painterResource(icon)) },
        supportingContent = {
            Text(
                if (peers > 0) {
                    pluralStringResource(Res.plurals.settings_blocked_count, peers, peers)
                } else {
                    stringResource(Res.string.settings_blocked_none)
                },
            )
        },
    ) { Text(stringResource(title)) }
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
