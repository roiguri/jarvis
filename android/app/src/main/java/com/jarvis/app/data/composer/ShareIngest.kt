package com.jarvis.app.data.composer

import android.content.ContentResolver
import android.net.Uri
import com.jarvis.app.data.model.ATTACHMENT_MAX_BYTES
import com.jarvis.app.data.model.ATTACHMENT_MIME_ALLOWLIST
import com.jarvis.app.data.model.PendingAttachment
import com.jarvis.app.data.model.attachmentKindForMime
import com.jarvis.app.data.model.isVideoMime
import com.jarvis.app.ui.chat.attachments.localFileUri
import com.jarvis.app.ui.chat.attachments.newSharedStreamFile
import com.jarvis.app.ui.chat.attachments.queryDisplayName
import com.jarvis.app.ui.chat.attachments.queryFileSize
import com.jarvis.app.ui.chat.attachments.refusalMessages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** What a provider's unnameable type degrades to — read as `file` by [attachmentKindForMime], the
 * same way an uploader-omitted mime type already degrades on the wire. */
private const val FALLBACK_SHARED_MIME = "application/octet-stream"

/** Said when bytes we were handed could not be read at all — never silence, or the user waits for
 * a chip that is not coming (§7b). */
internal fun unreadableShareMessage(count: Int): String =
    if (count == 1) "A shared file could not be read" else "$count shared files could not be read"

/**
 * Takes another app's shared files and makes them ours.
 *
 * **The copy is the whole reason this exists.** A share's read grant lives only as long as the
 * sending app's task and cannot be persisted the way a picker's can, so a send that uploads later —
 * from WorkManager, after that task is gone — would read a URI it may no longer read. The bytes are
 * copied into this app's own storage on receipt and the staged attachment points at our copy, the
 * same shape a camera capture already takes.
 *
 * Because a copy is real disk spent on a share we might refuse, **everything knowable without
 * reading a byte is decided first** ([shareVerdict]): whether there is an account at all, the
 * per-message count, the mime allowlist, and the size cap all come from provider metadata.
 *
 * Runs on [scope] rather than a screen's, since the work has to survive the rotation or navigation
 * a share arriving from outside routinely causes.
 */
class ShareIngest(
    private val resolver: ContentResolver,
    private val cacheDir: () -> File,
    private val signedIn: suspend () -> Boolean,
    private val requests: ComposerRequests,
    private val scope: CoroutineScope,
    /** Fills in what a copied-in video needs to be drawn as media — size, length, poster. */
    private val describeVideo: suspend (PendingAttachment) -> PendingAttachment = { it },
) {

    /** [text] is whatever prose rode along with the files — a caption typed in the sending app. */
    fun ingest(uris: List<Uri>, text: String?) {
        if (uris.isEmpty()) return
        scope.launch { take(uris, text) }
    }

    private suspend fun take(uris: List<Uri>, text: String?) = withContext(Dispatchers.IO) {
        val candidates = uris.map(::describe)
        when (val verdict = shareVerdict(candidates, signedIn(), ATTACHMENT_MIME_ALLOWLIST, ATTACHMENT_MAX_BYTES)) {
            is ShareVerdict.Refused -> requests.notify(listOf(verdict.message))

            is ShareVerdict.Proceed -> {
                val copied = verdict.outcome.accepted.mapNotNull(::copyIn)
                    .map { if (isVideoMime(it.mimeType)) describeVideo(it) else it }
                val unreadable = verdict.outcome.accepted.size - copied.size
                if (copied.isNotEmpty() || !text.isNullOrBlank()) {
                    requests.submit(
                        ComposerRequest(
                            text = text.orEmpty(),
                            attachments = copied,
                            landing = shareLanding(copied),
                        ),
                    )
                }
                requests.notify(
                    refusalMessages(verdict.outcome, ATTACHMENT_MAX_BYTES) +
                        if (unreadable > 0) listOf(unreadableShareMessage(unreadable)) else emptyList(),
                )
            }
        }
    }

    /** Everything the provider will say about a shared URI without its bytes being read. */
    private fun describe(uri: Uri): PendingAttachment {
        val mimeType = resolver.getType(uri) ?: FALLBACK_SHARED_MIME
        return PendingAttachment(
            localId = UUID.randomUUID().toString(),
            uri = uri.toString(),
            mimeType = mimeType,
            kind = attachmentKindForMime(mimeType),
            displayName = queryDisplayName(resolver, uri),
            sizeBytes = queryFileSize(resolver, uri),
        )
    }

    /**
     * The candidate again, pointing at our own copy instead of the sender's URI — or null when the
     * bytes could not be read, which the caller says out loud rather than staging a chip whose
     * upload would fail later.
     *
     * Written to a temp path and renamed only once every byte has landed: a failure partway (the
     * sender going away mid-read, a full disk) must never leave a half-file that stages and uploads
     * as though it were whole — the same care [com.jarvis.app.data.outbox.SentFileCache] takes.
     */
    private fun copyIn(candidate: PendingAttachment): PendingAttachment? {
        val destination = newSharedStreamFile(cacheDir(), candidate.displayName, candidate.localId)
        val temp = File(destination.parentFile, "${destination.name}.tmp")
        return runCatching {
            resolver.openInputStream(Uri.parse(candidate.uri)).use { input ->
                checkNotNull(input) { "no stream behind ${candidate.localId}" }
                temp.outputStream().use { output -> input.copyTo(output) }
            }
            check(temp.renameTo(destination)) { "could not move $temp to $destination" }
            // A plain path, not a FileProvider URI: nothing hands a staged share to another app,
            // and owning the bytes outright is what lets the send *move* them into the attachment
            // cache instead of leaving a second copy behind (SentFileCache).
            candidate.copy(uri = localFileUri(destination))
        }.onFailure { temp.delete() }.getOrNull()
    }
}
