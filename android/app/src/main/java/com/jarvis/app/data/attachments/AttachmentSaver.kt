package com.jarvis.app.data.attachments

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.ui.chat.attachments.CoilCacheReader
import com.jarvis.app.ui.chat.attachments.attachmentCacheFile
import com.jarvis.app.ui.chat.attachments.materializeAttachmentImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Where a saved image lands, relative to the public Pictures collection — its own album, never
 * flat inside Pictures itself: dropped in flat, a saved image would sit indistinguishable among
 * every photo the camera and every other app already put there, with no way to tell "this app
 * saved it" from "the camera took it". Not a `const val`: `Environment.DIRECTORY_PICTURES` is a
 * framework field, not a compile-time literal Kotlin can fold into one. */
private val SAVED_IMAGE_RELATIVE_PATH = "${Environment.DIRECTORY_PICTURES}/Jarvis"

/**
 * What [AttachmentSaver.saveImage] settled on — never a flat success, so the caller can say why
 * a failure happened (§7b) rather than one generic "couldn't save". Public, not `internal`: it is
 * [AttachmentSaver.saveImage]'s own return type, and that class is called from `ChatScreen`
 * (`ui/chat/ChatScreen.kt`), which Kotlin's own visibility rules require to be at least as visible
 * as every type in its public signatures.
 */
sealed interface ImageSaveOutcome {
    /** The bytes now live under [SAVED_IMAGE_RELATIVE_PATH], reachable from the gallery app. */
    data object Saved : ImageSaveOutcome

    /** Neither the on-disk attachment cache nor Coil's own held the bytes, and the fetch that
     * would have gotten them failed too (offline, chief among them) — nothing was ever handed
     * to MediaStore. */
    data object FetchFailed : ImageSaveOutcome

    /** The bytes were on hand, but [MediaStoreWriter.insertImage] itself refused or the copy
     * into the new entry failed partway. */
    data object WriteFailed : ImageSaveOutcome
}

/**
 * Writes bytes MediaStore accepts into a new entry — the one Android touchpoint
 * [AttachmentSaver] itself never calls directly, the same seam [CoilCacheReader] gives Coil's
 * own disk cache: a fake stands in for a real [android.content.ContentResolver] in a test,
 * without needing a working `MediaProvider` behind it.
 */
interface MediaStoreWriter {
    /** Inserts a new row named [displayName] under [mimeType] and copies every byte of [source]
     * into it, returning `true` only once the whole copy landed — an insert that never got a
     * complete copy is removed again rather than left behind as a zero-byte or partial entry. */
    fun insertImage(source: File, displayName: String, mimeType: String): Boolean
}

/**
 * The real [MediaStoreWriter], over [context]'s own [android.content.ContentResolver].
 *
 * **No storage permission of any kind is requested here, confirmed against the framework rather
 * than assumed:** this app's `minSdk` is already 29, the release scoped storage shipped in —
 * every device it runs on already refuses an app direct filesystem access to `Pictures/`, and in
 * exchange grants every app, unconditionally, exactly the write this function makes — insert-only,
 * into a new row of its own, through MediaStore. There is no OS version this app supports where
 * that grant is missing, so there is nothing here for a permission to gate.
 *
 * `IS_PENDING` brackets the copy so nothing else — the gallery app's own media scanner, chief
 * among them — reads a half-written file as finished; a copy that fails partway deletes the row
 * again rather than leaving a broken one behind for the gallery to show.
 */
internal fun mediaStoreWriter(context: Context): MediaStoreWriter = object : MediaStoreWriter {
    override fun insertImage(source: File, displayName: String, mimeType: String): Boolean {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, mimeType)
            put(MediaStore.Images.Media.RELATIVE_PATH, SAVED_IMAGE_RELATIVE_PATH)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        val copied = runCatching {
            resolver.openOutputStream(uri)?.use { output ->
                source.inputStream().use { input -> input.copyTo(output) }
            } ?: error("MediaStore returned no output stream for $uri")
        }.isSuccess
        if (copied) {
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        } else {
            resolver.delete(uri, null, null)
        }
        return copied
    }
}

/**
 * Saves one image attachment to the device's own gallery — the save-to-device machinery
 * introduced at its smallest possible size, exactly one file.
 *
 * Bytes are never fetched twice: [attachmentCacheFile] is checked first (the same on-disk cache
 * the file chip, a promoted voice note, and Share all already read and write), then
 * [materializeAttachmentImage] (a same-device copy out of Coil's own image cache — no network at
 * all), and only once both have missed does this reach the network, through [download] — the
 * exact [com.jarvis.app.data.network.AttachmentFileDownloader.download] signature, taken as a
 * plain function rather than that concrete class so a test can substitute one that never touches
 * a socket. [onProgress] is forwarded exactly as [download] reports it: `null` for as long as the
 * fetch has no known length, a real fraction once it does — never a faked one (§7b).
 *
 * The MediaStore entry's own name is [File.name] of the resolved cache file, never re-derived —
 * [attachmentCacheFile] has already turned [attachment]'s own filename (or, missing one, its id)
 * into a safe, non-blank name, so there is exactly one reading of "what this attachment is called
 * on disk," never two that could drift.
 *
 * Runs entirely off the main thread ([Dispatchers.IO]) — the cache check, the Coil copy, and the
 * MediaStore write are each disk or network I/O, the same reasoning every other attachment path
 * in this app already follows.
 */
class AttachmentSaver(
    private val cacheDir: () -> File,
    private val mediaStoreWriter: MediaStoreWriter,
) {
    suspend fun saveImage(
        attachment: Attachment,
        imageUrl: String,
        coilCache: CoilCacheReader,
        download: suspend (url: String, destination: File, onProgress: (Float) -> Unit) -> Boolean,
        onProgress: (Float?) -> Unit,
    ): ImageSaveOutcome = withContext(Dispatchers.IO) {
        val local = attachmentCacheFile(cacheDir(), attachment)
        if (!local.exists() && !materializeAttachmentImage(local, coilCache, imageUrl)) {
            onProgress(null)
            val fetched = download(imageUrl, local) { fraction -> onProgress(fraction) }
            if (!fetched) return@withContext ImageSaveOutcome.FetchFailed
        }
        if (mediaStoreWriter.insertImage(local, local.name, attachment.mimeType)) {
            ImageSaveOutcome.Saved
        } else {
            ImageSaveOutcome.WriteFailed
        }
    }
}
