package com.jarvis.app.ui.chat.attachments

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import coil3.disk.DiskCache
import com.jarvis.app.data.model.Attachment
import okio.buffer
import okio.sink
import java.io.File

/** Where the file chip's downloaded bytes live — app-internal cache, never public Downloads. */
private const val ATTACHMENT_FILE_CACHE_DIR = "attachment_files"

/** How long a sanitized extension may run — a real one ("jpeg", "pptx") fits easily. */
private const val MAX_SAFE_EXTENSION_LENGTH = 8

/**
 * The cache path one attachment's downloaded bytes land at — keyed on [Attachment.id] (stable,
 * filesystem-safe — architecture's own id pattern), with a sanitized extension appended when
 * [Attachment.filename] carries one, so a viewer that guesses a file's kind from its name
 * (rather than trusting the `content://` URI's declared MIME) still has something to go on.
 * Pure and Context-cheap: [cacheDir] is the one Android touchpoint, passed in rather than
 * resolved here, so this is callable from a plain JVM test.
 */
internal fun attachmentCacheFile(cacheDir: File, attachment: Attachment): File {
    val extension = safeCacheExtension(attachment.filename)
    val name = if (extension != null) "${attachment.id}.$extension" else attachment.id
    return File(cacheDir, "$ATTACHMENT_FILE_CACHE_DIR/$name")
}

/**
 * [fileExtension] read off the raw, uploader-supplied `filename` — reduced to a safe token
 * before it ever reaches the filesystem: only the leading run of ASCII letters/digits survives
 * (capped at [MAX_SAFE_EXTENSION_LENGTH]), so a crafted extension carrying a path separator or
 * a `..` segment (`"evil.txt/../../etc/passwd"` → raw extension `"/etc/passwd"`) degrades to no
 * extension at all rather than reaching [attachmentCacheFile]'s `File(...)` call. The real
 * extension isn't load-bearing for opening the file — `ACTION_VIEW` resolves the viewer off
 * the declared MIME type, never the on-disk name — so losing it here costs nothing real.
 */
private fun safeCacheExtension(filename: String?): String? {
    val raw = fileExtension(filename) ?: return null
    val safe = raw.takeWhile { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }
        .take(MAX_SAFE_EXTENSION_LENGTH)
    return safe.ifBlank { null }
}

/**
 * The `content://` URI a cached file opens through — [FileProvider] never hands out a `file://`
 * path (Android N+ forbids exposing one to another app), and the authority here must match the
 * one declared for the `<provider>` in `AndroidManifest.xml` exactly.
 *
 * [FileProvider.getUriForFile] resolves [file] against its declared roots via
 * `File.getCanonicalPath`, which is a disk read — every caller must run this off the main
 * thread.
 */
internal fun attachmentFileProviderUri(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

/**
 * The "open with the system viewer" intent — the file chip's whole reason to download at all.
 * [Intent.FLAG_GRANT_READ_URI_PERMISSION] is what lets the receiving app actually read a
 * `content://` URI it does not own; without it, every viewer would get a `SecurityException`.
 */
internal fun viewFileIntent(uri: Uri, mimeType: String): Intent =
    Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mimeType)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

/**
 * The Coil disk-cache key an inline image's request is stored — and later looked back up — under.
 * Pinned to [imageUrl] itself rather than left to whatever key Coil's default `Keyer` happens to
 * derive from a bare `String` model: that default is observed behaviour, not documented contract,
 * and a version bump could change it silently, with no compile error, breaking only the READ side
 * ([materializeAttachmentImage]) while the request that WRITES the entry kept working exactly as
 * before — a drift that would look like "the image just isn't cached" forever, never a crash.
 * Naming the key here, and having both the image request and [materializeAttachmentImage] call
 * this same function, is what keeps the two from ever disagreeing on it.
 */
internal fun attachmentDiskCacheKey(imageUrl: String): String = imageUrl

/**
 * The one Coil object [materializeAttachmentImage] and `attachmentResolvable`
 * (`ui/chat/MessageAction.kt`) touch — a thin seam over [coil3.disk.DiskCache] so both the copy
 * and the presence check are testable without a real Coil-managed disk directory behind them,
 * the same reasoning `AudioEngine` (`data/audio/AudioPlaybackController.kt`) gives for
 * [android.media.MediaPlayer].
 */
internal interface CoilCacheReader {
    /** Whether [key] currently has a cached entry — a lookup, never a copy: what an enablement
     * check reads so that deciding "could this be shared" never itself writes anything. */
    fun contains(key: String): Boolean

    /** Copies the bytes cached under [key] to [destination] and returns `true`, or returns
     * `false` without touching [destination] when nothing is cached under [key]. */
    fun copyCachedBytes(key: String, destination: File): Boolean
}

/**
 * The real [CoilCacheReader], over a live [coil3.disk.DiskCache] — [diskCache] is
 * [coil3.ImageLoader.diskCache] (`AttachmentImageLoaderFactory`'s own configured cache);
 * nullable only because Coil's own property is, never actually null for this app's loader. Both
 * methods close the [coil3.disk.DiskCache.Snapshot] they open — Coil holds a lock on an entry for
 * as long as its snapshot stays open, so [contains] closing immediately after checking is what
 * keeps a mere lookup from starving a real copy of the same entry.
 */
internal fun coilCacheReader(diskCache: DiskCache?): CoilCacheReader = object : CoilCacheReader {
    override fun contains(key: String): Boolean {
        val snapshot = diskCache?.openSnapshot(key) ?: return false
        snapshot.close()
        return true
    }

    override fun copyCachedBytes(key: String, destination: File): Boolean {
        val snapshot = diskCache?.openSnapshot(key) ?: return false
        snapshot.use {
            destination.parentFile?.mkdirs()
            diskCache.fileSystem.source(it.data).buffer().use { source ->
                destination.sink().buffer().use { sink -> sink.writeAll(source) }
            }
        }
        return true
    }
}

/**
 * Ensures [destination] has bytes on disk, copying them out of Coil's own image cache
 * ([coilCache], read under [imageUrl]'s [attachmentDiskCacheKey]) when they are not there yet —
 * the gap this closes: an inline image's bytes live ONLY in Coil's cache until something calls
 * this. A no-op returning `true` when [destination] already exists — the common case once ANY
 * inline surface (the single cell, the mosaic tile, the fullscreen viewer) has rendered this
 * image, since every one of them now requests through this exact same pinned key. Disk to disk
 * only: a Coil-cache miss simply returns `false`, never falling back to a fetch (Share's own
 * "never fetches" rule — `selectionAttachmentsPresent`'s own KDoc, `ui/chat/MessageAction.kt`,
 * has the full reasoning). Takes no [Attachment] and no [Context] — only a file and a key — so
 * it is reusable, verbatim, by whatever saves an image to the gallery next.
 *
 * Assumed to already be off the main thread — the same reasoning `resolveLocalAttachment`
 * (`ui/chat/MessageAction.kt`) already gives for the disk reads and writes here.
 */
internal fun materializeAttachmentImage(destination: File, coilCache: CoilCacheReader, imageUrl: String): Boolean {
    if (destination.exists()) return true
    return coilCache.copyCachedBytes(attachmentDiskCacheKey(imageUrl), destination)
}
