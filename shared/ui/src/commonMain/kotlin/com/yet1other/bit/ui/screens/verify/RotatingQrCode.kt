package com.yet1other.bit.ui.screens.verify

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.yet1other.bit.resources.*
import com.yet1other.bit.resources.Res
import com.yet1other.bit.ui.common.QrTile
import com.yet1other.bit.ui.common.rememberAppMotion
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

/**
 * Your code of now (248 dp tile), the 30 s line under it (hidden from screen readers; restarts when the code changes,
 * steps once a second under reduce motion) and "The code changes every 30 seconds." The screen stays on. Without a [text] the tile and
 * the line are empty.
 */
@Composable
internal fun RotatingQrCode(text: String?, modifier: Modifier = Modifier) {
    val reduce = rememberAppMotion().reduceMotion
    val remaining = remember(text) { Animatable(if (text == null) 0f else 1f) }
    LaunchedEffect(text, reduce) {
        when {
            text == null -> Unit
            reduce -> for (second in QR_SECONDS downTo 0) {
                remaining.snapTo(second / QR_SECONDS.toFloat())
                delay(1_000)
            }
            else -> {
                remaining.snapTo(1f)
                remaining.animateTo(0f, tween(QR_SECONDS * 1_000, easing = LinearEasing))
            }
        }
    }
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        QrTile(
            text = text.orEmpty(),
            description = stringResource(Res.string.profile_verify_qr),
            modifier = Modifier.keepScreenOn(),
        )
        Spacer(Modifier.height(0.dp))
        LinearProgressIndicator(
            progress = { remaining.value },
            modifier = Modifier.width(248.dp).clearAndSetSemantics { },
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            strokeCap = ProgressIndicatorDefaults.LinearStrokeCap,
            gapSize = ProgressIndicatorDefaults.LinearIndicatorTrackGapSize,
            drawStopIndicator = {},
        )
        Text(
            text = stringResource(Res.string.profile_verify_qr_changes),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

private const val QR_SECONDS = 30
