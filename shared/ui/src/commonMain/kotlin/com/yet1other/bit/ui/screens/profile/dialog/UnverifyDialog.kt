package com.yet1other.bit.ui.screens.profile.dialog

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.tooling.preview.Preview
import com.arkivanov.decompose.extensions.compose.subscribeAsState
import com.yet1other.bit.feature.profile.dialog.unverify.PreviewUnverifyComponent
import com.yet1other.bit.feature.profile.dialog.unverify.UnverifyComponent
import com.yet1other.bit.resources.AppTheme
import com.yet1other.bit.resources.Res
import com.yet1other.bit.resources.ic_gpp_bad
import com.yet1other.bit.resources.profile_unverify_body
import com.yet1other.bit.resources.profile_unverify_confirm
import com.yet1other.bit.resources.profile_unverify_title
import com.yet1other.bit.ui.common.ConfirmDialog
import com.yet1other.bit.ui.common.peerNameText
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** "Remove verification?" with Cancel and Remove. The scrim and back cancel too. */
@Composable
internal fun UnverifyDialog(component: UnverifyComponent) {
    val model by component.model.subscribeAsState()
    ConfirmDialog(
        title = stringResource(Res.string.profile_unverify_title),
        text = stringResource(Res.string.profile_unverify_body, peerNameText(model.name)),
        icon = painterResource(Res.drawable.ic_gpp_bad),
        confirmLabel = stringResource(Res.string.profile_unverify_confirm),
        onConfirm = component::onRemoveClicked,
        onDismissRequest = component::onCancelClicked,
        destructive = true,
    )
}

@Preview
@Composable
private fun UnverifyLightPreview() {
    AppTheme(darkTheme = false) { UnverifyDialog(PreviewUnverifyComponent()) }
}

@Preview
@Composable
private fun UnverifyDarkPreview() {
    AppTheme(darkTheme = true) { UnverifyDialog(PreviewUnverifyComponent()) }
}
