package com.jarvis.app.ui.chat.attachments

/**
 * What the editor does to one photo, as a spec rather than as pixels. It is always applied to the
 * pick's **original** bytes, never to a previous edit's output, so editing twice is not a
 * recompression of a recompression and returning to the identity gives back the exact original
 * (ARCH §9).
 *
 * [quarterTurns] is clockwise, normalised to `0..3`.
 */
data class ImageEdit(val quarterTurns: Int = 0) {
    init {
        require(quarterTurns in 0..3) { "quarterTurns must be normalised to 0..3, was $quarterTurns" }
    }

    /** Nothing to render: Done on this restores the original pick rather than writing a copy of it. */
    val isIdentity: Boolean get() = quarterTurns == 0

    fun rotated(clockwise: Boolean): ImageEdit =
        copy(quarterTurns = Math.floorMod(quarterTurns + if (clockwise) 1 else -1, 4))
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
) {
    val hasChanges: Boolean get() = work != base
}

/**
 * The editor's discard-confirm body, naming what would be lost rather than "your changes" — read
 * against what the editor opened on, so a change already saved by an earlier Done is not listed.
 */
internal fun editDiscardBody(base: ImageEdit, work: ImageEdit): String =
    if (work.quarterTurns != base.quarterTurns) "The rotation won't be kept." else "Your changes to this photo won't be kept."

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
