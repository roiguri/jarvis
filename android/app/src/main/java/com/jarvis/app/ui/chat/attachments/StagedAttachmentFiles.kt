package com.jarvis.app.ui.chat.attachments

import java.io.File

/**
 * A destination for bytes on their way **in** — a voice take, a camera capture — under
 * [directory] inside the app's own cache.
 *
 * These are the opposite of `attachment_files/`, which [attachmentCacheFile] keys by the
 * **server's** attachment id: a staged file has no such id yet, because nothing has been uploaded.
 * It is keyed by whatever local identity its producer minted, and it is app-owned, which is what
 * lets it be handed out through [FileProvider][androidx.core.content.FileProvider] and read again
 * later.
 *
 * **Each producer keeps its own [directory] rather than sharing one.** The bucket is what says, of
 * bytes still sitting in the cache, which path put them there — and their lifetimes genuinely
 * differ: a sent voice take is *moved* out of its directory
 * ([com.jarvis.app.data.audio.RecordedAudioCache]), while a capture is left where it is. What is
 * shared is this function, because "fresh file, make the parent on first touch" was a line each
 * producer had copied, and each said so in prose rather than in code.
 *
 * **Never call on the main thread:** `mkdirs()` creates the directory on first touch, a disk write
 * StrictMode flags on Main.
 */
internal fun stagedAttachmentFile(cacheDir: File, directory: String, filename: String): File =
    File(cacheDir, "$directory/$filename").also { it.parentFile?.mkdirs() }

/** How a staged file is written into a [com.jarvis.app.data.model.PendingAttachment]'s `uri`. A
 * plain path, not a `content://` one: `FileProvider` exists to hand a URI to *another* app, and a
 * staged file is only ever read by this one — `ContentResolver.openInputStream` takes both. */
private const val LOCAL_FILE_SCHEME = "file://"

/** [file] as a staged attachment's `uri`. */
internal fun localFileUri(file: File): String = "$LOCAL_FILE_SCHEME${file.absolutePath}"

/** The file behind a [localFileUri]. Only call once [isAppOwnedFile] says there is one. */
internal fun localFileFrom(uri: String): File = File(uri.removePrefix(LOCAL_FILE_SCHEME))

/**
 * Whether this app wrote the bytes behind [uri] and may therefore *move* them rather than copy
 * them — a recorded take, a capture, a share we copied in. A `content://` URI is somebody else's
 * (a SAF pick, the Photo Picker), so its bytes can only ever be read and duplicated.
 */
internal fun isAppOwnedFile(uri: String): Boolean = uri.startsWith(LOCAL_FILE_SCHEME)
