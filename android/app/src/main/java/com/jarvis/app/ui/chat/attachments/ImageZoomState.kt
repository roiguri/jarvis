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
