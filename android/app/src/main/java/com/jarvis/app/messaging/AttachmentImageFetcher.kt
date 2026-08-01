package com.jarvis.app.messaging

import android.content.Context
import android.graphics.Bitmap
import coil3.ImageLoader
import coil3.request.SuccessResult
import coil3.toBitmap
import com.jarvis.app.ui.chat.attachments.attachmentImageRequest

/** [Notifier]'s own seam over the fetch, the same reasoning [com.jarvis.app.ui.chat.attachments.CoilCacheReader]
 * gives for Coil's disk cache: a Robolectric test can stub this without a real network fetch
 * behind it, while [CoilAttachmentImageFetcher] is the one implementation that ever runs it.
 * Public, not `internal`: [Notifier]'s own constructor takes one, and Kotlin requires a public
 * class's constructor parameter types to be at least as visible as the class itself. */
fun interface AttachmentImageFetcher {
    suspend fun fetch(imageUrl: String): Bitmap?
}

/**
 * The real [AttachmentImageFetcher] — [imageLoader] is the app's one attachment image pipeline
 * ([com.jarvis.app.data.network.AttachmentImageLoaderFactory]), the same auth interceptor and
 * disk cache every inline image in the thread already fetches through, and
 * [attachmentImageRequest] is the same request shape (pinned disk-cache key) those requests
 * build — this executes that identical request rather than opening a second path to the hub.
 * `null` on anything short of a decoded bitmap: a network failure, a non-image response, a
 * hub with no session — [Notifier] reads that as "fall back to the plain body", never a crash.
 */
internal class CoilAttachmentImageFetcher(
    private val context: Context,
    private val imageLoader: ImageLoader,
) : AttachmentImageFetcher {
    override suspend fun fetch(imageUrl: String): Bitmap? {
        val result = imageLoader.execute(attachmentImageRequest(context, imageUrl))
        return (result as? SuccessResult)?.image?.toBitmap()
    }
}
