package com.yet1other.bit.ui.screens.profile.page.verify

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent
import com.yet1other.bit.resources.AppTokens
import com.yet1other.bit.resources.Res
import com.yet1other.bit.resources.*
import com.yet1other.bit.ui.common.AvatarSize
import com.yet1other.bit.ui.common.IdentityAvatar
import org.jetbrains.compose.resources.stringResource

/* Pieces the verify page and the confirm dialog share: the peer with the start of its fingerprint, the check code. */

/** The nickname, else "Peer 7C41". */
@Composable
internal fun verifyPeerName(peer: VerifyComponent.Peer): String =
    peer.nickname ?: stringResource(Res.string.peer_name, peer.code)

/** Each character spaced and groups joined with commas, for screen readers: "A 7 F 3, 0 9 C 2". */
internal fun spelledGroups(groups: List<String>): String =
    groups.joinToString(", ") { group -> group.toList().joinToString(" ") }

/** Mono with tabular figures: fingerprints, check codes, safety numbers. */
internal fun TextStyle.mono(): TextStyle = copy(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum")

/**
 * Never the nickname alone (Flow-verify): the 40 dp avatar in the identity colour, the name, and the first
 * fingerprint groups in mono with "…". One node: "Sam K., fingerprint starts 7C41, E0B2".
 */
@Composable
internal fun VerifyPeerRow(peer: VerifyComponent.Peer, modifier: Modifier = Modifier) {
    val name = verifyPeerName(peer)
    val label = stringResource(Res.string.profile_verify_fp_start_a11y, name, peer.fingerprintStart.joinToString(", "))
    Row(
        modifier = modifier.clearAndSetSemantics { contentDescription = label },
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IdentityAvatar(initial = peer.initial, colorIndex = peer.colorIndex, size = AvatarSize.Medium)
        Column(Modifier.weight(1f, fill = false)) {
            Text(name, style = MaterialTheme.typography.titleMedium)
            Text(
                text = peer.fingerprintStart.joinToString(" ") + " …",
                style = MaterialTheme.typography.bodyMedium.mono(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * The check code (2 groups of 4 hex) in display-small mono on surface-container-highest; it wraps between the groups
 * at large text. Read as an image: "Check code: A 7 F 3, 0 9 C 2".
 */
@Composable
internal fun CheckCodeBox(checkCode: List<String>, modifier: Modifier = Modifier) {
    val label = stringResource(Res.string.profile_verify_check_a11y, spelledGroups(checkCode))
    Text(
        text = checkCode.joinToString(" "),
        style = MaterialTheme.typography.displaySmall.mono(),
        textAlign = TextAlign.Center,
        modifier = modifier
            .clearAndSetSemantics {
                contentDescription = label
                role = Role.Image
            }
            .background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(AppTokens.Corner.large))
            .padding(horizontal = 24.dp, vertical = 12.dp),
    )
}
