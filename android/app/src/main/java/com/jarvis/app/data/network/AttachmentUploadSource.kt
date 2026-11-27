package com.jarvis.app.data.network

import android.content.Context
import android.net.Uri
import java.io.FileNotFoundException
import java.io.InputStream

/**
 * Opens a picked attachment's bytes for reading — the upload-side counterpart to
 * [AttachmentFileDownloader], which fetches bytes the other way, off an already hub-side
 * attachment. [open] must be safe to call more than once for the same `uri`, each time
 * yielding a fresh, independently-readable stream: a retried upload calls it again rather
 * than replaying a stream a failed attempt already consumed.
 */
fun interface AttachmentUploadSource {
    fun open(uri: String): InputStream
}

/**
 * The real implementation — reads through the app's [android.content.ContentResolver], the
 * only way to reach bytes behind a `content://` URI a picker or the camera handed back. Holds
 * [Context.getApplicationContext] rather than an Activity context, so it outlives whichever
 * screen happened to be on top when the pick was made — the upload itself runs in a
 * WorkManager worker, well after that.
 */
class ContentResolverAttachmentSource(context: Context) : AttachmentUploadSource {
    private val resolver = context.applicationContext.contentResolver

    override fun open(uri: String): InputStream =
        resolver.openInputStream(Uri.parse(uri)) ?: throw FileNotFoundException("No bytes behind $uri")
}
