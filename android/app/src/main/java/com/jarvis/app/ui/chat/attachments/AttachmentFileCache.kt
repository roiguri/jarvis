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

/** Most Android filesystems cap a single filename at this many BYTES, not characters — a
 * multi-byte character (Hebrew, an emoji) costs several of them. */
private const val MAX_CACHE_FILENAME_BYTES = 255

/** The most a kept "extension" may itself cost toward [MAX_CACHE_FILENAME_BYTES] — half of it.
 * A real extension (".pdf", ".ogg") never comes close; the cap exists for the adversarial case
 * where "everything after the last dot" IS the bulk of the name (an early dot, then hundreds of
 * bytes with none), which would otherwise starve the basename to nothing while still blowing
 * past the total limit on its own. */
private const val MAX_EXTENSION_BUDGET_BYTES = MAX_CACHE_FILENAME_BYTES / 2

/**
 * The folder one attachment's cached bytes live under, keyed on [attachmentId] (stable,
 * filesystem-safe — architecture's own id pattern) — [attachmentCacheFile] is the one file
 * inside it. Split out on its own because a caller that only ever needs to let go of an
 * attachment's cached bytes (not open them) has no filename to reconstruct that path with —
 * [MessageCache.discard]'s own doc has the full reasoning.
 */
internal fun attachmentCacheFolder(cacheDir: File, attachmentId: String): File =
    File(cacheDir, "$ATTACHMENT_FILE_CACHE_DIR/$attachmentId")

/**
 * The cache path one attachment's downloaded bytes land at: [attachmentCacheFolder], holding one
 * file named after [Attachment.filename] itself. The id supplies the uniqueness a bare filename
 * can't provide on its own, which is what lets the file keep its real name instead of being
 * renamed to the id the way a single flat cache would force — `FileProvider` then reports that
 * real name, extension and all, to whatever opens or shares it.
 * Pure and Context-cheap: [cacheDir] is the one Android touchpoint, passed in rather than
 * resolved here, so this is callable from a plain JVM test.
 */
internal fun attachmentCacheFile(cacheDir: File, attachment: Attachment): File {
    val folder = attachmentCacheFolder(cacheDir, attachment.id)
    val file = File(folder, safeCacheFilename(attachment.filename, attachment.id))
    // The sanitizer below already refuses every character or segment that could nest or
    // escape; this proves it actually did rather than trusting it blindly — a name that slips
    // through surfaces here as a crash, never a silent escape out of [folder].
    check(file.parentFile == folder) { "sanitized attachment filename escaped its own folder" }
    return file
}

/**
 * [rawFilename] — the hub's own metadata, wholly untrusted — reduced to a name safe to place on
 * disk. A path separator, forward or back, and whatever precedes the last one it carries is
 * dropped: a cached file is one path segment, never a nested one. ASCII/Unicode control
 * characters (an embedded NUL chief among them — some filesystem calls truncate a path at one)
 * are stripped outright. What's left, if it is empty or nothing but `.` or `..`, falls back to
 * [fallbackId] — those two names carry OS meaning ("this folder", "its parent") that no amount
 * of sanitizing neutralizes except refusing them outright. Everything else survives untouched,
 * non-ASCII included — a Hebrew filename arriving intact is the entire point of giving each
 * attachment its own folder. [truncateToCacheLimit] is the only thing still allowed to shorten
 * what's left.
 */
internal fun safeCacheFilename(rawFilename: String?, fallbackId: String): String {
    val singleSegment = rawFilename?.replace('\\', '/')?.substringAfterLast('/') ?: ""
    val withoutControlChars = singleSegment.filterNot { it.isISOControl() }
    val safe = when (withoutControlChars) {
        "", ".", ".." -> fallbackId
        else -> withoutControlChars
    }
    return truncateToCacheLimit(safe)
}

/**
 * Shortens [name] so the RESULT — basename and extension together — is provably no more than
 * [MAX_CACHE_FILENAME_BYTES] measured in UTF-8 bytes, the filesystem's own unit, not
 * [String.length]'s UTF-16 code units. The extension (everything from the last `.`, when that
 * `.` is neither the first character nor the last) is kept whole whenever it fits inside
 * [MAX_EXTENSION_BUDGET_BYTES]: a shared voice note or PDF is type-sniffed off its name on the
 * receiving end, so a truncated basename still reads as the same kind of file where a truncated
 * extension would not. Past that budget the "extension" is truncated too, through the exact
 * same [truncateUtf8ToBytes] the basename goes through — this is what keeps an adversarial name
 * (an early dot, then hundreds of bytes with no dot after it, so "the extension" is really most
 * of the name) from consuming the whole cap on its own and leaving nothing for the basename, or
 * worse, exceeding the cap outright by being kept "whole" no matter its size. Either cut always
 * lands on a whole code point, never partway through the several bytes one UTF-8 character can
 * take, so truncation can never produce a byte sequence a decoder would reject.
 */
private fun truncateToCacheLimit(name: String): String {
    if (name.toByteArray(Charsets.UTF_8).size <= MAX_CACHE_FILENAME_BYTES) return name
    val dot = name.lastIndexOf('.')
    val hasExtension = dot in 1 until name.length - 1
    val base = if (hasExtension) name.substring(0, dot) else name
    val rawExtension = if (hasExtension) name.substring(dot) else ""
    val extension = truncateUtf8ToBytes(rawExtension, MAX_EXTENSION_BUDGET_BYTES)
    val baseBudget = (MAX_CACHE_FILENAME_BYTES - extension.toByteArray(Charsets.UTF_8).size).coerceAtLeast(0)
    return truncateUtf8ToBytes(base, baseBudget) + extension
}

/** [text], cut to at most [maxBytes] UTF-8 bytes — always at a whole code point boundary, so a
 * surrogate pair (an emoji, chief among them) is never split into a dangling half. */
private fun truncateUtf8ToBytes(text: String, maxBytes: Int): String {
    val builder = StringBuilder()
    var bytesUsed = 0
    var index = 0
    while (index < text.length) {
        val codePoint = text.codePointAt(index)
        val charCount = Character.charCount(codePoint)
        val chunk = text.substring(index, index + charCount)
        val chunkBytes = chunk.toByteArray(Charsets.UTF_8).size
        if (bytesUsed + chunkBytes > maxBytes) break
        builder.append(chunk)
        bytesUsed += chunkBytes
        index += charCount
    }
    return builder.toString()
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
 *
 * Public, not `internal`: `AttachmentSaver.saveAttachment` (`data/attachments/AttachmentSaver.kt`)
 * takes one as a parameter and is itself called from `ChatScreen`, which Kotlin's own visibility
 * rules require to be at least as visible as every type in its public signatures.
 */
interface CoilCacheReader {
    /** Whether [key] currently has a cached entry — a lookup, never a copy: what an enablement
     * check reads so that deciding "could this be shared" never itself writes anything. */
    fun contains(key: String): Boolean

    /** Copies the bytes cached under [key] to [destination] and returns `true`, or returns
     * `false` without touching [destination] when nothing is cached under [key]. */
    fun copyCachedBytes(key: String, destination: File): Boolean
}

/**
 * The real [CoilCacheReader], over a live [coil3.disk.DiskCache] — [diskCache] resolves to
 * [coil3.ImageLoader.diskCache] (`AttachmentImageLoaderFactory`'s own configured cache);
 * nullable only because Coil's own property is, never actually null for this app's loader. Taken
 * as a supplier rather than the resolved cache itself: that Coil property does a disk read the
 * first time anything asks for it (creating its cache directory if it isn't there yet), so
 * resolving it up front would just move that read to whichever thread builds this reader instead
 * of the thread that actually asks [contains] or [copyCachedBytes] a question — both current
 * callers already run those under a background dispatcher, and deferring the read into them is
 * what keeps it there. Both methods close the [coil3.disk.DiskCache.Snapshot] they open — Coil
 * holds a lock on an entry for as long as its snapshot stays open, so [contains] closing
 * immediately after checking is what keeps a mere lookup from starving a real copy of the same
 * entry.
 */
internal fun coilCacheReader(diskCache: () -> DiskCache?): CoilCacheReader = object : CoilCacheReader {
    override fun contains(key: String): Boolean {
        val snapshot = diskCache()?.openSnapshot(key) ?: return false
        snapshot.close()
        return true
    }

    override fun copyCachedBytes(key: String, destination: File): Boolean {
        val cache = diskCache() ?: return false
        val snapshot = cache.openSnapshot(key) ?: return false
        snapshot.use {
            destination.parentFile?.mkdirs()
            cache.fileSystem.source(it.data).buffer().use { source ->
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
