package com.jarvis.app.ui.chat.attachments

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size

/** Fit-to-screen — the floor of the zoom range, and where a double-tap toggles back to. */
internal const val VIEWER_FIT_SCALE = 1f

/** What a double-tap zooms IN to, from [VIEWER_FIT_SCALE]. */
internal const val VIEWER_DOUBLE_TAP_SCALE = 2f

/** The pinch ceiling. */
internal const val VIEWER_MAX_SCALE = 4f

/**
 * The viewer's live transform: uniform [scale] about the viewport's own center, plus a
 * screen-space [offset] pan on top — the same composition order `Modifier.graphicsLayer`
 * applies (scale first, around its default center origin, then translation), so this is
 * exactly what the composable feeds it, unchanged.
 */
internal data class ImageZoomTransform(
    val scale: Float = VIEWER_FIT_SCALE,
    val offset: Offset = Offset.Zero,
)

/** Never below fit, never past the pinch ceiling — true regardless of how [scale] got there. */
internal fun clampZoomScale(scale: Float): Float =
    scale.coerceIn(VIEWER_FIT_SCALE, VIEWER_MAX_SCALE)

/**
 * Re-scales [current] to [targetScale] while holding [focalPoint] (viewport-local coordinates —
 * a pinch centroid, or a double-tap position) visually fixed on screen: the "toward the tap
 * point" half of both gestures. Pan bounds are the caller's job ([clampPanOffset]); this never
 * clamps [targetScale] itself — pass an already-clamped value ([clampZoomScale]) in.
 */
internal fun zoomToward(
    current: ImageZoomTransform,
    focalPoint: Offset,
    viewportCenter: Offset,
    targetScale: Float,
): ImageZoomTransform {
    val ratio = targetScale / current.scale
    val relativeToCenter = focalPoint - viewportCenter
    val newOffset = relativeToCenter * (1f - ratio) + current.offset * ratio
    return ImageZoomTransform(scale = targetScale, offset = newOffset)
}

/**
 * Clamps [transform]'s pan so the scaled image never leaves dead space at its own edges. The
 * image exactly fills [viewportSize] at [VIEWER_FIT_SCALE] (the cell is always laid out fit
 * first), so the only overflow to bound is `scale`'s own excess over 1×, split evenly since
 * [zoomToward] scales about the viewport center — at fit this always zeroes the offset back
 * out, which is what makes "pan only while zoomed in" fall out of the bounds rather than
 * needing its own branch.
 */
internal fun clampPanOffset(transform: ImageZoomTransform, viewportSize: Size): ImageZoomTransform {
    val maxPanX = (viewportSize.width * (transform.scale - 1f) / 2f).coerceAtLeast(0f)
    val maxPanY = (viewportSize.height * (transform.scale - 1f) / 2f).coerceAtLeast(0f)
    // `0f - maxPanX`, not unary `-maxPanX`: at fit, maxPanX is 0f and negating it produces
    // -0.0f, which coerceIn then hands back as the clamped value at fit — a bit pattern
    // `Offset`'s value-class equality treats as distinct from (positive) `Offset.Zero`, even
    // though every caller reads it as the same "no pan" state.
    val clampedOffset = Offset(
        x = transform.offset.x.coerceIn(0f - maxPanX, maxPanX),
        y = transform.offset.y.coerceIn(0f - maxPanY, maxPanY),
    )
    return transform.copy(offset = clampedOffset)
}

/**
 * A pinch/drag step: scales by [zoomChange] (clamped to [VIEWER_FIT_SCALE]..[VIEWER_MAX_SCALE]),
 * re-centers on [centroid] the same way [zoomToward] does, folds in the gesture's own
 * [panChange], then clamps to [viewportSize]'s pan bounds.
 */
internal fun applyPinch(
    current: ImageZoomTransform,
    centroid: Offset,
    panChange: Offset,
    zoomChange: Float,
    viewportSize: Size,
): ImageZoomTransform {
    val targetScale = clampZoomScale(current.scale * zoomChange)
    val viewportCenter = Offset(viewportSize.width / 2f, viewportSize.height / 2f)
    val zoomed = zoomToward(current, centroid, viewportCenter, targetScale)
    val panned = zoomed.copy(offset = zoomed.offset + panChange)
    return clampPanOffset(panned, viewportSize)
}

/**
 * Double-tap: toggles [VIEWER_FIT_SCALE] ↔ [VIEWER_DOUBLE_TAP_SCALE] — zoomed in from fit, or
 * back OUT to fit from anything already zoomed in, regardless of exactly how zoomed (a pinch to
 * 3× still collapses to fit on the next double-tap, never to 2×). Re-centers on [tapPoint] the
 * same way a pinch does, then clamps to bounds like any other transform.
 */
internal fun toggleDoubleTapZoom(
    current: ImageZoomTransform,
    tapPoint: Offset,
    viewportSize: Size,
): ImageZoomTransform {
    val targetScale = if (current.scale > VIEWER_FIT_SCALE) VIEWER_FIT_SCALE else VIEWER_DOUBLE_TAP_SCALE
    val viewportCenter = Offset(viewportSize.width / 2f, viewportSize.height / 2f)
    val zoomed = zoomToward(current, tapPoint, viewportCenter, targetScale)
    return clampPanOffset(zoomed, viewportSize)
}

/**
 * The one decision [zoomableImageGestures]'s pinch/pan detector gates a raw pointer event on: two
 * or more fingers is always a pinch, never mistaken for a page-swipe, regardless of zoom — but a
 * LONE finger's drag is only ever the per-image pan once the image is already zoomed past fit. At
 * fit scale with one finger, this is false, which is what leaves that drag untouched for the
 * ancestor `HorizontalPager` to claim as a page-swipe instead.
 */
internal fun transformGestureEligible(pointerCount: Int, isZoomedIn: Boolean): Boolean =
    pointerCount > 1 || isZoomedIn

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
 *
 * [pageKeys] is whatever identity the surface keys its pages by — a sent image's attachment id, a
 * staged pick's local id — in page order, so an index resolves to the key holding that page's own
 * zoom.
 */
internal fun settledPageScale(
    pageKeys: List<String>,
    settledPage: Int,
    pageTransforms: Map<String, ImageZoomTransform>,
): Float = pageKeys.getOrNull(settledPage)?.let { pageTransforms[it]?.scale } ?: VIEWER_FIT_SCALE

/**
 * Fires on every SETTLED-page change (never a live/in-flight one — see [settledPageScale]) to
 * reset every page's zoom EXCEPT whichever one was just arrived at, so leaving a page — by
 * swipe, arrow, or thumbnail tap, all three of which change the settled page the same way —
 * always returns it to fit for next time. The arriving page needs no entry of its own added: it
 * has none already (this same reset cleared it the last time it was left, or it was never zoomed
 * to begin with), and no entry reads as fit by construction ([settledPageScale]'s own fallback).
 */
internal fun resetTransformsOnPageChange(
    pageTransforms: Map<String, ImageZoomTransform>,
    settledKey: String?,
): Map<String, ImageZoomTransform> =
    if (settledKey == null) emptyMap() else pageTransforms.filterKeys { it == settledKey }
