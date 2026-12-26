package com.yet1other.bit.ui.screens.tab.settings.page.network

import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import com.arkivanov.decompose.extensions.compose.subscribeAsState
import com.yet1other.bit.feature.tab.settings.page.network.NetworkComponent
import com.yet1other.bit.feature.tab.settings.page.network.NetworkComponent.BatteryMode
import com.yet1other.bit.feature.tab.settings.page.network.PreviewNetworkComponent
import com.yet1other.bit.resources.AppTheme
import com.yet1other.bit.resources.Res
import com.yet1other.bit.resources.ic_battery_saver
import com.yet1other.bit.resources.ic_bluetooth
import com.yet1other.bit.resources.ic_bluetooth_disabled
import com.yet1other.bit.resources.ic_info
import com.yet1other.bit.resources.ic_link_off
import com.yet1other.bit.resources.ic_smartphone
import com.yet1other.bit.resources.ic_wifi_tethering
import com.yet1other.bit.resources.settings_background
import com.yet1other.bit.resources.settings_background_summary
import com.yet1other.bit.resources.settings_battery
import com.yet1other.bit.resources.settings_battery_always
import com.yet1other.bit.resources.settings_battery_always_desc
import com.yet1other.bit.resources.settings_battery_balanced
import com.yet1other.bit.resources.settings_battery_balanced_desc
import com.yet1other.bit.resources.settings_battery_saver
import com.yet1other.bit.resources.settings_battery_saver_desc
import com.yet1other.bit.resources.settings_fast
import com.yet1other.bit.resources.settings_fast_summary
import com.yet1other.bit.resources.settings_mesh
import com.yet1other.bit.resources.settings_mesh_off
import com.yet1other.bit.resources.settings_mesh_off_body
import com.yet1other.bit.resources.settings_mesh_off_confirm
import com.yet1other.bit.resources.settings_mesh_off_title
import com.yet1other.bit.resources.settings_mesh_on
import com.yet1other.bit.resources.settings_network
import com.yet1other.bit.resources.settings_paired_header
import com.yet1other.bit.resources.settings_paired_since
import com.yet1other.bit.resources.settings_pairing_note
import com.yet1other.bit.resources.settings_unpair
import com.yet1other.bit.resources.settings_unpair_body
import com.yet1other.bit.resources.settings_unpair_label
import com.yet1other.bit.resources.settings_unpair_title
import com.yet1other.bit.ui.common.AvatarSize
import com.yet1other.bit.ui.common.GroupedListItem
import com.yet1other.bit.ui.common.GroupedListSection
import com.yet1other.bit.ui.common.GroupedSwitchListItem
import com.yet1other.bit.ui.common.IdentityAvatar
import com.yet1other.bit.ui.screens.tab.settings.component.SettingsNote
import com.yet1other.bit.ui.screens.tab.settings.component.SettingsPage
import com.yet1other.bit.ui.screens.tab.settings.component.SettingsRowIcon
import com.yet1other.bit.ui.screens.tab.settings.component.SettingsRowMinHeight
import com.yet1other.bit.ui.screens.tab.settings.component.settingsButtonShapes
import com.yet1other.bit.ui.screens.tab.settings.component.settingsDate
import com.yet1other.bit.ui.screens.tab.settings.dialog.choice.ChoiceDialog
import com.yet1other.bit.ui.screens.tab.settings.dialog.confirm.ConfirmDialogContent
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * C10 Network: Bluetooth mesh (turning it off asks first; off reads in the error colour), Work in the
 * background, Fast transfer, Battery mode (choice dialog; a null value of the model has no row), Paired devices with Unpair (asks first) and the pairing note. [showBack]: false when the page sits
 * beside the settings list.
 */
@Composable
internal fun NetworkContent(component: NetworkComponent, modifier: Modifier = Modifier, showBack: Boolean = true) {
    val model by component.model.subscribeAsState()
    val rowModifier = Modifier.heightIn(min = SettingsRowMinHeight)

    SettingsPage(
        title = stringResource(Res.string.settings_network),
        onBack = if (showBack) component::onBackClicked else null,
        modifier = modifier,
        notSaved = component.notSaved,
    ) {
        val mesh = model.bluetoothMesh
        val fastTransfer = model.fastTransfer
        val battery = model.battery
        val count = 1 + listOfNotNull(mesh, fastTransfer, battery).size
        GroupedListSection {
            if (mesh != null) {
                GroupedSwitchListItem(
                    index = 0,
                    count = count,
                    checked = mesh,
                    onCheckedChange = { component.onBluetoothMeshToggled() },
                    modifier = rowModifier,
                    leadingContent = { SettingsRowIcon(painterResource(Res.drawable.ic_bluetooth)) },
                    supportingContent = {
                        if (mesh) {
                            Text(stringResource(Res.string.settings_mesh_on))
                        } else {
                            Text(stringResource(Res.string.settings_mesh_off), color = MaterialTheme.colorScheme.error)
                        }
                    },
                ) { Text(stringResource(Res.string.settings_mesh)) }
            }
            val backgroundIndex = if (mesh == null) 0 else 1
            GroupedSwitchListItem(
                index = backgroundIndex,
                count = count,
                checked = model.background,
                onCheckedChange = { component.onBackgroundToggled() },
                modifier = rowModifier,
                leadingContent = { SettingsRowIcon(painterResource(Res.drawable.ic_smartphone)) },
                supportingContent = { Text(stringResource(Res.string.settings_background_summary)) },
            ) { Text(stringResource(Res.string.settings_background)) }
            if (fastTransfer != null) {
                GroupedSwitchListItem(
                    index = backgroundIndex + 1,
                    count = count,
                    checked = fastTransfer,
                    onCheckedChange = { component.onFastTransferToggled() },
                    modifier = rowModifier,
                    leadingContent = { SettingsRowIcon(painterResource(Res.drawable.ic_wifi_tethering)) },
                    supportingContent = { Text(stringResource(Res.string.settings_fast_summary)) },
                ) { Text(stringResource(Res.string.settings_fast)) }
            }
            // Opens a dialog, so no chevron.
            if (battery != null) {
                GroupedListItem(
                    index = count - 1,
                    count = count,
                    onClick = component::onBatteryModeClicked,
                    modifier = rowModifier,
                    leadingContent = { SettingsRowIcon(painterResource(Res.drawable.ic_battery_saver)) },
                    supportingContent = { Text(stringResource(battery.label)) },
                ) { Text(stringResource(Res.string.settings_battery)) }
            }
        }

        if (model.paired.isNotEmpty()) {
            GroupedListSection(header = stringResource(Res.string.settings_paired_header)) {
                model.paired.forEachIndexed { index, peer ->
                    val unpairLabel = stringResource(Res.string.settings_unpair_label, peer.name)
                    GroupedListItem(
                        index = index,
                        count = model.paired.size,
                        onClick = null,
                        modifier = rowModifier,
                        leadingContent = { IdentityAvatar(peer.initial, peer.colorIndex, AvatarSize.Medium) },
                        supportingContent = { Text(stringResource(Res.string.settings_paired_since, settingsDate(peer.since))) },
                        trailingContent = {
                            TextButton(
                                onClick = { component.onUnpairClicked(peer.chat) },
                                shapes = settingsButtonShapes(),
                                modifier = Modifier.semantics { contentDescription = unpairLabel },
                            ) { Text(stringResource(Res.string.settings_unpair)) }
                        },
                    ) { Text(peer.name) }
                }
            }
        }

        if (fastTransfer != null) {
            SettingsNote(painterResource(Res.drawable.ic_info), stringResource(Res.string.settings_pairing_note))
        }
    }

    val dialogSlot by component.dialogSlot.subscribeAsState()
    dialogSlot.child?.instance?.let { dialog ->
        when (dialog) {
            is NetworkComponent.Dialog.MeshOff -> ConfirmDialogContent(
                component = dialog.component,
                title = stringResource(Res.string.settings_mesh_off_title),
                confirmLabel = stringResource(Res.string.settings_mesh_off_confirm),
                text = stringResource(Res.string.settings_mesh_off_body),
                icon = painterResource(Res.drawable.ic_bluetooth_disabled),
            )

            is NetworkComponent.Dialog.Unpair -> ConfirmDialogContent(
                component = dialog.component,
                title = stringResource(Res.string.settings_unpair_title, dialog.peer.name),
                confirmLabel = stringResource(Res.string.settings_unpair),
                text = stringResource(Res.string.settings_unpair_body, dialog.peer.name),
                icon = painterResource(Res.drawable.ic_link_off),
            )

            is NetworkComponent.Dialog.BatteryChoice -> ChoiceDialog(
                component = dialog.component,
                title = stringResource(Res.string.settings_battery),
                optionLabel = { stringResource(it.label) },
                optionDescription = { stringResource(it.description) },
            )
        }
    }
}

private val BatteryMode.label: StringResource
    get() = when (this) {
        BatteryMode.Balanced -> Res.string.settings_battery_balanced
        BatteryMode.BatterySaver -> Res.string.settings_battery_saver
        BatteryMode.AlwaysOn -> Res.string.settings_battery_always
    }

private val BatteryMode.description: StringResource
    get() = when (this) {
        BatteryMode.Balanced -> Res.string.settings_battery_balanced_desc
        BatteryMode.BatterySaver -> Res.string.settings_battery_saver_desc
        BatteryMode.AlwaysOn -> Res.string.settings_battery_always_desc
    }

@Preview
@Composable
private fun NetworkLightPreview() {
    AppTheme(darkTheme = false) { NetworkContent(PreviewNetworkComponent()) }
}

@Preview
@Composable
private fun NetworkDarkPreview() {
    AppTheme(darkTheme = true) { NetworkContent(PreviewNetworkComponent()) }
}

@Preview
@Composable
private fun NetworkMeshOffPreview() {
    AppTheme(darkTheme = false) { NetworkContent(PreviewNetworkComponent(bluetoothMesh = false)) }
}

@Preview
@Composable
private fun NetworkMeshOffDialogPreview() {
    AppTheme(darkTheme = true) { NetworkContent(PreviewNetworkComponent(dialog = PreviewNetworkComponent.DialogKind.MeshOff)) }
}

@Preview
@Composable
private fun NetworkBatteryDialogPreview() {
    AppTheme(darkTheme = false) { NetworkContent(PreviewNetworkComponent(dialog = PreviewNetworkComponent.DialogKind.Battery)) }
}
