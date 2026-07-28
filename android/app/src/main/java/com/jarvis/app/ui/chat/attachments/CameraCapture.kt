package com.jarvis.app.ui.chat.attachments

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.util.UUID

/** Where a camera capture's bytes land before upload — its own app-internal cache
 * subdirectory, distinct from `AttachmentFileCache.kt`'s `attachment_files` (that one is a
 * downloaded attachment's bytes on their way OUT to a viewer; this one is a photo on its way
 * IN from the camera app). */
private const val CAMERA_CAPTURE_CACHE_DIR = "camera_captures"

/** `ACTION_IMAGE_CAPTURE` always writes a JPEG, regardless of the destination file's own name —
 * this is the mime type [PendingAttachmentFactory] carries for a capture, since (unlike a
 * picker result) there is no provider-reported one to read back for a `content://` URI this app
 * created for itself. */
internal const val CAMERA_CAPTURE_MIME_TYPE = "image/jpeg"

/**
 * A fresh destination for one capture — a new, randomly-named file every time, so retaking a
 * shot after a discard never collides with the previous one on the same path.
 *
 * **Never call on the main thread:** `mkdirs()` creates the cache subdirectory on first touch,
 * a disk write StrictMode flags on Main.
 */
internal fun newCameraCaptureFile(cacheDir: File): File =
    File(cacheDir, "$CAMERA_CAPTURE_CACHE_DIR/${UUID.randomUUID()}.jpg").also { it.parentFile?.mkdirs() }

/**
 * The `content://` URI `ACTION_IMAGE_CAPTURE` writes into — the same [FileProvider] authority
 * `AttachmentFileCache.kt`'s download-to-cache path already declares, extended with this second
 * cache path in `res/xml/file_paths.xml` rather than a second provider.
 *
 * **Never call on the main thread** — see [attachmentFileProviderUri]'s own KDoc:
 * [FileProvider.getUriForFile] resolves [file] via `File.getCanonicalPath()`, a disk read.
 */
internal fun cameraCaptureUri(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

/**
 * What the Camera tile does with a runtime permission result — pulled out of [ChatScreen]'s
 * launcher callback so the denied branch (a plain signal, never a silent no-op — §7b) is one
 * function a test can call directly rather than something only provable by driving a device.
 */
internal fun onCameraPermissionResult(granted: Boolean, onGranted: () -> Unit, onDenied: () -> Unit) {
    if (granted) onGranted() else onDenied()
}
