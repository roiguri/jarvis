package com.jarvis.app.ui.chat.attachments

import java.io.File
import java.util.UUID

/** Where a camera capture's bytes land before upload — its own bucket among the staging
 * directories ([stagedAttachmentFile]), so bytes still sitting in the cache say which path put
 * them there. */
private const val CAMERA_CAPTURE_CACHE_DIR = "camera_captures"

/** `ACTION_IMAGE_CAPTURE` always writes a JPEG, regardless of the destination file's own name —
 * this is the mime type [PendingAttachmentFactory] carries for a capture, since (unlike a
 * picker result) there is no provider-reported one to read back for a `content://` URI this app
 * created for itself. */
internal const val CAMERA_CAPTURE_MIME_TYPE = "image/jpeg"

/**
 * A fresh destination for one capture — a new, randomly-named file every time, so retaking a
 * shot after a discard never collides with the previous one on the same path. See
 * [stagedAttachmentFile] for what it shares with a voice take, and for the main-thread caveat.
 *
 * The `content://` URI `ACTION_IMAGE_CAPTURE` writes into comes from [attachmentFileProviderUri]:
 * a capture's URI is built from the same authority and the same call a downloaded attachment's is,
 * so there is one function rather than one per cache path.
 */
internal fun newCameraCaptureFile(cacheDir: File): File =
    stagedAttachmentFile(cacheDir, CAMERA_CAPTURE_CACHE_DIR, "${UUID.randomUUID()}.jpg")

/**
 * What the Camera tile does with a runtime permission result — pulled out of [ChatScreen]'s
 * launcher callback so the denied branch (a plain signal, never a silent no-op — §7b) is one
 * function a test can call directly rather than something only provable by driving a device.
 */
internal fun onCameraPermissionResult(granted: Boolean, onGranted: () -> Unit, onDenied: () -> Unit) {
    if (granted) onGranted() else onDenied()
}
