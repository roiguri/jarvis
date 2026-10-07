package com.jarvis.app.ui.chat.attachments

import kotlin.math.floor

/** A part of a video to keep, in milliseconds from its start. */
data class TrimRange(val startMs: Long, val endMs: Long) {
    init {
        require(startMs >= 0 && endMs > startMs) { "a trim must keep something, was $startMs..$endMs" }
    }

    val lengthMs: Long get() = endMs - startMs
}

/** The share of the attachment cap a trim is allowed to fill. The size of a cut is estimated from
 * its length (bytes scale with duration), and a passage busier than the average runs over that
 * estimate — the margin is what keeps an estimate that reads "fits" from being refused. */
internal const val TRIM_SIZE_MARGIN = 0.95

/** The shortest part worth sending. */
internal const val TRIM_MIN_LENGTH_MS = 1_000L

/** What [range] of a video [totalMs] long and [totalBytes] large should weigh, by its share of the
 * duration. An estimate: the real cut is what the editor's readout says before it is made. */
internal fun estimateTrimBytes(range: TrimRange, totalMs: Long, totalBytes: Long): Long =
    if (totalMs <= 0) totalBytes else (totalBytes.toDouble() * range.lengthMs / totalMs).toLong()

/** The longest part of the video whose estimate fits [capBytes] with [TRIM_SIZE_MARGIN] to spare —
 * or the whole video when it already does. */
internal fun maxTrimLengthMs(totalMs: Long, totalBytes: Long, capBytes: Long): Long {
    if (totalBytes <= 0 || totalMs <= 0) return totalMs
    val fitting = floor(capBytes * TRIM_SIZE_MARGIN * totalMs / totalBytes).toLong()
    return fitting.coerceIn(TRIM_MIN_LENGTH_MS.coerceAtMost(totalMs), totalMs)
}

/** Where the editor opens: the longest stretch that fits, from the start. */
internal fun initialTrim(totalMs: Long, totalBytes: Long, capBytes: Long): TrimRange =
    TrimRange(0, maxTrimLengthMs(totalMs, totalBytes, capBytes).coerceIn(1, totalMs.coerceAtLeast(1)))

/** Whether [range] keeps the whole video — nothing to cut, so nothing to write. */
internal fun isWholeVideo(range: TrimRange, totalMs: Long): Boolean = range.startMs <= 0 && range.endMs >= totalMs

/** Which part of the trim window a drag holds. */
internal enum class TrimHandle { Start, End, Window }

/**
 * Where [start] goes when [handle] is dragged by [deltaMs] on a video [totalMs] long whose cuts
 * may be at most [maxLengthMs]. Any millisecond is a valid start — the cut re-encodes up to the
 * next keyframe — so nothing snaps; the window never grows past [maxLengthMs], never shrinks below
 * [TRIM_MIN_LENGTH_MS], and never leaves the video. Dragging the whole window keeps its length.
 */
internal fun dragTrim(start: TrimRange, handle: TrimHandle, deltaMs: Long, totalMs: Long, maxLengthMs: Long): TrimRange {
    val minLength = TRIM_MIN_LENGTH_MS.coerceAtMost(totalMs)
    return when (handle) {
        TrimHandle.Start -> {
            val lower = (start.endMs - maxLengthMs).coerceAtLeast(0)
            val upper = (start.endMs - minLength).coerceAtLeast(lower)
            TrimRange((start.startMs + deltaMs).coerceIn(lower, upper).coerceAtMost(start.endMs - 1), start.endMs)
        }
        TrimHandle.End -> {
            val upper = minOf(totalMs, start.startMs + maxLengthMs)
            val e = (start.endMs + deltaMs).coerceIn(minOf(start.startMs + minLength, upper), upper)
            TrimRange(start.startMs, e.coerceAtLeast(start.startMs + 1))
        }
        TrimHandle.Window -> {
            val length = start.lengthMs
            val s = (start.startMs + deltaMs).coerceIn(0, (totalMs - length).coerceAtLeast(0))
            TrimRange(s, (s + length).coerceAtMost(totalMs).coerceAtLeast(s + 1))
        }
    }
}

/**
 * The trim editor while it is open over the preview: which pick it trims, the video it was opened
 * on (length and size), the range it opened with ([base], to tell whether Reset has anything to
 * do) and the one being worked on, and — while Done is cutting — how far the cut has got
 * ([progress], null until the cutter reports it). ViewModel-held, like the photo editor's session,
 * so a rotation reopens on the same range.
 */
internal data class TrimSession(
    val localId: String,
    val totalMs: Long,
    val totalBytes: Long,
    val base: TrimRange,
    val work: TrimRange,
    val saving: Boolean = false,
    val progress: Float? = null,
    val saveFailed: Boolean = false,
)
