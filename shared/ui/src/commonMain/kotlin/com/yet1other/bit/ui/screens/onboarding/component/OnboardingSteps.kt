package com.yet1other.bit.ui.screens.onboarding.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.yet1other.bit.feature.onboarding.OnboardingComponent
import com.yet1other.bit.resources.AppTokens
import com.yet1other.bit.resources.Res
import com.yet1other.bit.resources.fingerprint
import com.yet1other.bit.resources.ic_bluetooth
import com.yet1other.bit.resources.ic_info
import com.yet1other.bit.resources.ic_notifications
import com.yet1other.bit.resources.ic_outbox
import com.yet1other.bit.resources.ic_route
import com.yet1other.bit.resources.ob_how_android
import com.yet1other.bit.resources.ob_how_body
import com.yet1other.bit.resources.ob_how_hops
import com.yet1other.bit.resources.ob_how_ios
import com.yet1other.bit.resources.ob_how_outbox
import com.yet1other.bit.resources.ob_how_title
import com.yet1other.bit.resources.ob_identity_title
import com.yet1other.bit.resources.ob_nickname
import com.yet1other.bit.resources.ob_nickname_help
import com.yet1other.bit.resources.ob_no_recovery
import com.yet1other.bit.resources.ob_perm_body
import com.yet1other.bit.resources.ob_perm_bt_android
import com.yet1other.bit.resources.ob_perm_bt_ios
import com.yet1other.bit.resources.ob_perm_bt_why
import com.yet1other.bit.resources.ob_perm_notif_why
import com.yet1other.bit.resources.ob_perm_optional
import com.yet1other.bit.resources.ob_perm_required
import com.yet1other.bit.resources.ob_perm_title
import com.yet1other.bit.resources.ob_qr_body
import com.yet1other.bit.resources.ob_qr_title
import com.yet1other.bit.resources.onboarding_avatar_note
import com.yet1other.bit.resources.onboarding_fingerprint_label
import com.yet1other.bit.resources.onboarding_perm_note_android
import com.yet1other.bit.resources.settings_notifications
import com.yet1other.bit.ui.common.FingerprintBlock
import com.yet1other.bit.ui.common.isApplePlatform
import com.yet1other.bit.ui.common.nicknameErrorText
import com.yet1other.bit.ui.screens.avatar.AvatarButton
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * A step's hero (Onboarding.dc.html): a 64 dp circle with a 32 dp icon (primary-container, or error-container
 * when the step blocks), the headline-medium title and the body-large text.
 */
@Composable
internal fun OnboardingHero(icon: DrawableResource, title: StringResource, body: StringResource, error: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.size(64.dp),
        shape = CircleShape,
        color = if (error) colors.errorContainer else colors.primaryContainer,
        contentColor = if (error) colors.onErrorContainer else colors.onPrimaryContainer,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(AppTokens.Size.iconLarge))
        }
    }
    OnboardingTitle(title)
    Text(stringResource(body), style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
}

@Composable
private fun OnboardingTitle(title: StringResource) {
    Text(
        text = stringResource(title),
        style = MaterialTheme.typography.headlineMedium,
        modifier = Modifier.semantics { heading() },
    )
}

/** How messages travel: the hero, then three rows 20 dp apart (hops, Outbox, the platform's background note). */
@Composable
internal fun HowItWorksStep() {
    OnboardingHero(Res.drawable.ic_route, Res.string.ob_how_title, Res.string.ob_how_body)
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        HowRow(Res.drawable.ic_route, Res.string.ob_how_hops)
        HowRow(Res.drawable.ic_outbox, Res.string.ob_how_outbox)
        HowRow(Res.drawable.ic_info, if (isApplePlatform) Res.string.ob_how_ios else Res.string.ob_how_android)
    }
}

@Composable
private fun HowRow(icon: DrawableResource, text: StringResource) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(AppTokens.Size.icon),
        )
        Text(stringResource(text), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
    }
}

/**
 * Permissions: the hero, then one item per permission the app asks for now (Bluetooth / Nearby devices, required;
 * notifications, optional) and the Android 11 location note. Wi-Fi joins with its feature.
 */
@Composable
internal fun PermissionsStep() {
    OnboardingHero(Res.drawable.ic_bluetooth, Res.string.ob_perm_title, Res.string.ob_perm_body)
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PermissionItem(
            icon = Res.drawable.ic_bluetooth,
            name = stringResource(if (isApplePlatform) Res.string.ob_perm_bt_ios else Res.string.ob_perm_bt_android),
            need = stringResource(Res.string.ob_perm_required),
            why = stringResource(Res.string.ob_perm_bt_why),
        )
        PermissionItem(
            icon = Res.drawable.ic_notifications,
            name = stringResource(Res.string.settings_notifications),
            need = stringResource(Res.string.ob_perm_optional),
            why = stringResource(Res.string.ob_perm_notif_why),
        )
        if (!isApplePlatform) {
            Text(
                text = stringResource(Res.string.onboarding_perm_note_android),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 40 dp icon circle; the name in title-medium with "· Required" in label-medium; why in body-medium. One node. */
@Composable
private fun PermissionItem(icon: DrawableResource, name: String, need: String, why: String) {
    val label = "$name. $need. $why"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
            .clearAndSetSemantics { contentDescription = label },
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Surface(
            modifier = Modifier.size(40.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(AppTokens.Size.icon))
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f, fill = false))
                Text(
                    text = "· $need",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(why, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Create your identity: the avatar, the nickname field, and the "no recovery" card. */
@Composable
internal fun IdentityStep(model: OnboardingComponent.Model, component: OnboardingComponent) {
    OnboardingTitle(Res.string.ob_identity_title)
    AvatarRow(model, component::onAvatarClicked)
    TextField(
        value = model.nickname,
        onValueChange = component::onNicknameChanged,
        modifier = Modifier.fillMaxWidth(),
        enabled = !model.busy,
        label = { Text(stringResource(Res.string.ob_nickname)) },
        isError = model.nicknameError != null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
        supportingText = {
            Text(model.nicknameError?.let { nicknameErrorText(it) } ?: stringResource(Res.string.ob_nickname_help))
        },
    )
    OutlinedCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(
                painter = painterResource(Res.drawable.ic_info),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(AppTokens.Size.icon),
            )
            Text(
                text = stringResource(Res.string.ob_no_recovery),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** The avatar made from the key until the person picks one. As in Settings, a tap on it opens the picker. */
@Composable
private fun AvatarRow(model: OnboardingComponent.Model, onAvatarClick: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        AvatarButton(
            avatar = model.avatar,
            initial = model.initial,
            ringColor = MaterialTheme.colorScheme.surface,
            onClick = onAvatarClick,
            enabled = !model.busy,
        )
        Text(
            text = stringResource(Res.string.onboarding_avatar_note),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            // The button says the same to a screen reader.
            modifier = Modifier.weight(1f).clearAndSetSemantics { },
        )
    }
}

/** Your QR code: title, where the live code is and the fingerprint (title-medium mono; spelled for screen readers). */
@Composable
internal fun ColumnScope.MyQrCodeStep(model: OnboardingComponent.Model) {
    val spelled = model.fingerprint.split(' ').filter { it.isNotEmpty() }.joinToString(", ") { it.toList().joinToString(" ") }
    val fingerprintLabel = stringResource(Res.string.onboarding_fingerprint_label, spelled)
    OnboardingTitle(Res.string.ob_qr_title)
    Text(
        text = stringResource(Res.string.ob_qr_body),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    // FingerprintBlock pads 24 dp each side: 288 dp keeps the groups within the design's 240 dp.
    FingerprintBlock(
        label = stringResource(Res.string.fingerprint),
        fingerprint = model.fingerprint,
        modifier = Modifier
            .align(Alignment.CenterHorizontally)
            .widthIn(max = 288.dp)
            .clearAndSetSemantics { contentDescription = fingerprintLabel },
    )
}
