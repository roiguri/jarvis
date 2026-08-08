package com.jarvis.app.data.audio

import com.jarvis.app.data.model.Attachment
import com.jarvis.app.ui.chat.attachments.attachmentCacheFile
import com.jarvis.app.ui.chat.attachments.isAppOwnedFile
import com.jarvis.app.ui.chat.attachments.localFileFrom
import java.io.File

/**
 * Moves a sent voice note's own temp recording into the cache [attachmentCacheFile] keys by the
 * attachment's id, so the confirmed cell's ordinary cache-first check finds the bytes already
 * there and never re-fetches a clip the phone recorded seconds ago
 * (`docs/design/attachments.md` carries why voice gets that and a document does not).
 *
 * A move, not a copy: the app made this file, so there is no second owner to leave a copy for.
 * [isAppOwnedFile] is the guard — anything not written by this app is left alone rather than
 * moved out from under whoever does own it.
 *
 * Best-effort: a failure (disk full, a cross-volume rename) is swallowed, never fails the send,
 * and the cell falls back to the ordinary fetch path exactly as if nothing had promoted it.
 */
class RecordedAudioCache(private val cacheDir: () -> File) {
    fun promote(uri: String, attachment: Attachment) {
        runCatching {
            if (!isAppOwnedFile(uri)) return@runCatching
            val source = localFileFrom(uri)
            val destination = attachmentCacheFile(cacheDir(), attachment)
            destination.parentFile?.mkdirs()
            check(source.renameTo(destination)) { "could not move $source to $destination" }
        }
    }
}
