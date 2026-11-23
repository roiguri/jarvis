package com.jarvis.app.ui.chat

import kotlin.math.abs

/** How far a message must be dragged toward the middle before releasing it starts a reply. */
internal const val REPLY_SWIPE_THRESHOLD_DP = 72f

/** The furthest the content is ever drawn from rest, however far the finger goes. */
internal const val REPLY_SWIPE_MAX_DP = 104f

/** How much more sideways than vertical a drag must be before it counts as a swipe. */
private const val HORIZONTAL_DOMINANCE = 2f

/**
 * The sign of "toward the middle": the user's own bubbles sit on the right and move left, Jarvis's
 * messages sit on the left and move right, so a message always moves into the empty side.
 */
internal fun replySwipeSign(isUser: Boolean): Float = if (isUser) -1f else 1f

/** The signed horizontal drag [dx] as distance travelled toward the middle; negative is the wrong way. */
internal fun replySwipeToward(dx: Float, isUser: Boolean): Float = dx * replySwipeSign(isUser)

/**
 * Whether a swipe may start on this row at all: not while a selection is active, and only where
 * `Reply` would be offered (a message the hub has accepted — see [selectionCanReply]).
 */
internal fun replySwipeEnabled(selectionActive: Boolean, canReply: Boolean): Boolean =
    !selectionActive && canReply

/** Whether a drag whose first movement is ([dx], [dy]) is clearly sideways rather than a scroll. */
internal fun isClearlyHorizontal(dx: Float, dy: Float): Boolean =
    abs(dx) > abs(dy) * HORIZONTAL_DOMINANCE

/**
 * Whether a touch at [x] (window coordinates, [windowWidth] wide) lands in the system's edge
 * gesture zones, where the back swipe owns it.
 */
internal fun startsInGestureInset(x: Float, windowWidth: Float, leftInset: Float, rightInset: Float): Boolean =
    x < leftInset || x > windowWidth - rightInset

/**
 * The distance the content is drawn from rest for [toward] px of finger travel: one-to-one up to
 * the threshold, then increasingly resisted so it asymptotes at [maxPx]. Never negative — a drag
 * the wrong way does not move the content.
 */
internal fun replySwipeOffset(toward: Float, thresholdPx: Float, maxPx: Float): Float {
    if (toward <= 0f) return 0f
    if (toward <= thresholdPx) return toward
    val room = maxPx - thresholdPx
    val over = toward - thresholdPx
    return thresholdPx + room * (over / (over + room))
}

/** How far the reply glyph has appeared, 0..1, reaching full at the threshold. */
internal fun replySwipeProgress(offsetPx: Float, thresholdPx: Float): Float =
    (offsetPx / thresholdPx).coerceIn(0f, 1f)

/** What releasing a drag does. */
internal enum class ReplySwipeOutcome { None, Reply }

/**
 * The outcome of releasing a drag of [dx] on a row: [ReplySwipeOutcome.Reply] only when the drag
 * went toward the middle for this role and reached [thresholdPx]. Whether the row takes a swipe
 * at all is [replySwipeEnabled]'s call, made before a drag can start.
 */
internal fun replySwipeOutcome(dx: Float, isUser: Boolean, thresholdPx: Float): ReplySwipeOutcome =
    if (replySwipeToward(dx, isUser) >= thresholdPx) {
        ReplySwipeOutcome.Reply
    } else {
        ReplySwipeOutcome.None
    }

/**
 * Fires once when a drag crosses the threshold. Jitter around the line does not re-fire it; only
 * [reset] (the end of a gesture) re-arms it.
 */
internal class ThresholdLatch {
    private var fired = false

    /** Returns true exactly when [past] is true and the latch has not fired since the last reset. */
    fun update(past: Boolean): Boolean {
        if (!past || fired) return false
        fired = true
        return true
    }

    fun reset() {
        fired = false
    }
}
