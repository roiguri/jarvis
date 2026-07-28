package com.jarvis.app.ui.chat.attachments

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * How many [boxBlur] passes soften the decoded thumbnail before it is stretched across the
 * image cell — enough to erase the thumbnail's own blockiness; cheap because the source is
 * only a few hundred pixels.
 */
private const val BLUR_PASSES = 2

/**
 * Decodes an `Attachment.blurPreview` — base64 bytes of a tiny (~8-32px) downscaled
 * thumbnail the uploader embedded (architecture §5), **not a perceptual hash** — into a
 * softened [ImageBitmap] for the blur-up placeholder shown while the full image downloads.
 *
 * Runs on [Dispatchers.Default]: base64 decoding, [BitmapFactory]'s own decode, and the box
 * blur are all CPU-bound work that must never touch the main thread. Returns null on
 * anything that fails to decode — a missing or malformed `blur_preview` degrades to the
 * plain reserved-space placeholder, never a crash.
 */
suspend fun decodeBlurPreview(blurPreview: String): ImageBitmap? = withContext(Dispatchers.Default) {
    val bytes = runCatching { Base64.decode(blurPreview, Base64.DEFAULT) }.getOrNull()
        ?: return@withContext null
    val bitmap = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
        ?: return@withContext null

    val width = bitmap.width
    val height = bitmap.height
    if (width <= 0 || height <= 0) return@withContext null

    val pixels = IntArray(width * height)
    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
    val blurred = boxBlur(pixels, width, height, BLUR_PASSES)
    Bitmap.createBitmap(blurred, width, height, Bitmap.Config.ARGB_8888).asImageBitmap()
}
