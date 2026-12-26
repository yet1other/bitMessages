package com.yet1other.bit.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import dev.brewkits.grant.GrantFactory
import dev.brewkits.grant.camera.GrantCamera
import platform.AVFoundation.AVCaptureDevice
import platform.AVFoundation.AVMediaTypeVideo

@Composable
internal actual fun rememberCameraPermission(): CameraPermission = remember {
    GrantCamera.initialize()
    CameraPermission(GrantFactory.create(null), hasCamera = AVCaptureDevice.defaultDeviceWithMediaType(AVMediaTypeVideo) != null)
}
