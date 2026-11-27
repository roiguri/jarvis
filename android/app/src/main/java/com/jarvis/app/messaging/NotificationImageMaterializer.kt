package com.jarvis.app.messaging

import android.content.Context
import android.net.Uri
import coil3.ImageLoader
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.ui.chat.attachments.CoilCacheReader
import com.jarvis.app.ui.chat.attachments.attachmentCacheFile
import com.jarvis.app.ui.chat.attachments.attachmentFileProviderUri
import com.jarvis.app.ui.chat.attachments.attachmentImageRequest
import com.jarvis.app.ui.chat.attachments.attachmentUrl
import com.jarvis.app.ui.chat.attachments.materializeAttachmentImage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** How long a rebuild waits for one image's fetch-and-write before giving up on it (`push.md`
 * §15) — covers the Coil fetch AND the disk write, not the fetch alone: a slow write is exactly
 * as able to stall a tickle's card as a slow fetch. Not a real budget, only what keeps one slow
 * or dead hub from costing the rest of the card its own timely post. `internal` so a test can
 * pin its own deadline against this exact value rather than a copy of it. */
internal const val IMAGE_MATERIALIZE_TIMEOUT_MS = 5_000L

/**
 * What [Notifier] asks for one image message's own picture — never Coil, a base URL, a fetch, or
 * a disk write directly. [NotificationImageMaterializer] is the one real implementation; a test
 * fake stands in for a live fetch without needing a Coil-managed disk cache behind it. `null` on
 * anything short of a written, readable file, so [Notifier] always has its text line to fall back
 * to (`push.md` §15).
 *
 * Public, not `internal`: [Notifier]'s own constructor takes one, and Kotlin requires a public
 * class's constructor parameter types to be at least as visible as the class itself.
 */
fun interface ConversationImageResolver {
    suspend fun uriFor(attachment: Attachment): Uri?
}

/** [NotificationImageMaterializer]'s own seam over the Coil fetch that populates the disk cache —
 * a Robolectric test can stub this to fail without a real network fetch behind it, while
 * [coilImageFetch] is the one implementation that ever runs it for real. The disk cache write is
 * Coil's own side effect of a successful request; [NotificationImageMaterializer] never inspects
 * the result here, only reads the cache back afterwards through the same [CoilCacheReader] every
 * other inline-image consumer already reads through. */
internal fun interface ImageFetch {
    suspend fun fetch(imageUrl: String)
}

/** The real [ImageFetch] — [imageLoader] is `AppContainer.attachmentImageLoader`, the app's one
 * attachment image pipeline (built via `AttachmentImageLoaderFactory.create`), and
 * [attachmentImageRequest] is the same request shape (pinned disk-cache key) every inline image
 * in the thread already fetches through — this runs that identical request rather than opening a
 * second path to the hub. */
internal fun coilImageFetch(context: Context, imageLoader: ImageLoader): ImageFetch = ImageFetch { imageUrl ->
    imageLoader.execute(attachmentImageRequest(context, imageUrl))
}

/**
 * Fetch-then-materialise as one unit (`push.md` §15): fetch through [fetch] (populating Coil's
 * own disk cache) → materialise into the app's one attachment cache file
 * ([attachmentCacheFile]) → [attachmentFileProviderUri]. Every step but this orchestration
 * already exists and is reused verbatim — [attachmentCacheFile] is the same cache layout the
 * file chip and the fullscreen viewer already read and write through, and [coilCache] is the
 * same [CoilCacheReader] Share already reads inline images through — so this introduces no
 * second cache layout and no second `FileProvider`.
 *
 * `null` on anything short of a written, readable file — no session to resolve a base URL from, a
 * slow or failed fetch, a failed write, [IMAGE_MATERIALIZE_TIMEOUT_MS] itself expiring — never a
 * thrown exception: one bad image must not cost its message its line, let alone the rest of the
 * card (`push.md` §15).
 */
internal class NotificationImageMaterializer(
    private val context: Context,
    private val cacheDir: () -> File,
    private val baseUrl: suspend () -> String?,
    private val fetch: ImageFetch,
    private val coilCache: CoilCacheReader,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ConversationImageResolver {

    // withTimeoutOrNull nests INSIDE withContext(ioDispatcher), not the other way round: its own
    // delay-based deadline must share a dispatcher with the work it bounds, or a coroutine test's
    // virtual clock (ticking on a different dispatcher than the real work below) can advance
    // straight to that deadline the instant this suspends, firing it long before the real fetch or
    // write had any chance to finish. Injecting the dispatcher (default: the real one) is what
    // lets a test put both on the same TEST dispatcher and drive the deadline deterministically.
    override suspend fun uriFor(attachment: Attachment): Uri? = withContext(ioDispatcher) {
        withTimeoutOrNull(IMAGE_MATERIALIZE_TIMEOUT_MS) {
            runCatching {
                val destination = attachmentCacheFile(cacheDir(), attachment)
                if (!destination.exists()) {
                    val imageUrl = attachmentUrl(baseUrl() ?: return@runCatching null, attachment.id)
                    fetch.fetch(imageUrl)
                    if (!materialiseAtomically(destination, imageUrl)) return@runCatching null
                }
                attachmentFileProviderUri(context, destination)
            }.getOrNull()
        }
    }

    /**
     * [materializeAttachmentImage]'s own copy is **not atomic** — its `copyCachedBytes` streams
     * straight into its destination, so an interrupted write (an `IOException`, or the process
     * dying mid-copy — exactly the lifetime this call runs under, `JarvisMessagingService`'s
     * background scope, which the OS may kill at any moment) can leave a truncated file sitting
     * at the path [uriFor]'s own `destination.exists()` check would then mistake for complete on
     * the very next rebuild, handing a half-drawn image to `setData`.
     *
     * This is what makes THAT call atomic instead: materialise into a temp file first, then
     * [File.renameTo] it into place — one filesystem operation, so [destination] is only ever
     * fully absent or fully written, never partial, whatever kills the process in between.
     *
     * **The temp name is unique per call, and that is not tidiness.** Two callers can resolve the
     * same attachment at once — a tickle rebuilding the card runs on `JarvisMessagingService`'s
     * own scope while a shade reply's repost runs on `appScope`, two unsynchronised entry points
     * on real dispatchers — and a shared temp path would put both writers on one inode through
     * two independent offsets, each having already passed the other's delete. That interleaves
     * bytes, and the rename then moves the garble into place; "they write identical bytes" is not
     * a defence when neither writes them alone. A name per call means each writer owns its own
     * file and the loser of the rename race merely loses, which is harmless.
     *
     * The cost is that a process killed mid-write orphans its temp rather than leaving one for the
     * next attempt to clear. That is the right trade: an orphan is never read (only [destination]
     * is), it sits in the attachment's own cache folder, and there is at most one per image whose
     * fetch was killed — where a shared name buys that tidiness by reintroducing the race.
     */
    private fun materialiseAtomically(destination: File, imageUrl: String): Boolean {
        val temp = File(destination.parentFile, "${destination.name}.${System.nanoTime()}.tmp")
        try {
            if (!materializeAttachmentImage(temp, coilCache, imageUrl)) return false
            return temp.renameTo(destination)
        } finally {
            // A no-op after a won rename; the whole point after a lost one or a failed copy.
            temp.delete()
        }
    }
}
