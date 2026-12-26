package com.yet1other.bit.ui.screens.profile.page.verify.dialog.confirm

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.arkivanov.decompose.extensions.compose.subscribeAsState
import com.yet1other.bit.feature.profile.page.verify.dialog.confirm.ConfirmCodeComponent
import com.yet1other.bit.feature.profile.page.verify.dialog.confirm.PreviewConfirmCodeComponent
import com.yet1other.bit.resources.AppTheme
import com.yet1other.bit.resources.Res
import com.yet1other.bit.resources.*
import com.yet1other.bit.ui.common.rememberAppMotion
import com.yet1other.bit.ui.screens.profile.page.verify.CheckCodeBox
import com.yet1other.bit.ui.screens.profile.page.verify.VerifyPeerRow
import com.yet1other.bit.ui.screens.profile.page.verify.verifyPeerName
import org.jetbrains.compose.resources.stringResource

/**
 * The phone whose code was scanned (Profile.dc.html "scanned-confirm"): "Sam scanned your code.", the peer with the
 * start of the fingerprint, "Check that Sam's screen shows the same code:", the check code, then "Codes are
 * different" (text) and "Codes match" (filled).
 *
 * The component has no dismiss intent, so the scrim and back do not close it: one of the two answers does.
 */
@Composable
internal fun ConfirmCodeDialog(component: ConfirmCodeComponent) {
    val model by component.model.subscribeAsState()
    val name = verifyPeerName(model.peer)
    val shapes = dialogButtonShapes()
    AlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        title = {
            Text(
                text = stringResource(Res.string.profile_confirm_title, name),
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                VerifyPeerRow(model.peer)
                Text(
                    text = stringResource(Res.string.profile_confirm_body, name),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                CheckCodeBox(model.checkCode)
            }
        },
        dismissButton = {
            TextButton(onClick = component::onDifferentClicked, shapes = shapes) {
                Text(stringResource(Res.string.profile_confirm_different))
            }
        },
        confirmButton = {
            Button(onClick = component::onMatchClicked, shapes = shapes) {
                Text(stringResource(Res.string.profile_confirm_match))
            }
        },
    )
}

/** Small button shapes with the press morph; none under reduce motion. */
@Composable
private fun dialogButtonShapes(): ButtonShapes {
    val shapes = ButtonDefaults.shapes()
    return if (rememberAppMotion().reduceMotion) ButtonShapes(shapes.shape, shapes.shape) else shapes
}

@Preview
@Composable
private fun ConfirmCodeLightPreview() {
    AppTheme(darkTheme = false) { ConfirmCodeDialog(PreviewConfirmCodeComponent()) }
}

@Preview
@Composable
private fun ConfirmCodeDarkPreview() {
    AppTheme(darkTheme = true) { ConfirmCodeDialog(PreviewConfirmCodeComponent()) }
}
