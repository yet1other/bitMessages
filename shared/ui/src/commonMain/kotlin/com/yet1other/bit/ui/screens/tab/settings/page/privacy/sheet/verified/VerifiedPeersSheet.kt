package com.yet1other.bit.ui.screens.tab.settings.page.privacy.sheet.verified

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.arkivanov.decompose.extensions.compose.subscribeAsState
import com.yet1other.bit.feature.tab.settings.page.privacy.sheet.verified.PreviewVerifiedPeersComponent
import com.yet1other.bit.feature.tab.settings.page.privacy.sheet.verified.VerifiedPeersComponent
import com.yet1other.bit.resources.AppTheme
import com.yet1other.bit.resources.Res
import com.yet1other.bit.resources.settings_open_profile_label
import com.yet1other.bit.resources.settings_verified_body
import com.yet1other.bit.resources.settings_verified_empty
import com.yet1other.bit.resources.settings_verified_header
import com.yet1other.bit.resources.settings_verified_since
import com.yet1other.bit.ui.common.AppModalBottomSheet
import com.yet1other.bit.ui.common.AvatarSize
import com.yet1other.bit.ui.common.PeerAvatar
import com.yet1other.bit.ui.common.PeerNameLine
import com.yet1other.bit.ui.common.peerNameText
import com.yet1other.bit.ui.screens.tab.settings.component.SettingsChevron
import com.yet1other.bit.ui.screens.tab.settings.component.settingsDate
import org.jetbrains.compose.resources.stringResource

/** The Verified peers sheet: under a title that stays, each peer with the day, opening the profile, or "No verified peers yet." */
@Composable
internal fun VerifiedPeersSheet(component: VerifiedPeersComponent) {
    AppModalBottomSheet(onDismissRequest = component::onDismissed) {
        VerifiedPeersSheetBody(component)
    }
}

@Composable
private fun ColumnScope.VerifiedPeersSheetBody(component: VerifiedPeersComponent) {
    val model by component.model.subscribeAsState()
    val peers = model.peers

    Text(
        text = stringResource(Res.string.settings_verified_header),
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 4.dp).semantics { heading() },
    )
    Text(
        text = stringResource(if (peers?.isEmpty() == true) Res.string.settings_verified_empty else Res.string.settings_verified_body),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
    )
    LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = 120.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
        items(peers.orEmpty(), key = { it.peer.value }) { item ->
            VerifiedPeerRow(item, onClick = { component.onPeerClicked(item.peer) }, Modifier.animateItem())
        }
    }
}

/** At least 64 dp: avatar 40, name and "Verified 12 Nov", a chevron. */
@Composable
private fun VerifiedPeerRow(item: VerifiedPeersComponent.Item, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(
                onClickLabel = stringResource(Res.string.settings_open_profile_label, peerNameText(item.name)),
                role = Role.Button,
                onClick = onClick,
            )
            .heightIn(min = 64.dp)
            .padding(start = 24.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PeerAvatar(item.avatar, item.initial, AvatarSize.Medium)
        Column(Modifier.weight(1f)) {
            PeerNameLine(item.name, MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            Text(
                text = stringResource(Res.string.settings_verified_since, settingsDate(item.since)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        SettingsChevron()
    }
}

/** The sheet's body on a surface (a modal sheet does not render in a static preview). */
@Composable
private fun SheetPreview(count: Int) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(top = 24.dp)) { VerifiedPeersSheetBody(PreviewVerifiedPeersComponent(count)) }
    }
}

@Preview
@Composable
private fun VerifiedPeersLightPreview() {
    AppTheme(darkTheme = false) { SheetPreview(count = 2) }
}

@Preview
@Composable
private fun VerifiedPeersDarkPreview() {
    AppTheme(darkTheme = true) { SheetPreview(count = 50) }
}

@Preview
@Composable
private fun VerifiedPeersEmptyPreview() {
    AppTheme(darkTheme = false) { SheetPreview(count = 0) }
}
