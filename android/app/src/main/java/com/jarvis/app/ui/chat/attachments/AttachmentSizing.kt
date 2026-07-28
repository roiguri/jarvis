package com.jarvis.app.ui.chat.attachments

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The aspect-ratio band an inbound image's bounded cell is clamped into (design: "B · media —
 * single"), so an extreme portrait or panorama doesn't stretch a fixed-width cell into a
 * wildly tall or short one — cropped to the band, never fullscreen (fullscreen, zoom, and the
 * multi-image grid are deferred).
 */
private const val MIN_ASPECT_RATIO = 0.6f
private const val MAX_ASPECT_RATIO = 1.9f

/**
 * What the cell reserves while dimensions are unknown — a missing `width`/`height` degrades
 * to this rather than a hard error (architecture §5); the cell re-measures once the real
 * image lands, at the cost of a brief reflow for that one image.
 */
internal const val DEFAULT_ASPECT_RATIO = 4f / 3f

/** [width]/[height] clamped into the sizing band above; a nonsensical pair falls back to
 * [DEFAULT_ASPECT_RATIO] rather than an invalid or infinite ratio. */
internal fun clampedAspectRatio(width: Int, height: Int): Float {
    if (width <= 0 || height <= 0) return DEFAULT_ASPECT_RATIO
    return (width.toFloat() / height.toFloat()).coerceIn(MIN_ASPECT_RATIO, MAX_ASPECT_RATIO)
}

/**
 * The bounded image cell's fixed width (design: "B · media — single" — a ~226px-wide cell in
 * a 412px-wide frame, ~55% of content width) — never the message column's full width.
 */
internal val IMAGE_CELL_WIDTH: Dp = 226.dp

/** [IMAGE_CELL_WIDTH] paired with the height its aspect ratio gives it. */
internal data class ImageCellSize(val width: Dp, val height: Dp)

/**
 * The bounded cell's size: [IMAGE_CELL_WIDTH] wide, height from the aspect ratio — clamped by
 * the same band [clampedAspectRatio] already enforces, which is what keeps the height
 * "sensible" (design's own example, 226×188, is comfortably inside it). Wire dimensions
 * ([wireWidth]/[wireHeight]) give an aspect that never changes once laid out; missing
 * dimensions fall back to [measuredAspectRatio] — written once Coil reports the real decoded
 * size — or, before that, [DEFAULT_ASPECT_RATIO]. The same "placeholder-then-measure" degrade
 * as before, now expressed as a height change at a fixed width rather than a full-width reflow.
 */
internal fun imageCellSize(
    wireWidth: Int?,
    wireHeight: Int?,
    measuredAspectRatio: Float?,
): ImageCellSize {
    val aspectRatio = if (wireWidth != null && wireHeight != null) {
        clampedAspectRatio(wireWidth, wireHeight)
    } else {
        measuredAspectRatio ?: DEFAULT_ASPECT_RATIO
    }
    return ImageCellSize(IMAGE_CELL_WIDTH, IMAGE_CELL_WIDTH / aspectRatio)
}
