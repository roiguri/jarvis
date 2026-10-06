package com.jarvis.app.ui.chat.attachments

import androidx.compose.ui.graphics.toArgb
import com.jarvis.app.ui.theme.Accent
import com.jarvis.app.ui.theme.Background
import com.jarvis.app.ui.theme.Destructive
import com.jarvis.app.ui.theme.Ink
import com.jarvis.app.ui.theme.Success
import com.jarvis.app.ui.theme.Warning

/**
 * What the editor does to one photo, as a spec rather than as pixels. It is always applied to the
 * pick's **original** bytes, never to a previous edit's output, so editing twice is not a
 * recompression of a recompression and returning to the identity gives back the exact original
 * (ARCH §9).
 *
 * [quarterTurns] is clockwise, normalised to `0..3`. [crop] is a window onto the photo **as
 * turned** — the frame the user sees and drags — so the render rotates first and crops second.
 * [strokes] are the opposite: held on the **upright** photo, before any turn or crop, so a later
 * turn or crop carries them along instead of leaving them where the finger was. The render draws
 * them first, then turns, then crops.
 */
data class ImageEdit(
    val quarterTurns: Int = 0,
    val crop: CropRect = CropRect.FULL,
    val strokes: List<PenStroke> = emptyList(),
) {
    init {
        require(quarterTurns in 0..3) { "quarterTurns must be normalised to 0..3, was $quarterTurns" }
    }

    /** Nothing to render: Done on this restores the original pick rather than writing a copy of it. */
    val isIdentity: Boolean get() = quarterTurns == 0 && crop == CropRect.FULL && strokes.isEmpty()

    /** A quarter turn, carrying the crop with it: the window stays on the same part of the photo. */
    fun rotated(clockwise: Boolean): ImageEdit = copy(
        quarterTurns = Math.floorMod(quarterTurns + if (clockwise) 1 else -1, 4),
        crop = crop.rotated(clockwise),
    )
}

/**
 * One freehand line, on the upright photo. [points] are fractions of its width and height (x, y
 * pairs, flattened); [width] is a fraction of its **shorter** side, so a thick line is equally thick
 * on a 12 MP original and on the screen it was drawn on. [color] is ARGB.
 */
data class PenStroke(val color: Int, val width: Float, val points: List<Float>) {
    init {
        require(points.size >= 2 && points.size % 2 == 0) { "a stroke needs at least one (x, y) point" }
    }
}

/** The three pen widths, as fractions of the photo's shorter side. */
internal enum class PenSize(val fraction: Float) { Small(0.012f), Medium(0.024f), Large(0.045f) }

/**
 * A crop window as fractions of the turned photo, so it means the same thing at any display or
 * output size.
 */
data class CropRect(val left: Float, val top: Float, val width: Float, val height: Float) {
    init {
        require(width > 0f && height > 0f) { "crop must have area, was ${width}x$height" }
        require(left >= 0f && top >= 0f && left + width <= 1f + EPSILON && top + height <= 1f + EPSILON) {
            "crop must lie inside the photo, was $this"
        }
    }

    internal fun rotated(clockwise: Boolean): CropRect =
        if (clockwise) {
            snapped(left = 1f - (top + height), top = left, width = height, height = width)
        } else {
            snapped(left = top, top = 1f - (left + width), width = height, height = width)
        }

    companion object {
        val FULL = CropRect(0f, 0f, 1f, 1f)

        /**
         * The only way a crop is built from arithmetic: every side snapped to a 1e-5 grid, never
         * below zero. A dragged window lands anywhere, and turning one right and back left
         * re-derives two of its sides by subtraction; off the grid that lands a float step away
         * from where it started, so a photo turned away and back would count as changed and the
         * discard question would name a crop nobody touched. On the grid every turn is exact.
         */
        internal fun snapped(left: Float, top: Float, width: Float, height: Float): CropRect =
            CropRect(left = snap(left), top = snap(top), width = snap(width), height = snap(height))

        private fun snap(value: Float): Float = (Math.round(value * 100_000f) / 100_000f).coerceAtLeast(0f)

        /** Float slack for a window built by subtraction, which can land a hair past the edge. */
        private const val EPSILON = 1e-4f
    }
}

/** The editor's tools, in the order the tool row draws them. */
internal enum class EditorTool { Rotate, Crop, Draw }

/** Which part of the crop frame a drag holds. */
internal enum class CropHandle { Move, Top, Bottom, Left, Right, TopLeft, TopRight, BottomLeft, BottomRight }

/** The aspect a drag keeps the crop at. Not part of the spec: it is how the frame is being drawn,
 * not what the render does. */
internal enum class CropAspect { Free, Original, Square }

/** The smallest crop side, as a fraction of the photo: below it a handle would sit on its twin. */
internal const val CROP_MIN_FRACTION = 0.12f

/**
 * The pixel aspect (width ÷ height) [aspect] holds the frame at, on a turned photo whose own
 * aspect is [frameAspect]; null when the frame is free.
 */
internal fun lockedRatio(aspect: CropAspect, frameAspect: Float): Float? = when (aspect) {
    CropAspect.Free -> null
    CropAspect.Original -> frameAspect
    CropAspect.Square -> 1f
}

/**
 * The largest window at pixel aspect [ratio] that fits inside [window], on its centre, on a photo
 * of aspect [frameAspect]. Locking a ratio shrinks the crop the user already has to that ratio
 * rather than replacing it with a fresh one — so the lock visibly does something even when the
 * crop already covers the whole photo, and never throws away where they had put it.
 */
internal fun fitWithin(window: CropRect, ratio: Float, frameAspect: Float): CropRect {
    // In fractions, a pixel ratio R means height = width × frameAspect ÷ R.
    val toHeight = frameAspect / ratio
    var width = window.width
    var height = width * toHeight
    if (height > window.height) {
        height = window.height
        width = height / toHeight
    }
    val centreX = window.left + window.width / 2f
    val centreY = window.top + window.height / 2f
    return CropRect.snapped(left = centreX - width / 2f, top = centreY - height / 2f, width = width, height = height)
}

/** Ratios a camera or a screen produces, named the way people name them. */
private val NAMED_RATIOS = listOf(1 to 1, 5 to 4, 4 to 3, 3 to 2, 16 to 10, 16 to 9, 2 to 1, 21 to 9, 3 to 1)

/**
 * The turned photo's own ratio as a label — "4:3", or "3:4" when it stands upright — which is what
 * the Original lock keeps. A ratio no camera names is written as a decimal against 1.
 */
internal fun ratioLabel(frameAspect: Float): String {
    val landscape = frameAspect >= 1f
    val long = if (landscape) frameAspect else 1f / frameAspect
    val named = NAMED_RATIOS.firstOrNull { (w, h) -> kotlin.math.abs(long - w.toFloat() / h) / long < 0.015f }
    if (named != null) {
        val (w, h) = named
        return if (landscape) "$w:$h" else "$h:$w"
    }
    val decimal = String.format(java.util.Locale.ROOT, "%.2f", long).trimEnd('0').trimEnd('.')
    return if (landscape) "$decimal:1" else "1:$decimal"
}

/**
 * [coerceIn] that cannot throw: a window on the 1e-5 grid can sit a grid step past the photo's
 * edge, which makes the room on that side a hair negative — the lower bound then wins.
 */
private fun Float.within(lower: Float, upper: Float): Float = coerceIn(lower, maxOf(lower, upper))

/**
 * Where [start] goes when [handle] is dragged by ([dx], [dy]) — fractions of the turned photo,
 * whose own pixel aspect is [frameAspect]. The window never leaves the photo, never shrinks below
 * [CROP_MIN_FRACTION], and with [aspect] locked a corner keeps the ratio: width leads, height
 * follows, both bounded by the room on the side the opposite corner anchors. Edges are not offered
 * while the aspect is locked, and a locked edge drag is applied free.
 */
internal fun dragCrop(
    start: CropRect,
    handle: CropHandle,
    dx: Float,
    dy: Float,
    frameAspect: Float,
    aspect: CropAspect,
): CropRect {
    // A window already narrower than the minimum (Square on a very wide panorama) keeps its own
    // size as the floor; the usual floor would ask for more room than the photo has.
    val minW = minOf(CROP_MIN_FRACTION, start.width)
    val minH = minOf(CROP_MIN_FRACTION, start.height)
    if (handle == CropHandle.Move) {
        return CropRect.snapped(
            left = (start.left + dx).within(0f, 1f - start.width),
            top = (start.top + dy).within(0f, 1f - start.height),
            width = start.width,
            height = start.height,
        )
    }
    val right = start.left + start.width
    val bottom = start.top + start.height
    val west = handle in setOf(CropHandle.Left, CropHandle.TopLeft, CropHandle.BottomLeft)
    val east = handle in setOf(CropHandle.Right, CropHandle.TopRight, CropHandle.BottomRight)
    val north = handle in setOf(CropHandle.Top, CropHandle.TopLeft, CropHandle.TopRight)
    val south = handle in setOf(CropHandle.Bottom, CropHandle.BottomLeft, CropHandle.BottomRight)

    var left = start.left
    var top = start.top
    var width = start.width
    var height = start.height
    if (west) { left = (start.left + dx).within(0f, right - minW); width = right - left }
    if (east) width = (start.width + dx).within(minW, 1f - start.left)
    if (north) { top = (start.top + dy).within(0f, bottom - minH); height = bottom - top }
    if (south) height = (start.height + dy).within(minH, 1f - start.top)

    val ratio = lockedRatio(aspect, frameAspect)
    if (ratio != null && (west || east) && (north || south)) {
        // In fractions, a pixel ratio R means height = width × frameAspect ÷ R.
        val toHeight = frameAspect / ratio
        val roomV = if (north) bottom else 1f - start.top
        val roomH = if (west) right else 1f - start.left
        // The floor first and the room last, so when the two disagree the room wins: a window
        // that fits the photo is always possible, a floor bigger than the photo is not.
        val floor = maxOf(minW, minH / toHeight)
        val ceiling = minOf(roomV / toHeight, roomH)
        width = width.coerceAtLeast(floor).coerceAtMost(ceiling)
        height = width * toHeight
        left = if (west) right - width else start.left
        top = if (north) bottom - height else start.top
    }
    return CropRect.snapped(left = left, top = top, width = width, height = height)
}

/**
 * The editor while it is open over the preview: which pick it edits, the spec it opened on
 * ([base]) and the one being worked on ([work]). Cancel compares the two: leaving with nothing
 * changed just closes, leaving with changes asks first ([discardPending]).
 * Held on [MediaPreviewState] for the reason the preview itself is: a rotation recreates the
 * screen, and only ViewModel-held state reopens on the same edit.
 *
 * [saving] is set while Done's render runs, so a second Done cannot start a second render.
 * [saveFailed] is set when the render threw, and is what the editor says out loud (§7b) instead
 * of closing as if the edit had landed.
 */
internal data class PhotoEditSession(
    val localId: String,
    val base: ImageEdit,
    val work: ImageEdit,
    val saving: Boolean = false,
    val saveFailed: Boolean = false,
    /** Set while "Discard edits?" is up. On the ViewModel-held state, so a rotation reopens on the
     * question still asked rather than silently dropping it. */
    val discardPending: Boolean = false,
    /** The tool whose controls are showing. Crop first: it is the edit a photo of a receipt or a
     * screen most often needs. */
    val tool: EditorTool = EditorTool.Crop,
    /** The ratio a corner drag holds the crop at. */
    val aspect: CropAspect = CropAspect.Free,
    /** The pen the next stroke is drawn with. */
    val penColor: Int = PEN_COLORS.first(),
    val penSize: PenSize = PenSize.Medium,
    /** Strokes undone and not yet replaced, newest last — what Redo puts back. A new stroke
     * clears it, because what was undone no longer follows on from what is there. */
    val redo: List<PenStroke> = emptyList(),
) {
    val hasChanges: Boolean get() = work != base
}

/**
 * The pen colours, from the palette's own constants rather than the theme: a stroke is burned into
 * the photo, so it must be the same colour whichever theme it was drawn in. Cream and ink first so
 * a line shows on any photo.
 */
internal val PEN_COLORS: List<Int> = listOf(Background, Ink, Accent, Destructive, Success, Warning).map { it.toArgb() }

/**
 * The editor's discard-confirm body, naming what would be lost rather than "your changes" — read
 * against what the editor opened on, so a change already saved by an earlier Done is not listed.
 */
internal fun editDiscardBody(base: ImageEdit, work: ImageEdit): String {
    val lost = buildList {
        if (work.quarterTurns != base.quarterTurns) add("rotation")
        // The crop turns with the photo, so it is compared after the same turn — rotating a cropped
        // photo is not also a lost crop.
        var turnedBase = base.crop
        repeat(Math.floorMod(work.quarterTurns - base.quarterTurns, 4)) { turnedBase = turnedBase.rotated(clockwise = true) }
        if (work.crop != turnedBase) add("crop")
        // Only new strokes are named. Strokes taken off a photo saved earlier come back on
        // Discard, so "won't be kept" would say the opposite of what happens; that case falls to
        // the general line below.
        val added = work.strokes.size - base.strokes.size
        if (added > 0 && work.strokes.take(base.strokes.size) == base.strokes) {
            add(if (added == 1) "drawing" else "$added drawings")
        }
    }
    if (lost.isEmpty()) return "Your changes to this photo won't be kept."
    val named = if (lost.size == 1) lost.single() else lost.dropLast(1).joinToString(", ") + " and " + lost.last()
    return "The $named won't be kept."
}

/**
 * The longest side an edited photo is written at. A ~12 MP phone photo (4000 × 3000) passes
 * untouched; larger sources are scaled down **while decoding**, which is the point — a 50 MP
 * source decoded at full size is around 200 MB of bitmap (ARCH §9).
 */
internal const val EDITED_PHOTO_MAX_EDGE = 4096

/** JPEG quality an edited photo is written at. */
internal const val EDITED_PHOTO_JPEG_QUALITY = 90

/** A pixel size; a plain pair would let width and height be swapped silently at a call site. */
internal data class PixelSize(val width: Int, val height: Int)

/**
 * [width] × [height] scaled so neither side exceeds [maxEdge], keeping the aspect ratio. Never
 * scales up, and never returns a zero side for an extreme aspect.
 */
internal fun sizeWithinEdge(width: Int, height: Int, maxEdge: Int): PixelSize {
    require(width > 0 && height > 0) { "size must be positive, was ${width}x$height" }
    val longest = maxOf(width, height)
    if (longest <= maxEdge) return PixelSize(width, height)
    val scale = maxEdge.toDouble() / longest
    return PixelSize(
        width = (width * scale).toInt().coerceAtLeast(1),
        height = (height * scale).toInt().coerceAtLeast(1),
    )
}

/**
 * The name an edited photo carries: the original's, with a `.jpg` extension, since the bytes are
 * now a JPEG whatever the original was. A provider that reported no name keeps none.
 */
internal fun editedDisplayName(original: String?): String? {
    if (original.isNullOrBlank()) return original
    val dot = original.lastIndexOf('.')
    val stem = if (dot > 0) original.substring(0, dot) else original
    return "$stem.jpg"
}
