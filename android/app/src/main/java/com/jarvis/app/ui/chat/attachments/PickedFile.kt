package com.jarvis.app.ui.chat.attachments

import com.jarvis.app.data.model.MAX_ATTACHMENTS_PER_MESSAGE
import com.jarvis.app.data.model.PendingAttachment
import java.time.Instant

/**
 * One document staged in the composer's own chip row, above the input field — the *document*
 * half of *the two composition paths* (media stages in a fullscreen preview instead). Wraps a
 * [PendingAttachment] with [lastModified], the one thing the shared model does not carry:
 * [PendingAttachmentFactory.createDocument]'s own `DocumentsContract.Document.COLUMN_LAST_MODIFIED`
 * query, when the picked document's provider reports one. Null when it does not — the chip then
 * renders `size · TYPE` with no date at all, never the moment it happened to be picked instead:
 * that is a different fact from the file's own history, and showing it as if it were the same
 * one would put a false "this is from today" on a document that is a year old.
 */
internal data class PickedFile(val attachment: PendingAttachment, val lastModified: Instant?)

/**
 * The result of staging a fresh batch of document picks: the new staged list, and how many of
 * [addPickedFiles]'s own additions the per-message cap left out — what lets the caller say so out
 * loud (§7b) instead of silently dropping the tail the way a bare `take` would.
 */
internal data class PickedFilesUpdate(val files: List<PickedFile>, val droppedByCap: Int)

/**
 * Appends [additions] to [current], capped at [MAX_ATTACHMENTS_PER_MESSAGE] — the same
 * per-message ceiling the media preview's own pick list already enforces, applied here to the
 * *composer's* staged list instead of a preview's. Already-staged documents are never evicted to
 * make room for a fresh pick; the batch itself is trimmed instead, from the tail.
 */
internal fun addPickedFiles(current: List<PickedFile>, additions: List<PickedFile>): PickedFilesUpdate {
    val room = (MAX_ATTACHMENTS_PER_MESSAGE - current.size).coerceAtLeast(0)
    val accepted = additions.take(room)
    return PickedFilesUpdate(current + accepted, droppedByCap = additions.size - accepted.size)
}

/** Removes exactly the one chip whose ✕ was tapped — every other staged document is untouched. */
internal fun removePickedFile(current: List<PickedFile>, localId: String): List<PickedFile> =
    current.filterNot { it.attachment.localId == localId }
