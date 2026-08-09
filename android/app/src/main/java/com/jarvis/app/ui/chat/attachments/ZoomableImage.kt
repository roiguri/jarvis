package com.jarvis.app.ui.chat.attachments

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import kotlin.math.abs

/** [ImageZoomTransform]'s `rememberSaveable` saver — what carries one page's zoom across a
 * rotation. Internal (not private) so its save/restore round trip is unit-testable directly. */
internal val ImageZoomTransformSaver: Saver<ImageZoomTransform, Any> = listSaver(
    save = { listOf(it.scale, it.offset.x, it.offset.y) },
    restore = { ImageZoomTransform(scale = it[0], offset = Offset(it[1], it[2])) },
)

/**
 * Every open page's zoom, keyed by the page's own identity rather than its index — flattened the
 * same way [ImageZoomTransformSaver] flattens one transform, just repeated per entry. An untouched
 * page has no entry at all (its transform defaults to fit), so a pager nobody has zoomed into
 * saves nothing: `listSaver` returns `null` for an empty list rather than persisting one, and a
 * slot with nothing saved restores from the caller's own empty-map default — the same state.
 * Internal (not private) so its round trip is unit-testable directly.
 */
internal val PageZoomMapSaver: Saver<Map<String, ImageZoomTransform>, Any> = listSaver(
    save = { map -> map.flatMap { (key, transform) -> listOf(key, transform.scale, transform.offset.x, transform.offset.y) } },
    restore = { saved ->
        saved.chunked(4).associate { (key, scale, x, y) ->
            (key as String) to ImageZoomTransform(scale as Float, Offset(x as Float, y as Float))
        }
    },
)

/**
 * A `detectTransformGestures`-style pinch/pan detector, gated by [transformGestureEligible] so a
 * LONE finger's drag is consumed only once the image is already zoomed past fit — at fit scale it
 * is left completely untouched (never even marked past touch slop), which is what lets the
 * ancestor `HorizontalPager`'s own drag recognition claim that same raw movement for paging
 * instead. A second finger joining is always eligible regardless of zoom, since two fingers is
 * never mistaken for a swipe. Modeled on Compose's own `detectTransformGestures` (same touch-slop
 * accumulation, same per-frame callback) with that one gate added — `userScrollEnabled` toggling
 * on the pager alone was not enough, since the pager can only page a drag nobody upstream of it
 * already consumed, and the plain `detectTransformGestures` this replaced consumed every drag
 * regardless of zoom.
 */
private suspend fun PointerInputScope.detectZoomAndConditionalPan(
    isZoomedIn: () -> Boolean,
    onGesture: (centroid: Offset, pan: Offset, zoom: Float) -> Unit,
) {
    awaitEachGesture {
        var zoom = 1f
        var pan = Offset.Zero
        var pastTouchSlop = false
        val touchSlop = viewConfiguration.touchSlop

        awaitFirstDown(requireUnconsumed = false)
        do {
            val event = awaitPointerEvent()
            val canceled = event.changes.any { it.isConsumed }
            if (!canceled) {
                val pointerCount = event.changes.count { it.pressed }
                if (transformGestureEligible(pointerCount, isZoomedIn())) {
                    val zoomChange = event.calculateZoom()
                    val panChange = event.calculatePan()

                    if (!pastTouchSlop) {
                        zoom *= zoomChange
                        pan += panChange
                        val centroidSize = event.calculateCentroidSize(useCurrent = false)
                        val zoomMotion = abs(1 - zoom) * centroidSize
                        val panMotion = pan.getDistance()
                        if (zoomMotion > touchSlop || panMotion > touchSlop) {
                            pastTouchSlop = true
                        }
                    }

                    if (pastTouchSlop) {
                        val centroid = event.calculateCentroid(useCurrent = false)
                        if (zoomChange != 1f || panChange != Offset.Zero) {
                            onGesture(centroid, panChange, zoomChange)
                        }
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    }
                }
                // Not eligible (one finger, still at fit): leave every change unconsumed, so the
                // ancestor pager sees the same untouched raw movement and can claim it as a page.
            }
        } while (!canceled && event.changes.any { it.pressed })
    }
}

/**
 * The gesture half of a zoomable pager page: double-tap zoom, pinch, and the pan that is handed
 * over only once zoomed in ([detectZoomAndConditionalPan]). [onTap] is optional — a surface with
 * chrome to toggle passes one, a surface with none passes nothing, and no tap detector runs for it.
 *
 * The drawing half stays at the call site: each surface applies [ImageZoomTransform] to its own
 * image through `Modifier.graphicsLayer`, and they clip differently.
 *
 * **[viewportSize] and [currentTransform] are getters, and that is load-bearing rather than a
 * style choice.** Both `pointerInput` blocks are keyed on [pageKey], so their gesture coroutines
 * launch once per page and are never re-launched on a recomposition — a value captured at call
 * time would go stale the moment the first zoom changed it, and every later gesture would compose
 * against the transform the page started with. Reading through a lambda inside the callback
 * re-reads the live state on the frame the gesture actually fires.
 */
internal fun Modifier.zoomableImageGestures(
    pageKey: String,
    viewportSize: () -> Size,
    currentTransform: () -> ImageZoomTransform,
    onTransformChange: (ImageZoomTransform) -> Unit,
    onTap: (() -> Unit)? = null,
): Modifier = this
    .pointerInput(pageKey) {
        detectTapGestures(
            onTap = onTap?.let { tap -> { _: Offset -> tap() } },
            onDoubleTap = { tapPoint ->
                onTransformChange(toggleDoubleTapZoom(currentTransform(), tapPoint, viewportSize()))
            },
        )
    }
    .pointerInput(pageKey) {
        detectZoomAndConditionalPan(
            isZoomedIn = { currentTransform().scale > VIEWER_FIT_SCALE },
            onGesture = { centroid, pan, zoom ->
                onTransformChange(applyPinch(currentTransform(), centroid, pan, zoom, viewportSize()))
            },
        )
    }
