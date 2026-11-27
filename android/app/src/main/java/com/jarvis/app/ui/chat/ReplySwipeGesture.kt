package com.jarvis.app.ui.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import com.jarvis.app.ui.components.rememberReducedMotion
import kotlin.math.abs
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** What a message row needs to draw and drive the reply swipe. */
internal class ReplySwipeState(
    /** The pointer handling for the row; a no-op modifier while the swipe is off. */
    val modifier: Modifier,
    /** Horizontal shift of the sliding content, in px, read at draw time. */
    val translationX: () -> Float,
    /** How far the reply glyph has appeared, 0..1, read at draw time. */
    val progress: () -> Float,
)

/**
 * The drag that starts a reply: a message dragged toward the middle past [REPLY_SWIPE_THRESHOLD_DP]
 * calls [onReply] on release and then springs back; a shorter drag only springs back.
 *
 * The row's other gestures keep their touches because this claims a drag only when nobody else has
 * and it is clearly sideways: a change a scroller (thread, code block, table, form) has already
 * consumed ends the attempt, a first movement that is vertical or the wrong way ends it, and a
 * touch that starts in the system's edge gesture zones is never looked at. Once claimed, the
 * changes are consumed so a tap or long press on the same touch cannot also fire.
 */
@Composable
internal fun rememberReplySwipe(isUser: Boolean, enabled: Boolean, onReply: () -> Unit): ReplySwipeState {
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val haptics = LocalHapticFeedback.current
    val reducedMotion = rememberReducedMotion()
    val windowWidth = LocalWindowInfo.current.containerSize.width.toFloat()
    val gestureInsets = WindowInsets.systemGestures
    val currentOnReply = rememberUpdatedState(onReply)
    val thresholdPx = with(density) { REPLY_SWIPE_THRESHOLD_DP.dp.toPx() }
    val maxPx = with(density) { REPLY_SWIPE_MAX_DP.dp.toPx() }
    val offset = remember { Animatable(0f) }
    val coordinates = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val placedModifier = remember { Modifier.onPlaced { coordinates[0] = it } }

    // Anything that restarts the pointer handling cancels a spring-back in flight, which would
    // leave the content displaced for good: a row that stops accepting the swipe mid-drag
    // (selection began), a rotation, a resize, a motion-setting change. Start from rest again.
    LaunchedEffect(enabled, isUser, thresholdPx, maxPx, windowWidth, reducedMotion) {
        offset.snapTo(0f)
    }

    val modifier = placedModifier.let { placed ->
        if (!enabled) {
            placed
        } else {
            placed.pointerInput(isUser, thresholdPx, maxPx, windowWidth, reducedMotion) {
                coroutineScope {
                    val latch = ThresholdLatch()
                    awaitPointerEventScope {
                        while (true) {
                            val down = awaitFirstDown(requireUnconsumed = true)
                            val windowX = (coordinates[0]?.positionInWindow()?.x ?: 0f) + down.position.x
                            val inGestureZone = startsInGestureInset(
                                x = windowX,
                                windowWidth = windowWidth,
                                leftInset = gestureInsets.getLeft(this, layoutDirection).toFloat(),
                                rightInset = gestureInsets.getRight(this, layoutDirection).toFloat(),
                            )
                            val slop = viewConfiguration.touchSlop
                            var totalX = 0f
                            var totalY = 0f
                            var claimed = false
                            // What the claim leaves out of the offset, so the content starts moving
                            // from rest instead of jumping by the slop distance.
                            var slopX = 0f
                            var tracking = !inGestureZone
                            while (tracking) {
                                val event = awaitPointerEvent()
                                val change: PointerInputChange =
                                    event.changes.firstOrNull { it.id == down.id } ?: break
                                if (change.isConsumed) break
                                val delta = change.positionChange()
                                totalX += delta.x
                                totalY += delta.y
                                if (!claimed && change.pressed) {
                                    // Claim on the horizontal axis alone reaching the slop, as a
                                    // sideways scroller does, so a scroller's own claim always lands
                                    // first or at the same event and is seen as consumed here.
                                    if (abs(totalX) < slop) {
                                        if (abs(totalY) >= slop) break
                                        continue
                                    }
                                    if (!isClearlyHorizontal(totalX, totalY)) break
                                    if (replySwipeToward(totalX, isUser) <= 0f) {
                                        // A clearly sideways drag the wrong way: nothing else claimed
                                        // it (a sideways scroller would already have), so hold it to
                                        // the release, unmoved. Left unconsumed, the bubble's
                                        // long-press detector — which cancels on consumption, not on
                                        // travel — would turn a slow wrong-way drag into a selection.
                                        change.consume()
                                        while (true) {
                                            val next = awaitPointerEvent()
                                            val held = next.changes.firstOrNull { it.id == down.id } ?: break
                                            held.consume()
                                            if (!held.pressed) break
                                        }
                                        break
                                    }
                                    claimed = true
                                    slopX = if (totalX > 0f) slop else -slop
                                }
                                if (claimed) {
                                    change.consume()
                                    val dragX = totalX - slopX
                                    val toward = replySwipeToward(dragX, isUser)
                                    val shown = replySwipeOffset(toward, thresholdPx, maxPx)
                                    launch { offset.snapTo(shown) }
                                    if (latch.update(toward >= thresholdPx)) {
                                        haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                                    }
                                }
                                if (!change.pressed) {
                                    // A system cancel (the back gesture taking over) reaches here
                                    // as a release, so a cancel past the threshold also replies.
                                    if (claimed &&
                                        replySwipeOutcome(totalX - slopX, isUser, thresholdPx) == ReplySwipeOutcome.Reply
                                    ) {
                                        currentOnReply.value()
                                    }
                                    break
                                }
                            }
                            latch.reset()
                            if (claimed) {
                                launch {
                                    if (reducedMotion) {
                                        offset.snapTo(0f)
                                    } else {
                                        offset.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val sign = replySwipeSign(isUser)
    return ReplySwipeState(
        modifier = modifier,
        translationX = { offset.value * sign },
        progress = { replySwipeProgress(offset.value, thresholdPx) },
    )
}
