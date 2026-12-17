package com.yet1other.bit.ui.screens.tab.settings.list

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.arkivanov.decompose.extensions.compose.subscribeAsState
import com.yet1other.bit.domain.settings.LiveHistory
import com.yet1other.bit.domain.settings.ThemeMode
import com.yet1other.bit.feature.tab.settings.list.PreviewSettingsComponent
import com.yet1other.bit.feature.tab.settings.list.SettingsComponent
import com.yet1other.bit.resources.AppTheme
import com.yet1other.bit.resources.AppTokens
import com.yet1other.bit.resources.Res
import com.yet1other.bit.resources.action_edit
import com.yet1other.bit.resources.common_collapsed
import com.yet1other.bit.resources.common_expanded
import com.yet1other.bit.resources.ic_bluetooth
import com.yet1other.bit.resources.ic_delete_forever
import com.yet1other.bit.resources.ic_edit
import com.yet1other.bit.resources.ic_expand_less
import com.yet1other.bit.resources.ic_expand_more
import com.yet1other.bit.resources.ic_forum
import com.yet1other.bit.resources.ic_info
import com.yet1other.bit.resources.ic_lock
import com.yet1other.bit.resources.ic_notifications
import com.yet1other.bit.resources.ic_palette
import com.yet1other.bit.resources.ic_photo_camera
import com.yet1other.bit.resources.ic_qr_code
import com.yet1other.bit.resources.ic_warning
import com.yet1other.bit.resources.settings_about
import com.yet1other.bit.resources.settings_appearance
import com.yet1other.bit.resources.settings_blocked_short
import com.yet1other.bit.resources.settings_chats_media
import com.yet1other.bit.resources.settings_edit_label
import com.yet1other.bit.resources.settings_fingerprint_closed_label
import com.yet1other.bit.resources.settings_fingerprint_open_label
import com.yet1other.bit.resources.settings_history_short
import com.yet1other.bit.resources.settings_live_short_clear
import com.yet1other.bit.resources.settings_live_short_day
import com.yet1other.bit.resources.settings_my_qr
import com.yet1other.bit.resources.settings_network
import com.yet1other.bit.resources.settings_network_summary_both
import com.yet1other.bit.resources.settings_network_summary_mesh
import com.yet1other.bit.resources.settings_network_summary_off
import com.yet1other.bit.resources.settings_network_warning_label
import com.yet1other.bit.resources.settings_no_recovery
import com.yet1other.bit.resources.settings_notif_summary_groups
import com.yet1other.bit.resources.settings_notif_summary_hidden
import com.yet1other.bit.resources.settings_notif_summary_messages
import com.yet1other.bit.resources.settings_notif_summary_none
import com.yet1other.bit.resources.settings_notif_summary_reactions
import com.yet1other.bit.resources.settings_notif_summary_shown
import com.yet1other.bit.resources.settings_notifications
import com.yet1other.bit.resources.settings_outbox_short
import com.yet1other.bit.resources.settings_paired_short
import com.yet1other.bit.resources.settings_photo_change_label
import com.yet1other.bit.resources.settings_privacy
import com.yet1other.bit.resources.settings_receipts_off
import com.yet1other.bit.resources.settings_receipts_on
import com.yet1other.bit.resources.settings_title
import com.yet1other.bit.resources.settings_verified_short
import com.yet1other.bit.resources.settings_version
import com.yet1other.bit.resources.settings_wipe
import com.yet1other.bit.resources.settings_wipe_summary
import com.yet1other.bit.resources.theme_dark
import com.yet1other.bit.resources.theme_light
import com.yet1other.bit.resources.theme_system_summary
import com.yet1other.bit.ui.common.AvatarBadge
import com.yet1other.bit.ui.common.AvatarSize
import com.yet1other.bit.ui.common.GroupedListDefaults
import com.yet1other.bit.ui.common.GroupedListSection
import com.yet1other.bit.ui.common.IdentityAvatar
import com.yet1other.bit.ui.common.isLargeText
import com.yet1other.bit.ui.screens.tab.settings.component.SettingsChevron
import com.yet1other.bit.ui.screens.tab.settings.component.SettingsNavRow
import com.yet1other.bit.ui.screens.tab.settings.component.SettingsNote
import com.yet1other.bit.ui.screens.tab.settings.component.SettingsRowIcon
import com.yet1other.bit.ui.screens.tab.settings.component.SettingsRowMinHeight
import com.yet1other.bit.ui.screens.tab.settings.component.settingsButtonShapes
import com.yet1other.bit.ui.screens.tab.settings.dialog.nickname.EditNicknameDialog
import com.yet1other.bit.ui.screens.tab.settings.dialog.qr.MyQrCodeDialog
import com.yet1other.bit.ui.screens.tab.settings.sheet.photo.ProfilePhotoSheet
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import com.yet1other.bit.feature.tab.settings.list.SettingsComponent.Row as SettingsRow

/**
 * C10 Settings list (Settings.dc.html): the identity card, the "only on this phone" note, the rows the Model holds
 * and Emergency wipe in a group of its own. The tab has no visible title: a hidden heading names it.
 * [selected]: the page open beside the list on a wide window; its row shows as selected.
 */
@Composable
internal fun SettingsContent(
    component: SettingsComponent,
    modifier: Modifier = Modifier,
    selected: SettingsComponent.Page? = null,
) {
    val model by component.model.subscribeAsState()
    val title = stringResource(Res.string.settings_title)

    Box(
        modifier
            .fillMaxSize()
            .background(GroupedListDefaults.pageColor)
            .semantics { paneTitle = title },
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(horizontal = 16.dp),
        ) {
            // The tab's heading for screen readers; nothing visible (the design shows no title on this tab).
            Spacer(
                Modifier
                    .size(1.dp)
                    .semantics {
                        heading()
                        contentDescription = title
                    },
            )
            // 1 dp spacer + 15 dp: the card's 16 dp top margin.
            IdentityCard(model, component, Modifier.padding(top = 15.dp))
            SettingsNote(painterResource(Res.drawable.ic_info), stringResource(Res.string.settings_no_recovery))
            if (model.rows.isNotEmpty()) {
                GroupedListSection {
                    model.rows.forEachIndexed { index, row ->
                        SettingsRowItem(
                            row = row,
                            index = index,
                            count = model.rows.size,
                            selected = selected != null && row.page == selected,
                            component = component,
                        )
                    }
                }
            }
            if (model.canEmergencyWipe) {
                GroupedListSection {
                    val error = MaterialTheme.colorScheme.error
                    SettingsNavRow(
                        index = 0,
                        count = 1,
                        title = stringResource(Res.string.settings_wipe),
                        titleColor = error,
                        onClick = component::onEmergencyWipeClicked,
                        modifier = Modifier.heightIn(min = SettingsRowMinHeight),
                        leadingContent = { SettingsRowIcon(painterResource(Res.drawable.ic_delete_forever), tint = error) },
                        supportingContent = { Text(stringResource(Res.string.settings_wipe_summary)) },
                        trailingContent = { SettingsChevron() },
                    )
                }
            }
            Spacer(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)))
        }

        val dialogSlot by component.dialogSlot.subscribeAsState()
        dialogSlot.child?.instance?.let { dialog ->
            when (dialog) {
                is SettingsComponent.Dialog.MyQrCode -> MyQrCodeDialog(dialog.component)
                is SettingsComponent.Dialog.EditNickname -> EditNicknameDialog(dialog.component)
            }
        }

        val sheetSlot by component.sheetSlot.subscribeAsState()
        sheetSlot.child?.instance?.let { sheet ->
            when (sheet) {
                is SettingsComponent.Sheet.Photo ->
                    ProfilePhotoSheet(sheet.component, onDismissRequest = component::onSheetDismissed)
            }
        }
    }
}

/** Surface-bright, corner 20, padding 16: avatar, nickname, status and fingerprint, then My QR code and Edit. */
@Composable
private fun IdentityCard(model: SettingsComponent.Model, component: SettingsComponent, modifier: Modifier = Modifier) {
    val cardColor = GroupedListDefaults.rowColor
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(GroupedListDefaults.OuterCorner),
        color = cardColor,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            val details: @Composable (Modifier) -> Unit = { detailsModifier ->
                Column(detailsModifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(model.nickname, style = MaterialTheme.typography.titleLarge)
                    model.status?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    FingerprintButton(model.fingerprint, model.fingerprintOpen, component::onFingerprintToggled)
                }
            }
            if (isLargeText) {
                // At 200% and up the name and the fingerprint take the full width under the avatar.
                CardAvatar(model, cardColor, component::onPhotoClicked)
                details(Modifier.fillMaxWidth())
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    CardAvatar(model, cardColor, component::onPhotoClicked)
                    details(Modifier.weight(1f))
                }
            }
            // Small (40 dp) buttons; M3 buttons keep a 48 dp touch target themselves.
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val height = ButtonDefaults.MinHeight
                if (model.canShowMyQrCode) {
                    FilledTonalButton(
                        onClick = component::onMyQrCodeClicked,
                        shapes = settingsButtonShapes(height),
                        contentPadding = ButtonDefaults.contentPaddingFor(height, hasStartIcon = true),
                    ) {
                        SmallButtonIcon(painterResource(Res.drawable.ic_qr_code))
                        Text(stringResource(Res.string.settings_my_qr))
                    }
                }
                val editLabel = stringResource(Res.string.settings_edit_label)
                OutlinedButton(
                    onClick = component::onEditClicked,
                    shapes = settingsButtonShapes(height),
                    modifier = Modifier.semantics { contentDescription = editLabel },
                    contentPadding = ButtonDefaults.contentPaddingFor(height, hasStartIcon = true),
                ) {
                    SmallButtonIcon(painterResource(Res.drawable.ic_edit))
                    Text(stringResource(Res.string.action_edit))
                }
            }
        }
    }
}

@Composable
private fun SmallButtonIcon(painter: Painter) {
    Icon(painter, contentDescription = null, modifier = Modifier.size(ButtonDefaults.SmallIconSize))
    Spacer(Modifier.size(ButtonDefaults.iconSpacingFor(ButtonDefaults.MinHeight)))
}

/** 72 dp avatar; with photo editing it is a button with a camera badge ringed in the card colour. */
@Composable
private fun CardAvatar(model: SettingsComponent.Model, cardColor: Color, onPhotoClicked: () -> Unit) {
    if (!model.canEditPhoto) {
        IdentityAvatar(initial = model.initial, colorIndex = model.colorIndex, size = AvatarSize.ExtraLarge)
        return
    }
    val colors = MaterialTheme.colorScheme
    val label = stringResource(Res.string.settings_photo_change_label)
    IdentityAvatar(
        initial = model.initial,
        colorIndex = model.colorIndex,
        size = AvatarSize.ExtraLarge,
        // Outer to the avatar's own clearAndSetSemantics, so the button and its label stay. Unbounded ripple: a clip
        // would cut the badge, which sits partly outside the circle.
        modifier = Modifier
            .clickable(
                interactionSource = null,
                indication = ripple(bounded = false, radius = AvatarSize.ExtraLarge / 2),
                role = Role.Button,
                onClick = onPhotoClicked,
            )
            .semantics { contentDescription = label },
        badge = {
            AvatarBadge(
                icon = painterResource(Res.drawable.ic_photo_camera),
                size = 28.dp,
                ringColor = cardColor,
                containerColor = colors.secondaryContainer,
                contentColor = colors.onSecondaryContainer,
            )
        },
    )
}

/**
 * The fingerprint under the nickname: the first 2 groups and "…" when closed, all 8 (wrapping) when open. Screen
 * readers hear the groups spelled: "Fingerprint starts 3 F 2 A, 9 C 1 E. Show all", and expanded or collapsed.
 */
@Composable
private fun FingerprintButton(fingerprint: String, open: Boolean, onToggle: () -> Unit) {
    val groups = fingerprint.split(' ').filter { it.isNotEmpty() }
    val visible = if (open) groups else groups.take(2)
    val shown = visible.joinToString(" ") + if (open || groups.size <= 2) "" else " …"
    val spelled = visible.joinToString(", ") { group -> group.toList().joinToString(" ") }
    val label = stringResource(
        if (open) Res.string.settings_fingerprint_open_label else Res.string.settings_fingerprint_closed_label,
        spelled,
    )
    val state = stringResource(if (open) Res.string.common_expanded else Res.string.common_collapsed)

    Row(
        modifier = Modifier
            .heightIn(min = AppTokens.Size.touchTarget)
            .clip(MaterialTheme.shapes.small)
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics {
                contentDescription = label
                stateDescription = state
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = shown,
            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .weight(1f, fill = false)
                .clearAndSetSemantics { },
        )
        Icon(
            painter = painterResource(if (open) Res.drawable.ic_expand_less else Res.drawable.ic_expand_more),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(AppTokens.Size.iconMedium),
        )
    }
}

/** One row of the main group with the summary the design gives it. */
@Composable
private fun SettingsRowItem(
    row: SettingsRow,
    index: Int,
    count: Int,
    selected: Boolean,
    component: SettingsComponent,
) {
    val rowModifier = Modifier.heightIn(min = SettingsRowMinHeight)
    val chevron: @Composable () -> Unit = { SettingsChevron() }
    when (row) {
        is SettingsRow.Privacy -> SettingsNavRow(
            index = index,
            count = count,
            title = stringResource(Res.string.settings_privacy),
            onClick = component::onPrivacyClicked,
            modifier = rowModifier,
            selected = selected,
            leadingContent = { SettingsRowIcon(painterResource(Res.drawable.ic_lock)) },
            supportingContent = { Text(privacySummary(row)) },
            trailingContent = chevron,
        )

        is SettingsRow.Notifications -> SettingsNavRow(
            index = index,
            count = count,
            title = stringResource(Res.string.settings_notifications),
            onClick = component::onNotificationsClicked,
            modifier = rowModifier,
            selected = selected,
            leadingContent = { SettingsRowIcon(painterResource(Res.drawable.ic_notifications)) },
            supportingContent = { Text(notificationsSummary(row)) },
            trailingContent = chevron,
        )

        is SettingsRow.Network -> NetworkRow(row, index, count, selected, rowModifier, component)

        is SettingsRow.ChatsAndMedia -> SettingsNavRow(
            index = index,
            count = count,
            title = stringResource(Res.string.settings_chats_media),
            onClick = component::onChatsAndMediaClicked,
            modifier = rowModifier,
            selected = selected,
            leadingContent = { SettingsRowIcon(painterResource(Res.drawable.ic_forum)) },
            supportingContent = { Text(chatsAndMediaSummary(row)) },
            trailingContent = chevron,
        )

        is SettingsRow.Appearance -> SettingsNavRow(
            index = index,
            count = count,
            title = stringResource(Res.string.settings_appearance),
            onClick = component::onAppearanceClicked,
            modifier = rowModifier,
            selected = selected,
            leadingContent = { SettingsRowIcon(painterResource(Res.drawable.ic_palette)) },
            supportingContent = {
                Text(
                    stringResource(
                        when (row.theme) {
                            ThemeMode.System -> Res.string.theme_system_summary
                            ThemeMode.Light -> Res.string.theme_light
                            ThemeMode.Dark -> Res.string.theme_dark
                        },
                    ),
                )
            },
            trailingContent = chevron,
        )

        is SettingsRow.About -> SettingsNavRow(
            index = index,
            count = count,
            title = stringResource(Res.string.settings_about),
            onClick = component::onAboutClicked,
            modifier = rowModifier,
            selected = selected,
            leadingContent = { SettingsRowIcon(painterResource(Res.drawable.ic_info)) },
            supportingContent = { Text(stringResource(Res.string.settings_version, row.version)) },
            trailingContent = chevron,
        )
    }
}

/** Bluetooth off: the warning icon and summary in the error colour, read as "Network. Warning: Bluetooth is off". */
@Composable
private fun NetworkRow(
    row: SettingsRow.Network,
    index: Int,
    count: Int,
    selected: Boolean,
    modifier: Modifier,
    component: SettingsComponent,
) {
    val error = MaterialTheme.colorScheme.error
    val warningLabel = stringResource(Res.string.settings_network_warning_label)
    SettingsNavRow(
        index = index,
        count = count,
        title = stringResource(Res.string.settings_network),
        titleModifier = if (row.bluetoothOn) Modifier else Modifier.semantics { contentDescription = warningLabel },
        onClick = component::onNetworkClicked,
        modifier = modifier,
        selected = selected,
        leadingContent = {
            if (row.bluetoothOn) {
                SettingsRowIcon(painterResource(Res.drawable.ic_bluetooth))
            } else {
                SettingsRowIcon(painterResource(Res.drawable.ic_warning), tint = error)
            }
        },
        supportingContent = {
            if (row.bluetoothOn) {
                Text(networkSummary(row))
            } else {
                Text(
                    text = stringResource(Res.string.settings_network_summary_off),
                    color = error,
                    modifier = Modifier.clearAndSetSemantics { },
                )
            }
        },
        trailingContent = { SettingsChevron() },
    )
}

private const val Separator = " · "

/** The subpage a row opens, so the row shows as selected while that page is open beside the list. */
private val SettingsRow.page: SettingsComponent.Page?
    get() = when (this) {
        is SettingsRow.Privacy -> SettingsComponent.Page.Privacy
        is SettingsRow.ChatsAndMedia -> SettingsComponent.Page.ChatsAndMedia
        is SettingsRow.Appearance -> SettingsComponent.Page.Appearance
        is SettingsRow.About -> SettingsComponent.Page.About
        is SettingsRow.Notifications, is SettingsRow.Network -> null
    }

/** "History 7 days · Outbox 72 h"; while neither exists, the Live area history alone. */
@Composable
private fun chatsAndMediaSummary(row: SettingsRow.ChatsAndMedia): String {
    val parts = listOfNotNull(
        row.groupHistory?.days?.let { pluralStringResource(Res.plurals.settings_history_short, it, it) },
        row.outboxPeriod?.hours?.let { stringResource(Res.string.settings_outbox_short, it) },
    )
    if (parts.isNotEmpty()) return parts.joinToString(Separator)
    return stringResource(
        when (row.liveHistory) {
            LiveHistory.ClearOnLeave -> Res.string.settings_live_short_clear
            LiveHistory.OneDay -> Res.string.settings_live_short_day
        },
    )
}

/** "Read receipts on · 1 blocked · 2 verified"; a zero count is left out. */
@Composable
private fun privacySummary(row: SettingsRow.Privacy): String = buildList {
    add(stringResource(if (row.readReceipts) Res.string.settings_receipts_on else Res.string.settings_receipts_off))
    if (row.blocked > 0) add(pluralStringResource(Res.plurals.settings_blocked_short, row.blocked, row.blocked))
    if (row.verified > 0) add(pluralStringResource(Res.plurals.settings_verified_short, row.verified, row.verified))
}.joinToString(Separator)

/** "Messages, groups, reactions · text hidden when locked"; no lock-screen part where the system decides (iPhone). */
@Composable
private fun notificationsSummary(row: SettingsRow.Notifications): String {
    val on = buildList {
        if (row.messages) add(stringResource(Res.string.settings_notif_summary_messages))
        if (row.groups) add(stringResource(Res.string.settings_notif_summary_groups))
        if (row.reactions) add(stringResource(Res.string.settings_notif_summary_reactions))
    }
    if (on.isEmpty()) return stringResource(Res.string.settings_notif_summary_none)
    val kinds = on.joinToString(", ").replaceFirstChar { it.titlecase() }
    val lock = when (row.textOnLockScreen) {
        null -> null
        true -> stringResource(Res.string.settings_notif_summary_shown)
        false -> stringResource(Res.string.settings_notif_summary_hidden)
    }
    return if (lock == null) kinds else kinds + Separator + lock
}

/** "Bluetooth mesh and fast transfer on · 2 paired" (Bluetooth on). */
@Composable
private fun networkSummary(row: SettingsRow.Network): String {
    val state = stringResource(
        if (row.fastTransfer) Res.string.settings_network_summary_both else Res.string.settings_network_summary_mesh,
    )
    return if (row.paired > 0) {
        state + Separator + pluralStringResource(Res.plurals.settings_paired_short, row.paired, row.paired)
    } else {
        state
    }
}

@Preview
@Composable
private fun SettingsLightPreview() {
    AppTheme(darkTheme = false) { SettingsContent(PreviewSettingsComponent()) }
}

@Preview
@Composable
private fun SettingsDarkPreview() {
    AppTheme(darkTheme = true) { SettingsContent(PreviewSettingsComponent()) }
}

/** Bluetooth off, with About open beside the list (selected row). */
@Preview
@Composable
private fun SettingsBluetoothOffPreview() {
    AppTheme(darkTheme = false) {
        SettingsContent(PreviewSettingsComponent(bluetoothOff = true), selected = SettingsComponent.Page.About)
    }
}

@Preview
@Composable
private fun SettingsBluetoothOffDarkPreview() {
    AppTheme(darkTheme = true) {
        SettingsContent(PreviewSettingsComponent(bluetoothOff = true), selected = SettingsComponent.Page.About)
    }
}
