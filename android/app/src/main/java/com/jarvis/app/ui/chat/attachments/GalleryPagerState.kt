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

/**
 * Paging and per-image pan compete for the same horizontal drag; only one may own it. The pager
 * scrolls only while the gated page is at fit — the instant it is zoomed past fit, this hands
 * the drag entirely to that page's own pan ([applyPinch] already folds pan into the transform).
 * [currentPageScale] MUST come from `PagerState.settledPage`, never `currentPage` — see
 * [settledPageScale].
 */
internal fun pagerScrollEnabled(currentPageScale: Float): Boolean = currentPageScale <= VIEWER_FIT_SCALE

/**
 * Which page's zoom [pagerScrollEnabled] gates on: [settledPage] — the pager's AT-REST page —
 * never `PagerState.currentPage`, which is the live scroll position and flips to the next page
 * the instant a drag crosses the snap threshold, before the gesture settles. Gating on the live
 * value is a real bug, not a hypothetical one: a drag from page N (at fit) toward a page N+1
 * holding a stale zoom would flip `currentPage` to N+1 mid-drag, pick up its zoom, and cut the
 * still-live swipe off by disabling `userScrollEnabled` out from under it. [resetTransformsOnPageChange]
 * is what keeps a NEIGHBOUR from ever holding a stale zoom in practice now — but this stays keyed
 * on `settledPage` regardless, as the belt to that resetting's suspenders: the gate must still be
 * correct even if a leftover zoom were ever reachable some other way.
 */
internal fun settledPageScale(
    images: List<GalleryImage>,
    settledPage: Int,
    pageTransforms: Map<String, ImageZoomTransform>,
): Float = images.getOrNull(settledPage)?.let { pageTransforms[it.attachmentId]?.scale } ?: VIEWER_FIT_SCALE

/**
 * Fires on every SETTLED-page change (never a live/in-flight one — see [settledPageScale]) to
 * reset every image's zoom EXCEPT whichever one was just arrived at, so leaving an image — by
 * swipe, arrow, or thumbnail tap, all three of which change the settled page the same way —
 * always returns it to fit for next time. The arriving page needs no entry of its own added: it
 * has none already (this same reset cleared it the last time it was left, or it was never zoomed
 * to begin with), and no entry reads as fit by construction ([settledPageScale]'s own fallback).
 */
internal fun resetTransformsOnPageChange(
    pageTransforms: Map<String, ImageZoomTransform>,
    settledAttachmentId: String?,
): Map<String, ImageZoomTransform> =
    if (settledAttachmentId == null) emptyMap() else pageTransforms.filterKeys { it == settledAttachmentId }

/** The thumbnail strip's current-vs-rest treatment: full opacity (plus a border, drawn by the
 * caller) on the selected tile, the rest dimmed. */
internal const val THUMBNAIL_DIMMED_ALPHA = 0.5f
internal fun thumbnailAlpha(isSelected: Boolean): Float = if (isSelected) 1f else THUMBNAIL_DIMMED_ALPHA

/**
 * The one decision [detectZoomAndConditionalPan] gates a raw pointer event on: two or more
 * fingers is always a pinch, never mistaken for a page-swipe, regardless of zoom — but a LONE
 * finger's drag is only ever the per-image pan once the image is already zoomed past fit. At fit
 * scale with one finger, this is false, which is what leaves that drag untouched for the ancestor
 * `HorizontalPager` to claim as a page-swipe instead.
 */
internal fun transformGestureEligible(pointerCount: Int, isZoomedIn: Boolean): Boolean =
    pointerCount > 1 || isZoomedIn

/** A tap on the image flips the whole chrome overlay's shown/hidden state — nothing more to it,
 * named so the toggle is a pinned, tested contract rather than an inline `!overlayVisible`. */
internal fun toggleOverlayVisible(current: Boolean): Boolean = !current

/**
 * The thumbnail strip's `animateScrollToItem(page, offset)` offset that lands the target tile
 * near the middle of the strip rather than flush at its start — the standard "negative half the
 * viewport, plus half the item" centering formula: shifting the scroll target back by
 * `viewportWidthPx / 2` would put the item's own start at the viewport's center, and shifting it
 * forward again by `itemWidthPx / 2` moves the item's CENTER there instead. Only approximate near
 * the strip's own ends (there is no content before the first tile or after the last to center
 * into), which is fine — `animateScrollToItem` clamps there on its own, nothing forces it.
 */
internal fun centeredThumbnailScrollOffset(viewportWidthPx: Int, itemWidthPx: Int): Int =
    -(viewportWidthPx / 2 - itemWidthPx / 2)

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
