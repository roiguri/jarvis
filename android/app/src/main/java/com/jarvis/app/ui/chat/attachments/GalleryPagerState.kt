package com.jarvis.app.ui.chat.attachments

/** "N / M", 1-based — the top-center page counter. [currentPage] is 0-based, matching
 * `PagerState.currentPage`. */
internal fun pageCounterLabel(currentPage: Int, pageCount: Int): String =
    "${currentPage + 1} / $pageCount"

/** No wrap-around: the first page has no previous, the last has no next. */
internal fun canGoToPreviousPage(currentPage: Int): Boolean = currentPage > 0

/** No wrap-around: the last page has no next. */
internal fun canGoToNextPage(currentPage: Int, pageCount: Int): Boolean = currentPage < pageCount - 1

/**
 * A tapped image's position inside its own message's image list, clamped into range — a
 * defensive floor for the one case it could ever be out of range: the tapped attachment not
 * found in the freshly-computed gallery list. Never observed in practice (the tapped cell IS one
 * of the images the list was just built from), but `indexOfFirst` returning -1 would otherwise
 * open the pager on a nonexistent page.
 */
internal fun clampGalleryStartIndex(index: Int, imageCount: Int): Int =
    index.coerceIn(0, (imageCount - 1).coerceAtLeast(0))

/** A tap on the image flips the whole chrome overlay's shown/hidden state — nothing more to it,
 * named so the toggle is a pinned, tested contract rather than an inline `!overlayVisible`. */
internal fun toggleOverlayVisible(current: Boolean): Boolean = !current

/** What the Save button currently shows — one save at a time across the whole viewer, never one
 * per page: [DISABLED] on every page but the one actually in flight is what keeps a second fetch
 * from ever starting alongside the first, without needing a save-state entry per image the way
 * [ImageZoomTransform] needs one per page's own zoom. [SAVED] is a separate meaning from
 * [DISABLED] on purpose — one reads as "this already finished", the other as "something else is
 * running" — because the save name is derived from the attachment itself, so a second tap on an
 * unchanged-looking button after a real success writes a genuine second file rather than doing
 * nothing. */
internal enum class ImageSaveAffordance { IDLE, SAVING, DISABLED, SAVED }

/**
 * [currentAttachmentId] (the page actually on screen) against [savingAttachmentId] (`null` when
 * nothing is in flight) and [savedAttachmentIds] (every id a save has actually finished for, this
 * viewer instance only): [ImageSaveAffordance.SAVING] for the page whose OWN save is running,
 * checked first so a page can never read as both running and already done at once;
 * [ImageSaveAffordance.SAVED] for a page whose OWN save already finished, regardless of what else
 * may be running elsewhere — once a page is done, another page's in-flight save changes nothing
 * about it; [ImageSaveAffordance.DISABLED] for every OTHER page while any save runs at all — a
 * swipe away from a save in progress must not read as "free to start a second one"; and
 * [ImageSaveAffordance.IDLE] once nothing is running and this page has never finished one.
 */
internal fun imageSaveAffordance(
    currentAttachmentId: String,
    savingAttachmentId: String?,
    savedAttachmentIds: Set<String>,
): ImageSaveAffordance = when {
    savingAttachmentId == currentAttachmentId -> ImageSaveAffordance.SAVING
    currentAttachmentId in savedAttachmentIds -> ImageSaveAffordance.SAVED
    savingAttachmentId != null -> ImageSaveAffordance.DISABLED
    else -> ImageSaveAffordance.IDLE
}
