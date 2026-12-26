package com.yet1other.bit.ui.common

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.style.TextAlign
import com.yet1other.bit.resources.AppTokens
import com.yet1other.bit.resources.Res
import com.yet1other.bit.resources.common_cancel
import org.jetbrains.compose.resources.stringResource

/**
 * A confirm dialog (M3 AlertDialog): [title], optional [text] and [icon], a [confirmLabel] text button and
 * a Cancel button. [destructive] colours the confirm label with the error colour (delete, wipe, block).
 * Both buttons close the dialog through [onDismissRequest] except confirm, which calls [onConfirm]. [extra] goes under
 * the text (an option such as "Also delete for Sam").
 */
@Composable
internal fun ConfirmDialog(
    title: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    text: String? = null,
    icon: Painter? = null,
    dismissLabel: String = stringResource(Res.string.common_cancel),
    destructive: Boolean = false,
    confirmEnabled: Boolean = true,
    extra: (@Composable () -> Unit)? = null,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        icon = icon?.let { { Icon(it, contentDescription = null, modifier = Modifier.size(AppTokens.Size.icon)) } },
        title = { Text(title, textAlign = if (icon != null) TextAlign.Center else null) },
        text = if (text == null && extra == null) {
            null
        } else {
            {
                Column {
                    text?.let { Text(it) }
                    extra?.invoke()
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                enabled = confirmEnabled,
                colors = if (destructive) {
                    ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                } else {
                    ButtonDefaults.textButtonColors()
                },
            ) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismissRequest) { Text(dismissLabel) } },
    )
}
