package com.yet1other.bit.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitInteropInteractionMode
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.readValue
import platform.AVFoundation.AVCaptureConnection
import platform.AVFoundation.AVCaptureDevice
import platform.AVFoundation.AVCaptureDeviceInput
import platform.AVFoundation.AVCaptureMetadataOutput
import platform.AVFoundation.AVCaptureMetadataOutputObjectsDelegateProtocol
import platform.AVFoundation.AVCaptureOutput
import platform.AVFoundation.AVCaptureSession
import platform.AVFoundation.AVCaptureVideoOrientationLandscapeLeft
import platform.AVFoundation.AVCaptureVideoOrientationLandscapeRight
import platform.AVFoundation.AVCaptureVideoOrientationPortrait
import platform.AVFoundation.AVCaptureVideoOrientationPortraitUpsideDown
import platform.AVFoundation.AVCaptureVideoPreviewLayer
import platform.AVFoundation.AVLayerVideoGravityResizeAspectFill
import platform.AVFoundation.AVMediaTypeVideo
import platform.AVFoundation.AVMetadataMachineReadableCodeObject
import platform.AVFoundation.AVMetadataObjectTypeQRCode
import platform.CoreGraphics.CGRectZero
import platform.QuartzCore.CATransaction
import platform.UIKit.UIInterfaceOrientationLandscapeLeft
import platform.UIKit.UIInterfaceOrientationLandscapeRight
import platform.UIKit.UIInterfaceOrientationPortraitUpsideDown
import platform.UIKit.UIView
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_queue_create

@OptIn(ExperimentalForeignApi::class)
@Composable
internal actual fun QrScanner(onText: (String) -> Unit, onFailed: () -> Unit, modifier: Modifier) {
    val found by rememberUpdatedState(onText)
    val failed by rememberUpdatedState(onFailed)
    val camera = remember { QrCamera(onText = { found(it) }, onFailed = { failed() }) }
    LifecycleStartEffect(camera) {
        camera.start()
        onStopOrDispose { camera.stop() }
    }
    UIKitView(
        factory = { CameraView(camera.session) },
        modifier = modifier,
        // Only a picture: the page under it scrolls, and a screen reader reads the frame around it.
        properties = UIKitInteropProperties(interactionMode = null, isNativeAccessibilityEnabled = false),
    )
}

/** The session is set up, started and stopped on [queue]: each can take a second. The system does the reading and calls on the main thread. */
@OptIn(ExperimentalForeignApi::class)
private class QrCamera(private val onText: (String) -> Unit, private val onFailed: () -> Unit) :
    NSObject(), AVCaptureMetadataOutputObjectsDelegateProtocol {

    val session = AVCaptureSession()

    private val queue = dispatch_queue_create("qr-camera", null)

    /** On [queue]. */
    private var ready = false

    /** On the main thread: a code that was on its way when the scanner left is nobody's. */
    private var running = false

    fun start() {
        running = true
        dispatch_async(queue) {
            if (!ready) ready = setUp()
            if (ready) session.startRunning() else dispatch_async(dispatch_get_main_queue()) { if (running) onFailed() }
        }
    }

    fun stop() {
        running = false
        dispatch_async(queue) { if (ready) session.stopRunning() }
    }

    private fun setUp(): Boolean {
        val device = AVCaptureDevice.defaultDeviceWithMediaType(AVMediaTypeVideo) ?: return false
        val input = AVCaptureDeviceInput.deviceInputWithDevice(device, null) ?: return false
        val output = AVCaptureMetadataOutput()
        session.beginConfiguration()
        val added = session.canAddInput(input) && session.canAddOutput(output)
        if (added) {
            session.addInput(input)
            session.addOutput(output)
            output.setMetadataObjectsDelegate(this, dispatch_get_main_queue())
            // Only after it was added: before, the output knows no types and this throws.
            if (AVMetadataObjectTypeQRCode in output.availableMetadataObjectTypes) output.metadataObjectTypes = listOf(AVMetadataObjectTypeQRCode)
        }
        session.commitConfiguration()
        return added
    }

    override fun captureOutput(output: AVCaptureOutput, didOutputMetadataObjects: List<*>, fromConnection: AVCaptureConnection) {
        if (!running) return
        val code = didOutputMetadataObjects.firstNotNullOfOrNull { it as? AVMetadataMachineReadableCodeObject } ?: return
        code.stringValue.asScanned()?.let(onText)
    }
}

/** The picture fills the view and stands upright when the phone turns. */
@OptIn(ExperimentalForeignApi::class)
private class CameraView(session: AVCaptureSession) : UIView(frame = CGRectZero.readValue()) {

    private val picture = AVCaptureVideoPreviewLayer(session = session).apply { videoGravity = AVLayerVideoGravityResizeAspectFill }

    init {
        layer.addSublayer(picture)
    }

    override fun layoutSubviews() {
        super.layoutSubviews()
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        picture.setFrame(bounds)
        CATransaction.commit()
        val connection = picture.connection ?: return
        if (connection.supportsVideoOrientation) {
            connection.videoOrientation = when (window?.windowScene?.interfaceOrientation) {
                UIInterfaceOrientationLandscapeLeft -> AVCaptureVideoOrientationLandscapeLeft
                UIInterfaceOrientationLandscapeRight -> AVCaptureVideoOrientationLandscapeRight
                UIInterfaceOrientationPortraitUpsideDown -> AVCaptureVideoOrientationPortraitUpsideDown
                else -> AVCaptureVideoOrientationPortrait
            }
        }
    }
}
