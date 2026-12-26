package com.yet1other.bit.ui.common

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import dev.brewkits.grant.GrantFactory

@Composable
internal actual fun rememberCameraPermission(): CameraPermission {
    val context = LocalContext.current.applicationContext
    // Grant keeps on disk that it asked: only so a refusal for good can be told from a question that was never put.
    return remember(context) { CameraPermission(GrantFactory.create(context), context.hasCamera()) }
}

internal fun Context.hasCamera(): Boolean = packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
