package com.jarvis.app.ui.chat.attachments

import android.content.ContentResolver
import android.graphics.BitmapFactory
import android.net.Uri
import com.jarvis.app.data.model.PendingAttachment
import com.jarvis.app.data.model.attachmentKindForMime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/** What an image pick is labelled when its own provider cannot resolve a real mime type — rare,
 * but the Photo Picker's contract offers no other fallback, and this still classifies as `image`
 * for [attachmentKindForMime] rather than degrading to `file`. */
private const val FALLBACK_IMAGE_MIME = "image/*"

/**
 * Builds a [PendingAttachment] from one Photo Picker result: persists the read grant
 * ([persistReadPermission] — the app may be relaunched by WorkManager long after the picking
 * activity's own task has ended), reads the provider's own filename and byte count, and decodes
 * the image's bounds (`BitmapFactory.Options.inJustDecodeBounds` — header only, never the full
 * bitmap) so the preview can lay out its carousel slide without a full decode. Runs off the main
 * thread: even a header-only read still touches the picked URI's storage.
 */
class PendingAttachmentFactory(private val resolver: ContentResolver) {

    suspend fun create(uri: Uri): PendingAttachment = withContext(Dispatchers.IO) {
        persistReadPermission(resolver, uri)
        val mimeType = resolver.getType(uri) ?: FALLBACK_IMAGE_MIME
        val bounds = decodeBounds(uri)
        PendingAttachment(
            localId = UUID.randomUUID().toString(),
            uri = uri.toString(),
            mimeType = mimeType,
            kind = attachmentKindForMime(mimeType),
            displayName = queryDisplayName(resolver, uri),
            width = bounds?.first,
            height = bounds?.second,
            sizeBytes = queryFileSize(resolver, uri),
        )
    }

    /** Null on anything that fails to decode — a pick with unreadable bounds still stages, it
     * just degrades to a fixed-ratio slide like an inbound image missing its own dimensions. */
    private fun decodeBounds(uri: Uri): Pair<Int, Int>? = runCatching {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        options.outWidth.takeIf { it > 0 }?.let { it to options.outHeight }
    }.getOrNull()
}
