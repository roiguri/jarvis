package com.jarvis.app.ui.chat.attachments

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.jarvis.app.data.model.Attachment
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
