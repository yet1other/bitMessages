package com.yet1other.bit.ui.screens.verify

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.yet1other.bit.feature.verify.PersonToVerify
import com.yet1other.bit.resources.*
import com.yet1other.bit.resources.AppTokens
import com.yet1other.bit.resources.Res
import com.yet1other.bit.ui.common.AvatarSize
import com.yet1other.bit.ui.common.PeerAvatar
import com.yet1other.bit.ui.common.peerNameText
import org.jetbrains.compose.resources.stringResource

/* Pieces the verify page and the confirm dialog share: the peer with the start of its fingerprint, the check code. */

/** Each character spaced and groups joined with commas, for screen readers: "A 7 F 3, 0 9 C 2". */
internal fun spelledGroups(groups: List<String>): String =
    groups.joinToString(", ") { group -> group.toList().joinToString(" ") }

/** Mono with tabular figures: fingerprints, check codes, safety numbers. */
internal fun TextStyle.mono(): TextStyle = copy(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum")

/**
 * Never the nickname alone (Flow-verify): the 40 dp avatar, the name, and the first
 * fingerprint groups in mono with "…". One node: "Sam K., fingerprint starts 7 C 4 1, E 0 B 2".
 */
@Composable
internal fun VerifyPeerRow(peer: PersonToVerify, modifier: Modifier = Modifier) {
    val name = peerNameText(peer.name)
    val label = stringResource(Res.string.profile_verify_fp_start_a11y, name, spelledGroups(peer.fingerprintStart))
    Row(
        modifier = modifier.clearAndSetSemantics { contentDescription = label },
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PeerAvatar(peer.avatar, peer.initial, identityColor(peer.name.code), AvatarSize.Medium)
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

/** The first byte of the fingerprint mod 8: the code starts with it. */
private fun identityColor(code: String): Int? = code.take(2).toIntOrNull(16)?.rem(8)

/**
 * The check code (2 groups of 4 hex) in display-small mono on surface-container-highest; it wraps between the groups
 * at large text. Read as an image: "Check code: A 7 F 3, 0 9 C 2". Null while it is computed: the empty box in its place,
 * and the code is announced when it comes.
 */
@Composable
internal fun CheckCodeBox(checkCode: List<String>?, modifier: Modifier = Modifier) {
    val label = checkCode?.let { stringResource(Res.string.profile_verify_check_a11y, spelledGroups(it)) }
    Text(
        text = checkCode?.joinToString(" ") ?: "0000 0000",
        style = MaterialTheme.typography.displaySmall.mono(),
        color = if (checkCode == null) Color.Transparent else Color.Unspecified,
        textAlign = TextAlign.Center,
        modifier = modifier
            .clearAndSetSemantics {
                liveRegion = LiveRegionMode.Polite
                if (label != null) {
                    contentDescription = label
                    role = Role.Image
                }
            }
            .background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(AppTokens.Corner.large))
            .padding(horizontal = 24.dp, vertical = 12.dp),
    )
}
