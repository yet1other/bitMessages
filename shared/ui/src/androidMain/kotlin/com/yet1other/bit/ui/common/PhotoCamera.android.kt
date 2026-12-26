package com.yet1other.bit.ui.common

import android.content.ActivityNotFoundException
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.TakePicture
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.yet1other.bit.feature.chat.photos.PhotoCopies
import com.yet1other.bit.feature.chat.photos.PickedPhoto
import kotlinx.coroutines.launch
import java.io.File

/**
 * The camera app writes to a file of this app. It needs no permission of ours for that, but the app declares CAMERA for the QR scanner, and
 * then Android refuses to open the camera app until the user allowed it: so it is asked for first.
 */
@Composable
internal actual fun rememberPhotoCamera(onTaken: (PickedPhoto) -> Unit, onUnavailable: () -> Unit): (() -> Unit)? {
    val context = LocalContext.current.applicationContext
    val permission = rememberCameraPermission()
    val scope = rememberCoroutineScope()
    var asking by remember { mutableStateOf(false) }
    // The name only. The activity may be made again while the camera is open.
    var taking by rememberSaveable { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(TakePicture()) { taken ->
        val file = taking?.let { File(context.cameraFolder(), it) } ?: return@rememberLauncherForActivityResult
        taking = null
        if (taken) onTaken(TakenPhoto(file)) else file.delete()
    }
    // The chat is left with the camera open, and nobody waits for the photo: without the folder the camera cannot write one either. An
    // activity that is made again does wait.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(Unit) {
        onDispose {
            if (lifecycle.currentState != Lifecycle.State.DESTROYED && taking != null) context.cameraFolder().deleteRecursively()
        }
    }
    if (!remember(context) { context.hasCamera() }) return null
    val open = {
        // Whatever is there now, nobody waits for.
        context.cameraFolder().listFiles()?.forEach { it.delete() }
        // The time: a photo from before the start of the app may still be on its way.
        val file = File(context.cameraFolder().apply { mkdirs() }, "${System.currentTimeMillis()}.jpg")
        taking = file.name
        try {
            launcher.launch(FileProvider.getUriForFile(context, "${context.packageName}.files", file))
        } catch (_: ActivityNotFoundException) {
            taking = null
            onUnavailable()
        } catch (_: SecurityException) {
            taking = null
            onUnavailable()
        }
    }
    return {
        // A second tap while the camera comes up: its result would be taken for the first one's.
        if (taking == null && !asking) {
            asking = true
            // Leaving the chat ends it: nothing opens over another screen.
            scope.launch {
                val answer = permission.request()
                asking = false
                if (answer == CameraPermission.State.Allowed) open() else onUnavailable()
            }
        }
    }
}

/** See [PhotoCopies.clean]. The wipe empties it. */
private fun Context.cameraFolder() = File(cacheDir, "${PhotoCopies.FOLDER}/${PhotoCopies.CAMERA}")

private class TakenPhoto(private val file: File) : PickedPhoto {
    /** Moved: the camera's file would be a second one. */
    override suspend fun copyTo(path: String): Boolean = file.renameTo(File(path))

    override fun discard() {
        file.delete()
    }
}

@Composable
internal actual fun rememberPhotoClipboard(): PhotoClipboard {
    val context = LocalContext.current.applicationContext
    return remember(context) { SystemPhotoClipboard(context) }
}

private class SystemPhotoClipboard(private val context: Context) : PhotoClipboard {
    private val clipboard = context.getSystemService(ClipboardManager::class.java)

    override fun hasPhotos(): Boolean = orNull { clipboard.primaryClipDescription?.hasPhoto() } == true

    override fun photos(): List<PickedPhoto> {
        val clip = orNull { clipboard.primaryClip?.takeIf { it.description.hasPhoto() } } ?: return emptyList()
        return (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }.map { UriPhoto(context.contentResolver, it) }
    }

    private fun ClipDescription.hasPhoto() = hasMimeType("image/*")

    /** The system's service throws when the app has lost the focus meanwhile or the clip is too large: nothing to paste then. */
    private inline fun <T> orNull(read: () -> T?): T? = try {
        read()
    } catch (_: RuntimeException) {
        null
    }
}
