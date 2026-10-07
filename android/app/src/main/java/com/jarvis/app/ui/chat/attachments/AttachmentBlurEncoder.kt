package com.jarvis.app.ui.chat.attachments

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.jarvis.app.data.network.AttachmentUploadSource
import com.jarvis.app.data.outbox.BlurPreviewEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * The longest edge a `blur_preview` is downscaled to — small enough that the encoded bytes
 * stay a few hundred bytes (architecture §5's "tiny downscaled thumbnail"), large enough to
 * survive [decodeBlurPreview]'s own box blur without reading as a single flat colour.
 */
private const val BLUR_PREVIEW_MAX_DIMENSION = 24
private const val BLUR_PREVIEW_JPEG_QUALITY = 60

/**
 * Produces an outbound image's `blur_preview` — [decodeBlurPreview]'s encode side, using the
 * same platform bitmap tools rather than a new dependency. Runs entirely on
 * [Dispatchers.Default]: decoding, downscaling and compressing a bitmap are all CPU-bound
 * (architecture §4) and this runs in the upload worker, off both the main thread and the event
 * loop that rule actually protects.
 *
 * Reads through [source] rather than a `Context` directly, so a test can supply a fake byte
 * stream instead of a real `content://` URI. Returns null on anything that fails to decode —
 * an upload never fails just because its blur preview could not be made.
 */
class AttachmentBlurEncoder(private val source: AttachmentUploadSource) : BlurPreviewEncoder {
    override suspend fun encode(uri: String): String? = withContext(Dispatchers.Default) {
        val original = runCatching {
            source.open(uri).use { BitmapFactory.decodeStream(it) }
        }.getOrNull() ?: return@withContext null

        encodeBlurPreview(original)
    }
}

/** [bitmap] as a `blur_preview`: downscaled, JPEG, base64. Shared by an image's upload and a
 * video's pick, which takes it from a frame. CPU-bound — callers keep it off Main. */
internal fun encodeBlurPreview(bitmap: Bitmap): String {
    val scaled = downscale(bitmap, BLUR_PREVIEW_MAX_DIMENSION)
    val bytes = ByteArrayOutputStream().use { out ->
        scaled.compress(Bitmap.CompressFormat.JPEG, BLUR_PREVIEW_JPEG_QUALITY, out)
        out.toByteArray()
    }
    return Base64.encodeToString(bytes, Base64.NO_WRAP)
}

/**
 * Scales [bitmap] down so its longer edge is at most [maxDimension], preserving aspect ratio.
 * A no-op (returns [bitmap] itself) if it is already small enough — this never upscales.
 */
private fun downscale(bitmap: Bitmap, maxDimension: Int): Bitmap {
    val longestEdge = maxOf(bitmap.width, bitmap.height)
    if (longestEdge <= maxDimension) return bitmap
    val scale = maxDimension.toFloat() / longestEdge
    val width = (bitmap.width * scale).toInt().coerceAtLeast(1)
    val height = (bitmap.height * scale).toInt().coerceAtLeast(1)
    return Bitmap.createScaledBitmap(bitmap, width, height, true)
}
