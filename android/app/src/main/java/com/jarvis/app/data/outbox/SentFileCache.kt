package com.jarvis.app.data.outbox

import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.network.AttachmentUploadSource
import com.jarvis.app.ui.chat.attachments.attachmentCacheFile
import java.io.File

/**
 * Copies a freshly-sent `file`-kind attachment's bytes into the same cache [attachmentCacheFile]
 * already keys a downloaded attachment's bytes by — the confirmed cell's own cache check then
 * finds them and never re-fetches what the hub already has ([MessageSender]'s own KDoc carries
 * the full reasoning). A copy, not a move: unlike a recorded voice note's own temp file
 * ([com.jarvis.app.data.audio.RecordedAudioCache]), a picked document's bytes live behind a SAF
 * `content://` grant the app does not own, so [attachmentSource] — the same one the upload
 * itself just read through — is asked to open them again rather than having a file to rename.
 *
 * The copy lands at a temp path first and is only renamed onto [attachmentCacheFile]'s own path
 * once every byte has landed: a failure partway (disk full, the source going away mid-read) must
 * never leave a half-written file where the confirmed cell would mistake it for a cache hit.
 *
 * [cacheDir] is a supplier, not a resolved [File] — the same deferral
 * [com.jarvis.app.data.audio.RecordedAudioCache]'s own cache dir takes, since reading it can
 * touch disk on first use and a caller decides what thread that runs on.
 *
 * Best-effort by construction: [copy] never throws. The hub already has the bytes, so a failed
 * copy costs nothing but this one shortcut — the confirmed cell finds no cached file and falls
 * back to the ordinary fetch path.
 */
class SentFileCache(
    private val cacheDir: () -> File,
    private val attachmentSource: AttachmentUploadSource,
) {
    fun copy(uri: String, attachment: Attachment) {
        val destination = attachmentCacheFile(cacheDir(), attachment)
        val temp = File(destination.parentFile, "${destination.name}.tmp")
        runCatching {
            temp.parentFile?.mkdirs()
            attachmentSource.open(uri).use { input ->
                temp.outputStream().use { output -> input.copyTo(output) }
            }
            check(temp.renameTo(destination)) { "could not move $temp to $destination" }
        }.onFailure { temp.delete() }
    }
}
