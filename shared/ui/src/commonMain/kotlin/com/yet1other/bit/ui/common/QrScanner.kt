package com.yet1other.bit.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * The picture of the back camera, read for QR codes (ADR-013). Needs the camera permission first. [onText]: what a code holds, on the main
 * thread and for each picture it is seen in. It comes from a stranger: nothing here looks into it, stores it or logs it, and a text over
 * [LONGEST_QR_TEXT] is dropped. The camera is let go when this leaves and while the app is in the background. [onFailed]: it does not open.
 */
@Composable
internal expect fun QrScanner(onText: (String) -> Unit, onFailed: () -> Unit, modifier: Modifier = Modifier)

/** Ours has 222 characters. */
internal const val LONGEST_QR_TEXT = 1_000

/** Null for a text no code of ours can be. */
internal fun String?.asScanned(): String? = this?.takeIf { it.isNotEmpty() && it.length <= LONGEST_QR_TEXT }
