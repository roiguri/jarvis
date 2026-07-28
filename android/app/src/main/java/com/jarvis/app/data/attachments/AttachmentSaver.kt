package com.jarvis.app.data.attachments

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.ui.chat.attachments.AttachmentCellKind
import com.jarvis.app.ui.chat.attachments.CoilCacheReader
import com.jarvis.app.ui.chat.attachments.attachmentCacheFile
import com.jarvis.app.ui.chat.attachments.cellKindFor
import com.jarvis.app.ui.chat.attachments.materializeAttachmentImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Where one saved attachment lands, by kind — never flat inside a shared system folder for image
 * or video (a saved photo dropped straight into `Pictures/` would sit indistinguishable among
 * every photo the camera and every other app already put there), but flat in `Download/` for
 * everything else, matching how that collection is used everywhere on the platform. [relativePath]
 * feeds `MediaStore.MediaColumns.RELATIVE_PATH`; the `content://` collection each routes to lives
 * in [collectionUriFor] below, not on the entry itself — see that function's own KDoc for why the
 * split matters.
 *
 * Public, not `internal`: it is [MediaStoreWriter.insert]'s own parameter type, and that interface
 * is [AttachmentSaver]'s own public constructor parameter, which Kotlin's own visibility rules
 * require to be at least as visible as every type in its public signatures.
 */
enum class SaveDestination(val relativePath: String) {
    // Not `const val` fields: `Environment.DIRECTORY_PICTURES`/`DIRECTORY_MOVIES`/`DIRECTORY_DOWNLOADS`
    // are framework fields, not compile-time literals Kotlin can fold into one. Every entry reads
    // its field through a string template (`"$…"`), device-found: passed bare, Kotlin inserts a
    // not-null check on the platform-typed field that a plain unit test's stub `android.jar`
    // trips — `DIRECTORY_DOWNLOADS` resolves to `null` there — where a template coerces the same
    // value without one, and is exactly as correct on a real device, where every one of these
    // fields is genuinely non-null.
    IMAGES("${Environment.DIRECTORY_PICTURES}/Jarvis"),
    VIDEO("${Environment.DIRECTORY_MOVIES}/Jarvis"),
    DOWNLOADS("${Environment.DIRECTORY_DOWNLOADS}"),
}

/**
 * [destination]'s own MediaStore collection — deliberately NOT a property on [SaveDestination]
 * itself, device-found: an enum's entries all construct eagerly, the moment anything touches the
 * enum class at all, so a `MediaStore.Video.Media.EXTERNAL_CONTENT_URI`/`MediaStore.Downloads.
 * EXTERNAL_CONTENT_URI` held as a per-entry property was being resolved for EVERY entry the first
 * time [saveDestinationFor] picked even one of them — including in a plain JVM test, where the
 * framework stub backing those fields throws rather than returning a real `Uri`. A `when` inside a
 * plain function only ever evaluates the one branch actually asked for, and only when
 * [MediaStoreWriter.insert] itself is actually reached — which a fake [MediaStoreWriter] never is.
 */
private fun collectionUriFor(destination: SaveDestination): Uri = when (destination) {
    SaveDestination.IMAGES -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    SaveDestination.VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    SaveDestination.DOWNLOADS -> MediaStore.Downloads.EXTERNAL_CONTENT_URI
}

/**
 * Which [SaveDestination] an attachment's own `mime_type` routes to. Mime, not [cellKindFor]:
 * [AttachmentCellKind.FILE] alone covers both a PDF and an `mp4`/`webm` video (this app's own mime
 * allowlist — architecture §4), and those two need different collections, so the cell-kind grouping
 * that picks a chip's chrome is the wrong axis for picking a MediaStore table. Every mime this app
 * ever accepts falls into exactly one of the three; nothing outside the allowlist reaches this.
 */
internal fun saveDestinationFor(mimeType: String): SaveDestination = when {
    mimeType.startsWith("image/", ignoreCase = true) -> SaveDestination.IMAGES
    mimeType.startsWith("video/", ignoreCase = true) -> SaveDestination.VIDEO
    else -> SaveDestination.DOWNLOADS
}

/**
 * What [AttachmentSaver.saveAttachment] settled on for ONE attachment — never a flat success, so
 * the caller can say why a failure happened (§7b) rather than one generic "couldn't save". These
 * three span every attachment kind this app knows: a voice note or a PDF fails to fetch or fails to
 * write in exactly the same two ways an image does, so saving many attachments of mixed kinds never
 * needs a kind-specific case here — only more of these three, one per attachment. Public, not
 * `internal`: it is [AttachmentSaver.saveAttachment]'s own return type, and that class is called
 * from `ChatScreen` (`ui/chat/ChatScreen.kt`), which Kotlin's own visibility rules require to be at
 * least as visible as every type in its public signatures.
 */
sealed interface AttachmentSaveOutcome {
    /** The bytes now live under the [SaveDestination] its own mime routed to, reachable from the
     * gallery app (image, video) or the Downloads app/folder (audio, file). */
    data object Saved : AttachmentSaveOutcome

    /** Neither the on-disk attachment cache nor (for an image) Coil's own held the bytes, and the
     * fetch that would have gotten them failed too (offline, chief among them) — nothing was ever
     * handed to MediaStore. */
    data object FetchFailed : AttachmentSaveOutcome

    /** The bytes were on hand, but [MediaStoreWriter.insert] itself refused or the copy into the
     * new entry failed partway. */
    data object WriteFailed : AttachmentSaveOutcome
}

/**
 * Writes bytes MediaStore accepts into a new entry, under whichever [SaveDestination] the caller
 * names — the one Android touchpoint [AttachmentSaver] itself never calls directly, the same seam
 * [CoilCacheReader] gives Coil's own disk cache: a fake stands in for a real
 * [android.content.ContentResolver] in a test, without needing a working `MediaProvider` behind it.
 */
interface MediaStoreWriter {
    /** Inserts a new row named [displayName] under [mimeType] into [destination]'s own collection
     * and copies every byte of [source] into it, returning `true` only once the whole copy landed —
     * an insert that never got a complete copy is removed again rather than left behind as a
     * zero-byte or partial entry. */
    fun insert(source: File, displayName: String, mimeType: String, destination: SaveDestination): Boolean
}

/**
 * The real [MediaStoreWriter], over [context]'s own [android.content.ContentResolver].
 *
 * **No storage permission of any kind is requested here, confirmed against the framework rather
 * than assumed:** this app's `minSdk` is already 29, the release scoped storage shipped in —
 * every device it runs on already refuses an app direct filesystem access to `Pictures/`/`Movies/`/
 * `Download/`, and in exchange grants every app, unconditionally, exactly the write this function
 * makes — insert-only, into a new row of its own, through whichever of the three MediaStore tables
 * [SaveDestination.collectionUri] names. There is no OS version this app supports where that grant
 * is missing, so there is nothing here for a permission to gate.
 *
 * `MediaStore.MediaColumns` (`DISPLAY_NAME`/`MIME_TYPE`/`RELATIVE_PATH`/`IS_PENDING`) rather than
 * `MediaStore.Images.Media`'s own aliases of the same columns: the three collections this writes
 * into share one column set, so naming it once is what lets a single insert routine serve all
 * three rather than one per collection. [collectionUriFor] resolves which collection lazily, right
 * here where it is actually used — see its own KDoc for why that laziness matters.
 *
 * `IS_PENDING` brackets the copy so nothing else — the gallery or Files app's own media scanner,
 * chief among them — reads a half-written file as finished; a copy that fails partway deletes the
 * row again rather than leaving a broken one behind for either app to show.
 */
internal fun mediaStoreWriter(context: Context): MediaStoreWriter = object : MediaStoreWriter {
    override fun insert(source: File, displayName: String, mimeType: String, destination: SaveDestination): Boolean {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, destination.relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collectionUriFor(destination), values) ?: return false
        val copied = runCatching {
            resolver.openOutputStream(uri)?.use { output ->
                source.inputStream().use { input -> input.copyTo(output) }
            } ?: error("MediaStore returned no output stream for $uri")
        }.isSuccess
        if (copied) {
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } else {
            resolver.delete(uri, null, null)
        }
        return copied
    }
}

/**
 * Saves one attachment, of any kind, to the device — the save-to-device machinery introduced at
 * its smallest possible size for exactly one image, widened here to every kind this app carries:
 * an image still routes through Coil's own cache first, a voice note or file never has one to
 * check (Coil only ever caches images), and every kind lands under the [SaveDestination] its own
 * `mime_type` names.
 *
 * Bytes are never fetched twice: [attachmentCacheFile] is checked first (the same on-disk cache
 * the file chip, a promoted voice note, and Share all already read and write), then — for an
 * image only — [materializeAttachmentImage] (a same-device copy out of Coil's own image cache — no
 * network at all), and only once neither has produced the bytes does this reach the network,
 * through [download] — the exact [com.jarvis.app.data.network.AttachmentFileDownloader.download]
 * signature, taken as a plain function rather than that concrete class so a test can substitute one
 * that never touches a socket. [onProgress] is forwarded exactly as [download] reports it: `null`
 * for as long as the fetch has no known length, a real fraction once it does — never a faked one
 * (§7b).
 *
 * [url] is nullable, unlike a single image's own always-known request URL: a bulk save resolves it
 * from whatever base URL the session held at the moment it started, which can be absent (no active
 * session). A `null` [url] skips the Coil check (its key is built from the same URL) and, if the
 * attachment isn't already local, settles on [AttachmentSaveOutcome.FetchFailed] without ever
 * calling [download] over a URL that was never valid to begin with.
 *
 * The MediaStore entry's own name is [File.name] of the resolved cache file, never re-derived —
 * [attachmentCacheFile] has already turned [attachment]'s own filename (or, missing one, its id)
 * into a safe, non-blank name, so there is exactly one reading of "what this attachment is called
 * on disk," never two that could drift.
 *
 * Runs entirely off the main thread ([Dispatchers.IO]) — the cache check, the Coil copy, and the
 * MediaStore write are each disk or network I/O, the same reasoning every other attachment path in
 * this app already follows.
 */
class AttachmentSaver(
    private val cacheDir: () -> File,
    private val mediaStoreWriter: MediaStoreWriter,
) {
    suspend fun saveAttachment(
        attachment: Attachment,
        url: String?,
        coilCache: CoilCacheReader,
        download: suspend (url: String, destination: File, onProgress: (Float) -> Unit) -> Boolean,
        onProgress: (Float?) -> Unit,
    ): AttachmentSaveOutcome = withContext(Dispatchers.IO) {
        val local = attachmentCacheFile(cacheDir(), attachment)
        val isImage = cellKindFor(attachment) == AttachmentCellKind.IMAGE
        val alreadyLocal = local.exists() || (url != null && isImage && materializeAttachmentImage(local, coilCache, url))
        if (!alreadyLocal) {
            if (url == null) return@withContext AttachmentSaveOutcome.FetchFailed
            onProgress(null)
            val fetched = download(url, local) { fraction -> onProgress(fraction) }
            if (!fetched) return@withContext AttachmentSaveOutcome.FetchFailed
        }
        val destination = saveDestinationFor(attachment.mimeType)
        if (mediaStoreWriter.insert(local, local.name, attachment.mimeType, destination)) {
            AttachmentSaveOutcome.Saved
        } else {
            AttachmentSaveOutcome.WriteFailed
        }
    }
}
