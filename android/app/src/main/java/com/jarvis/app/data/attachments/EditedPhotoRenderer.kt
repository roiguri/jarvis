package com.jarvis.app.data.attachments

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.net.Uri
import com.jarvis.app.data.model.PendingAttachment
import com.jarvis.app.ui.chat.attachments.CropRect
import com.jarvis.app.ui.chat.attachments.EDITED_PHOTO_JPEG_QUALITY
import com.jarvis.app.ui.chat.attachments.EDITED_PHOTO_MAX_EDGE
import com.jarvis.app.ui.chat.attachments.ImageEdit
import com.jarvis.app.ui.chat.attachments.PenStroke
import com.jarvis.app.ui.chat.attachments.editedDisplayName
import com.jarvis.app.ui.chat.attachments.isAppOwnedFile
import com.jarvis.app.ui.chat.attachments.localFileFrom
import com.jarvis.app.ui.chat.attachments.localFileUri
import com.jarvis.app.ui.chat.attachments.sizeWithinEdge
import com.jarvis.app.ui.chat.attachments.stagedAttachmentFile
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Turns an [ImageEdit] into bytes: renders a pick's original into a new JPEG the app owns, and
 * deletes an edited copy nothing points at any more. An interface so the preview's orchestration
 * can be tested without decoding a photo.
 */
interface PhotoEditRenderer {
    /** A pick carrying the rendered copy. Throws if the original cannot be decoded or written. */
    suspend fun render(original: PendingAttachment, edit: ImageEdit): PendingAttachment

    /** Deletes [pick]'s bytes if this app wrote them — an edited copy, a capture, a copied-in
     * share. A `content://` pick is somebody else's and is left alone. The caller decides that
     * nothing points at them any more. */
    suspend fun discard(pick: PendingAttachment)
}

/** Where edited copies are written — their own staging bucket (see [stagedAttachmentFile]), so
 * bytes still sitting in the cache say which path put them there. */
private const val EDITED_PHOTO_CACHE_DIR = "edited_images"

private const val EDITED_PHOTO_MIME_TYPE = "image/jpeg"

class EditedPhotoRenderer(
    private val resolver: ContentResolver,
    private val cacheDir: () -> File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : PhotoEditRenderer {

    override suspend fun render(original: PendingAttachment, edit: ImageEdit): PendingAttachment =
        withContext(ioDispatcher) {
            // `ImageDecoder` applies the EXIF orientation itself, so "upright" here is the same
            // upright the preview drew; and decoding straight to the capped size is what keeps a
            // very large source from being held at full resolution even for a moment.
            val source = ImageDecoder.createSource(resolver, Uri.parse(original.uri))
            val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val target = sizeWithinEdge(info.size.width, info.size.height, EDITED_PHOTO_MAX_EDGE)
                decoder.setTargetSize(target.width, target.height)
                // A hardware bitmap cannot be transformed or compressed from the CPU, and strokes
                // are drawn straight into this one.
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = edit.strokes.isNotEmpty()
            }
            // Strokes live on the upright photo, so they go on before the turn and the crop.
            drawStrokes(decoded, edit.strokes)
            val turned = if (edit.quarterTurns == 0) {
                decoded
            } else {
                val matrix = Matrix().apply { postRotate(90f * edit.quarterTurns) }
                Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
                    .also { if (it !== decoded) decoded.recycle() }
            }
            val cropped = cropTo(turned, edit.crop)
            val output = flattenedForJpeg(cropped)
            val width = output.width
            val height = output.height
            val file = stagedAttachmentFile(cacheDir(), EDITED_PHOTO_CACHE_DIR, "${UUID.randomUUID()}.jpg")
            try {
                file.outputStream().use { stream ->
                    check(output.compress(Bitmap.CompressFormat.JPEG, EDITED_PHOTO_JPEG_QUALITY, stream)) {
                        "JPEG encoder refused the edited photo"
                    }
                }
            } catch (e: Exception) {
                file.delete()
                throw e
            } finally {
                output.recycle()
            }
            original.copy(
                uri = localFileUri(file),
                mimeType = EDITED_PHOTO_MIME_TYPE,
                kind = "image",
                displayName = editedDisplayName(original.displayName),
                width = width,
                height = height,
                sizeBytes = file.length(),
                uploadedId = null,
                progress = null,
            )
        }

    override suspend fun discard(pick: PendingAttachment) {
        if (!isAppOwnedFile(pick.uri)) return
        withContext(ioDispatcher) { localFileFrom(pick.uri).delete() }
    }
}

/**
 * Draws [strokes] into [bitmap], scaling each from fractions of the upright photo. A stroke of one
 * point — a tap — is a dot, since a path with no length draws nothing.
 */
private fun drawStrokes(bitmap: Bitmap, strokes: List<PenStroke>) {
    if (strokes.isEmpty()) return
    val canvas = Canvas(bitmap)
    val shortSide = minOf(bitmap.width, bitmap.height).toFloat()
    for (stroke in strokes) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = stroke.color
            strokeWidth = stroke.width * shortSide
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val p = stroke.points
        if (p.size == 2) {
            paint.style = Paint.Style.FILL
            canvas.drawCircle(p[0] * bitmap.width, p[1] * bitmap.height, paint.strokeWidth / 2f, paint)
            continue
        }
        val path = Path().apply {
            moveTo(p[0] * bitmap.width, p[1] * bitmap.height)
            var i = 2
            while (i < p.size) {
                lineTo(p[i] * bitmap.width, p[i + 1] * bitmap.height)
                i += 2
            }
        }
        canvas.drawPath(path, paint)
    }
}

/**
 * [bitmap] cut to [crop], which is a window onto it as already turned. Rounded to whole pixels and
 * kept inside the bitmap, so a window that touches an edge never asks for a pixel past it.
 */
private fun cropTo(bitmap: Bitmap, crop: CropRect): Bitmap {
    if (crop == CropRect.FULL) return bitmap
    val x = (crop.left * bitmap.width).roundToInt().coerceIn(0, bitmap.width - 1)
    val y = (crop.top * bitmap.height).roundToInt().coerceIn(0, bitmap.height - 1)
    val w = (crop.width * bitmap.width).roundToInt().coerceIn(1, bitmap.width - x)
    val h = (crop.height * bitmap.height).roundToInt().coerceIn(1, bitmap.height - y)
    val cut = Bitmap.createBitmap(bitmap, x, y, w, h)
    if (cut !== bitmap) bitmap.recycle()
    return cut
}

/**
 * JPEG has no alpha, and the encoder writes a transparent pixel as black — so a PNG with a
 * transparent background would come back on black. Drawn onto white first instead, the way the
 * photo looked on any light surface it was viewed on.
 */
private fun flattenedForJpeg(bitmap: Bitmap): Bitmap {
    if (!bitmap.hasAlpha()) return bitmap
    val flat = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
    Canvas(flat).apply {
        drawColor(Color.WHITE)
        drawBitmap(bitmap, 0f, 0f, null)
    }
    bitmap.recycle()
    return flat
}
