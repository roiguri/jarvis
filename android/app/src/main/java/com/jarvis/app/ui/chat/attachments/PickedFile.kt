package com.jarvis.app.ui.chat.attachments

import com.jarvis.app.data.model.MAX_ATTACHMENTS_PER_MESSAGE
import com.jarvis.app.data.model.PendingAttachment

/**
 * One document staged in the composer's own chip row, above the input field — the *document*
 * half of *the two composition paths* (media stages in a fullscreen preview instead). A thin
 * wrapper over [PendingAttachment] rather than a type alias for it, so a caller can tell "this is
 * specifically a staged document" from the type alone.
 */
internal data class PickedFile(val attachment: PendingAttachment)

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
