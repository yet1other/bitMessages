package com.yet1other.bit.ui.screens.tab.settings.page.privacy.sheet.blocked

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.arkivanov.decompose.extensions.compose.subscribeAsState
import com.yet1other.bit.feature.tab.settings.page.privacy.sheet.blocked.BlockedPeersComponent
import com.yet1other.bit.feature.tab.settings.page.privacy.sheet.blocked.BlockedPeersComponent.Notice
import com.yet1other.bit.feature.tab.settings.page.privacy.sheet.blocked.PreviewBlockedPeersComponent
import com.yet1other.bit.resources.AppTheme
import com.yet1other.bit.resources.Res
import com.yet1other.bit.resources.common_not_saved
import com.yet1other.bit.resources.home_snackbar_undo
import com.yet1other.bit.resources.peer_name
import com.yet1other.bit.resources.settings_blocked
import com.yet1other.bit.resources.settings_blocked_body
import com.yet1other.bit.resources.settings_blocked_empty
import com.yet1other.bit.resources.settings_blocked_since
import com.yet1other.bit.resources.settings_unblock
import com.yet1other.bit.resources.settings_unblock_label
import com.yet1other.bit.resources.settings_unblocked
import com.yet1other.bit.ui.common.AppModalBottomSheet
import com.yet1other.bit.ui.common.AvatarSize
import com.yet1other.bit.ui.common.PeerAvatar
import com.yet1other.bit.ui.common.PeerNameLine
import com.yet1other.bit.ui.common.TextBesideButton
import com.yet1other.bit.ui.common.peerNameText
import com.yet1other.bit.ui.screens.tab.settings.component.settingsButtonShapes
import com.yet1other.bit.ui.screens.tab.settings.component.settingsDate
import kotlinx.coroutines.flow.collectLatest
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/**
 * The Blocked peers sheet: under a title that stays, each peer with the date and Unblock ("Unblock Alex" for screen readers), or
 * "No blocked peers." The snackbar with Undo is the sheet's own: one of the page would be under it.
 */
@Composable
internal fun BlockedPeersSheet(component: BlockedPeersComponent) {
    AppModalBottomSheet(onDismissRequest = component::onDismissed) {
        BlockedPeersSheetBody(component)
    }
}

@Composable
private fun ColumnScope.BlockedPeersSheetBody(component: BlockedPeersComponent) {
    val model by component.model.subscribeAsState()
    val snackbars = remember { SnackbarHostState() }
    NoticeEffect(component, snackbars)

    Text(
        text = stringResource(Res.string.settings_blocked),
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 4.dp).semantics { heading() },
    )
    val peers = model.peers
    if (peers?.isEmpty() != true) {
        Text(
            text = stringResource(Res.string.settings_blocked_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
        )
    }
    // High enough for the snackbar beside a row, so the sheet does not jump when the last one leaves.
    Box(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = 160.dp)) {
        if (peers?.isEmpty() == true) {
            Text(
                text = stringResource(Res.string.settings_blocked_empty),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
            )
        } else {
            LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
                items(peers.orEmpty(), key = { it.peer.value }) { item ->
                    BlockedPeerRow(item, onUnblock = { component.onUnblockClicked(item.peer) }, Modifier.animateItem())
                }
            }
        }
        SnackbarHost(snackbars, Modifier.align(Alignment.BottomCenter))
    }
}

/** A new notice takes the place of one that is showing: its Undo is then gone. */
@Composable
private fun NoticeEffect(component: BlockedPeersComponent, host: SnackbarHostState) {
    LaunchedEffect(component, host) {
        component.notices.collectLatest { notice ->
            when (notice) {
                is Notice.Unblocked -> {
                    val name = notice.name.nickname?.let { "\u2068$it\u2069" } ?: getString(Res.string.peer_name, notice.name.code)
                    val answer = host.showSnackbar(
                        message = getString(Res.string.settings_unblocked, name),
                        actionLabel = getString(Res.string.home_snackbar_undo),
                        duration = SnackbarDuration.Long,
                    )
                    if (answer == SnackbarResult.ActionPerformed) component.onUndoClicked(notice.peer)
                }
                Notice.NotSaved -> host.showSnackbar(getString(Res.string.common_not_saved), duration = SnackbarDuration.Short)
            }
        }
    }
}

/** At least 64 dp: avatar 40, name and "Blocked 10 Nov", Unblock. */
@Composable
private fun BlockedPeerRow(item: BlockedPeersComponent.Item, onUnblock: () -> Unit, modifier: Modifier = Modifier) {
    val unblockLabel = stringResource(Res.string.settings_unblock_label, peerNameText(item.name))
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 24.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PeerAvatar(item.avatar, item.initial, AvatarSize.Medium)
        TextBesideButton(minTextWidth = 112.dp, Modifier.weight(1f)) {
            Column(Modifier.semantics(mergeDescendants = true) { }) {
                PeerNameLine(item.name, MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    text = stringResource(Res.string.settings_blocked_since, settingsDate(item.since)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(
                onClick = onUnblock,
                shapes = settingsButtonShapes(),
                modifier = Modifier.semantics { contentDescription = unblockLabel },
            ) { Text(stringResource(Res.string.settings_unblock)) }
        }
    }
}

/** The sheet's body on a surface (a modal sheet does not render in a static preview). */
@Composable
private fun SheetPreview(count: Int) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(top = 24.dp)) { BlockedPeersSheetBody(PreviewBlockedPeersComponent(count)) }
    }
}

@Preview
@Composable
private fun BlockedPeersLightPreview() {
    AppTheme(darkTheme = false) { SheetPreview(count = 2) }
}

@Preview
@Composable
private fun BlockedPeersDarkPreview() {
    AppTheme(darkTheme = true) { SheetPreview(count = 50) }
}

@Preview
@Composable
private fun BlockedPeersEmptyPreview() {
    AppTheme(darkTheme = false) { SheetPreview(count = 0) }
}
