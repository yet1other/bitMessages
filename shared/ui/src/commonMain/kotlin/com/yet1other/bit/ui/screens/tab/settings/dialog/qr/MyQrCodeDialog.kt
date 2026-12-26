package com.yet1other.bit.ui.screens.tab.settings.dialog.qr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.arkivanov.decompose.extensions.compose.subscribeAsState
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.feature.tab.settings.dialog.qr.MyQrCodeComponent
import com.yet1other.bit.feature.tab.settings.dialog.qr.MyQrCodeComponent.Outcome
import com.yet1other.bit.feature.tab.settings.dialog.qr.PreviewMyQrCodeComponent
import com.yet1other.bit.resources.AppTheme
import com.yet1other.bit.resources.Res
import com.yet1other.bit.resources.block_done
import com.yet1other.bit.resources.chat_blocked_body
import com.yet1other.bit.resources.common_close
import com.yet1other.bit.resources.common_not_saved
import com.yet1other.bit.resources.fingerprint
import com.yet1other.bit.resources.ic_block
import com.yet1other.bit.resources.ic_gpp_bad
import com.yet1other.bit.resources.ic_info
import com.yet1other.bit.resources.ic_verified
import com.yet1other.bit.resources.onboarding_fingerprint_label
import com.yet1other.bit.resources.profile_block
import com.yet1other.bit.resources.profile_verify_different_body
import com.yet1other.bit.resources.profile_verify_different_stays_body
import com.yet1other.bit.resources.profile_verify_each_other_body
import com.yet1other.bit.resources.profile_verify_each_other_title
import com.yet1other.bit.resources.profile_verify_friends
import com.yet1other.bit.resources.profile_verify_late_body
import com.yet1other.bit.resources.profile_verify_late_title
import com.yet1other.bit.resources.profile_verify_not_verified
import com.yet1other.bit.resources.profile_verify_show_again
import com.yet1other.bit.resources.settings_my_qr
import com.yet1other.bit.ui.common.AvatarSize
import com.yet1other.bit.ui.common.FingerprintBlock
import com.yet1other.bit.ui.common.PeerAvatar
import com.yet1other.bit.ui.common.peerNameWithCode
import com.yet1other.bit.ui.screens.block.BlockPeerDialog
import com.yet1other.bit.ui.screens.tab.settings.component.settingsButtonShapes
import com.yet1other.bit.ui.screens.verify.ConfirmCodeDialog
import com.yet1other.bit.ui.screens.verify.RotatingQrCode
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * C10 My QR code: your avatar with the nickname, the QR code of now and the fingerprint (spelled for screen readers); Close. After somebody
 * scanned it and you answered, what came of it, with "Show my code again". Follows a rename while open (the Model does).
 */
@Composable
internal fun MyQrCodeDialog(component: MyQrCodeComponent, modifier: Modifier = Modifier) {
    val model by component.model.subscribeAsState()
    val dialogSlot by component.dialogSlot.subscribeAsState()
    val blockSlot by component.blockSlot.subscribeAsState()
    val outcome = model.outcome

    AlertDialog(
        onDismissRequest = component::onCloseClicked,
        modifier = modifier,
        icon = outcome?.let { { Icon(painterResource(it.kind.icon()), contentDescription = null) } },
        // A person who can be blocked now is a warning.
        iconContentColor = if (outcome?.canBlock == true) MaterialTheme.colorScheme.error else AlertDialogDefaults.iconContentColor,
        title = { Text(if (outcome == null) stringResource(Res.string.settings_my_qr) else outcomeTitle(outcome)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (outcome == null) {
                    Code(model.identity, model.qrText)
                } else {
                    Text(outcomeText(outcome), Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite })
                    if (outcome.blockNotSaved) {
                        Text(
                            text = stringResource(Res.string.common_not_saved),
                            modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (outcome.canBlock) BlockButton(peerNameWithCode(outcome.name), component::onBlockClicked)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = component::onCloseClicked, shapes = settingsButtonShapes()) {
                Text(stringResource(Res.string.common_close))
            }
        },
        dismissButton = outcome?.let {
            {
                TextButton(onClick = component::onShowCodeClicked, shapes = settingsButtonShapes()) {
                    Text(stringResource(Res.string.profile_verify_show_again))
                }
            }
        },
    )
    when (val dialog = dialogSlot.child?.instance) {
        is MyQrCodeComponent.Dialog.ConfirmCode -> key(dialog.component) { ConfirmCodeDialog(dialog.component) }
        null -> Unit
    }
    blockSlot.child?.instance?.let { BlockPeerDialog(it) }
}

/** As on the Verify page: a text button in the error colour. */
@Composable
private fun BlockButton(name: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        shapes = settingsButtonShapes(),
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
        contentPadding = ButtonDefaults.TextButtonWithIconContentPadding,
    ) {
        Icon(painterResource(Res.drawable.ic_block), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text(stringResource(Res.string.profile_block, name))
    }
}

@Composable
private fun Code(identity: MyQrCodeComponent.Identity, qrText: String?) {
    val spelled = identity.fingerprint.split(' ').filter { it.isNotEmpty() }.joinToString(", ") { it.toList().joinToString(" ") }
    val fingerprintLabel = stringResource(Res.string.onboarding_fingerprint_label, spelled)
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        identity.avatar?.let { PeerAvatar(it, identity.initial, AvatarSize.Medium) }
        Text(identity.nickname, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
    }
    RotatingQrCode(qrText)
    FingerprintBlock(
        label = stringResource(Res.string.fingerprint),
        fingerprint = identity.fingerprint,
        // 5 and 3 groups, as on the Verify page.
        modifier = Modifier.widthIn(max = 288.dp).clearAndSetSemantics { contentDescription = fingerprintLabel },
    )
    Text(
        text = stringResource(Res.string.profile_verify_friends),
        style = MaterialTheme.typography.bodySmall,
        textAlign = TextAlign.Center,
    )
}

private fun Outcome.Kind.icon(): DrawableResource = when (this) {
    Outcome.Kind.Verified -> Res.drawable.ic_verified
    Outcome.Kind.Different, Outcome.Kind.DifferentMarkStays -> Res.drawable.ic_gpp_bad
    Outcome.Kind.Blocked -> Res.drawable.ic_block
    Outcome.Kind.TooLate -> Res.drawable.ic_info
}

@Composable
private fun outcomeTitle(outcome: Outcome): String = when (outcome.kind) {
    Outcome.Kind.Verified -> stringResource(Res.string.profile_verify_each_other_title, peerNameWithCode(outcome.name))
    Outcome.Kind.Different, Outcome.Kind.DifferentMarkStays -> stringResource(Res.string.profile_verify_not_verified)
    Outcome.Kind.Blocked -> stringResource(Res.string.block_done, peerNameWithCode(outcome.name))
    Outcome.Kind.TooLate -> stringResource(Res.string.profile_verify_late_title)
}

@Composable
private fun outcomeText(outcome: Outcome): String = stringResource(
    when (outcome.kind) {
        Outcome.Kind.Verified -> Res.string.profile_verify_each_other_body
        Outcome.Kind.Different -> Res.string.profile_verify_different_body
        Outcome.Kind.DifferentMarkStays -> Res.string.profile_verify_different_stays_body
        Outcome.Kind.Blocked -> Res.string.chat_blocked_body
        Outcome.Kind.TooLate -> Res.string.profile_verify_late_body
    },
    peerNameWithCode(outcome.name),
)

@Preview
@Composable
private fun MyQrCodeDialogLightPreview() {
    AppTheme(darkTheme = false) { MyQrCodeDialog(PreviewMyQrCodeComponent()) }
}

@Preview
@Composable
private fun MyQrCodeDialogDarkPreview() {
    AppTheme(darkTheme = true) { MyQrCodeDialog(PreviewMyQrCodeComponent()) }
}

@Preview
@Composable
private fun MyQrCodeDialogDifferentPreview() {
    AppTheme(darkTheme = false) { MyQrCodeDialog(PreviewMyQrCodeComponent(Outcome(Outcome.Kind.Different, PeerId(1), PeerName("Sam K.", "7C41")))) }
}
