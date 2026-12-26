package com.yet1other.bit.ui.common

import android.os.Handler
import android.os.Looper
import android.util.Size
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import zxingcpp.BarcodeReader
import java.util.concurrent.Executors

/** CameraX closes the camera itself when the app goes to the back ([LocalLifecycleOwner] stops) and opens it again after. */
@Composable
internal actual fun QrScanner(onText: (String) -> Unit, onFailed: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current.applicationContext
    val owner = LocalLifecycleOwner.current
    val found by rememberUpdatedState(onText)
    val failed by rememberUpdatedState(onFailed)
    var surface by remember { mutableStateOf<SurfaceRequest?>(null) }
    LaunchedEffect(context, owner) {
        try {
            ProcessCameraProvider.awaitInstance(context).scan(owner, onSurface = { surface = it }, onText = { found(it) })
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // CameraX names a dozen of them: no camera service, a camera that is broken, none that can do both.
            failed()
        }
    }
    Box(modifier) {
        surface?.let { CameraXViewfinder(it, Modifier.fillMaxSize()) }
    }
}

/** Until it is cancelled. */
private suspend fun ProcessCameraProvider.scan(owner: LifecycleOwner, onSurface: (SurfaceRequest) -> Unit, onText: (String) -> Unit): Nothing {
    val preview = Preview.Builder().build().apply { setSurfaceProvider { onSurface(it) } }
    val analysis = ImageAnalysis.Builder()
        // A picture that waited shows what the camera saw before.
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(Resolution).build())
        .build()
    val reading = Executors.newSingleThreadExecutor()
    val main = Handler(Looper.getMainLooper())
    var scanning = true
    val reader = QrReader { text -> main.post { if (scanning) onText(text) } }
    try {
        analysis.setAnalyzer(reading, reader)
        val back = CameraSelector.DEFAULT_BACK_CAMERA
        bindToLifecycle(owner, if (hasCamera(back)) back else CameraSelector.DEFAULT_FRONT_CAMERA, preview, analysis)
        awaitCancellation()
    } finally {
        scanning = false
        analysis.clearAnalyzer()
        unbind(preview, analysis)
        reading.shutdown()
    }
}

/** Enough for our code, about 50 modules a side, also when it fills only a third of the picture. */
private val Resolution = ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)

/** One picture at a time, on a thread of its own. The picture is never copied out of the camera's buffer, and is given back at once. */
private class QrReader(private val onText: (String) -> Unit) : ImageAnalysis.Analyzer {
    private val reader = BarcodeReader(
        BarcodeReader.Options(
            formats = setOf(BarcodeReader.Format.QR_CODE),
            tryInvert = true,
            maxNumberOfSymbols = 1,
            textMode = BarcodeReader.TextMode.PLAIN,
        ),
    )

    override fun analyze(image: ImageProxy) {
        val text = image.use { picture ->
            try {
                reader.read(picture).firstOrNull()?.text
            } catch (_: RuntimeException) {
                // A picture the reader cannot take: the next one comes at once.
                null
            }
        }
        text.asScanned()?.let(onText)
    }
}
