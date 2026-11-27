package com.jarvis.app.data.outbox

import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.network.AttachmentUploadSource
import com.jarvis.app.ui.chat.attachments.attachmentCacheFile
import com.jarvis.app.ui.chat.attachments.isAppOwnedFile
import com.jarvis.app.ui.chat.attachments.localFileFrom
import java.io.File

/**
 * Puts a freshly-sent `file`-kind attachment's bytes where [attachmentCacheFile] keys a downloaded
 * attachment's bytes — the confirmed cell's own cache check then finds them and never re-fetches
 * what the hub already has ([MessageSender]'s own KDoc carries the full reasoning).
 *
 * **Moved when the app owns the source, copied when it does not**, and the difference is not an
 * optimisation. A share is copied into our own cache on receipt, so leaving the original behind
 * would store one file three times — here, in the share cache, and on the hub — and the share
 * copy would then be *unreachable*: `MessageCache.discard` releases bytes by uploaded id, so a
 * discarded failed message would free this copy and orphan that one forever, in a cache with no
 * eviction. Moving leaves exactly one local copy, and it is the one discard knows how to release.
 * A SAF pick is the opposite case — the app never owned that location, so its bytes can only be
 * read and duplicated, which is why the copy path stays.
 *
 * A move that fails falls back to the copy: the rename not happening means the source is still
 * there to read.
 *
 * [cacheDir] is a supplier, not a resolved [File] — the same deferral
 * [com.jarvis.app.data.audio.RecordedAudioCache]'s own cache dir takes, since reading it can touch
 * disk on first use and a caller decides what thread that runs on.
 *
 * Best-effort by construction: [promote] never throws. The hub already has the bytes, so a failure
 * costs nothing but this one shortcut — the confirmed cell finds no cached file and falls back to
 * the ordinary fetch path.
 */
class SentFileCache(
    private val cacheDir: () -> File,
    private val attachmentSource: AttachmentUploadSource,
) {
    fun promote(uri: String, attachment: Attachment) {
        val destination = attachmentCacheFile(cacheDir(), attachment)
        if (isAppOwnedFile(uri) && moveInto(destination, localFileFrom(uri))) return
        copyInto(destination, uri)
    }

    /** True once the bytes are at [destination] and nothing is left at the source. */
    private fun moveInto(destination: File, source: File): Boolean = runCatching {
        destination.parentFile?.mkdirs()
        source.renameTo(destination)
    }.getOrDefault(false)

    /**
     * Lands at a temp path first and is renamed onto [destination] only once every byte has
     * arrived: a failure partway (a full disk, the source going away mid-read) must never leave a
     * half-written file where the confirmed cell would mistake it for a cache hit.
     */
    private fun copyInto(destination: File, uri: String) {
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
