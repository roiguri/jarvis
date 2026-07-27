package com.jarvis.app.data.audio

import com.jarvis.app.data.model.Attachment
import com.jarvis.app.ui.chat.attachments.attachmentCacheFile
import java.io.File

/** The scheme a locally recorded voice note's own [com.jarvis.app.data.model.PendingAttachment.uri]
 * always carries — every other pick (Photos, Files, the camera) hands back a `content://` URI
 * instead, so this is what tells [RecordedAudioCache.promote] there is a plain file underneath
 * to move at all. */
private const val LOCAL_FILE_SCHEME = "file://"

/**
 * Moves a freshly-recorded voice note's temp file into the same cache [attachmentCacheFile]
 * already keys a downloaded attachment's bytes by — the confirmed cell's own cache check then
 * finds it and never re-fetches what the hub already has ([com.jarvis.app.data.outbox.MessageSender]'s
 * own KDoc carries the full reasoning). A move, not a copy: nothing else still needs the temp
 * file once the upload that produced [Attachment] has succeeded.
 *
 * [cacheDir] is a supplier, not a resolved [File] — the same deferral [AudioPlaybackController]'s
 * own cache dir takes, since reading it can touch disk on first use and a caller decides what
 * thread that runs on.
 *
 * Best-effort by construction: [promote] never throws. The hub already has the bytes, so a
 * failed move (disk full, a cross-volume rename, a [uri] that isn't actually a local file) costs
 * nothing but this one shortcut — the confirmed cell finds no cached file and falls back to the
 * ordinary fetch path.
 */
class RecordedAudioCache(private val cacheDir: () -> File) {
    fun promote(uri: String, attachment: Attachment) {
        runCatching {
            if (!uri.startsWith(LOCAL_FILE_SCHEME)) return@runCatching
            val source = File(uri.removePrefix(LOCAL_FILE_SCHEME))
            val destination = attachmentCacheFile(cacheDir(), attachment)
            destination.parentFile?.mkdirs()
            check(source.renameTo(destination)) { "could not move $source to $destination" }
        }
    }
}
