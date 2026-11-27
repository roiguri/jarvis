package com.jarvis.app.ui.chat.attachments

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange

/** A point closer than this to the last one (as a fraction of the photo) adds nothing visible. */
private const val MIN_POINT_STEP = 0.002f

/**
 * The strokes on the photo, and — when [active] — the finger that draws the next one.
 *
 * Lives inside the photo's own rotating layer, sized to the **upright** photo: strokes are held in
 * the upright photo's space, so they turn with it during the rotation animation, and Compose hands
 * pointer positions to a transformed layer in that layer's own coordinates — so a touch on the
 * turned photo already arrives as a point on the upright one, with no mapping of our own to get
 * wrong.
 *
 * The stroke in progress is drawn from this composable's own state and handed to [onStroke] only
 * when the finger lifts; a stroke abandoned by a configuration change is lost, every finished one
 * is not.
 */
@Composable
internal fun ImageDrawLayer(
    strokes: List<PenStroke>,
    active: Boolean,
    penColor: Int,
    penSize: PenSize,
    onStroke: (PenStroke) -> Unit,
    modifier: Modifier = Modifier,
) {
    val live = remember { mutableStateListOf<Float>() }
    val currentColor by rememberUpdatedState(penColor)
    val currentSize by rememberUpdatedState(penSize)
    val currentOnStroke by rememberUpdatedState(onStroke)

    val gestures = if (!active) {
        Modifier
    } else {
        Modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                live.clear()
                // A gesture can end without its finger lifting — the tool switched or Done tapped by
                // a second finger cancels this coroutine — and an unfinished stroke left in `live`
                // would stay drawn though it was never saved.
                try {
                    fun add(position: Offset) {
                        val x = (position.x / size.width).coerceIn(0f, 1f)
                        val y = (position.y / size.height).coerceIn(0f, 1f)
                        if (live.size >= 2) {
                            val dx = x - live[live.size - 2]
                            val dy = y - live[live.size - 1]
                            if (dx * dx + dy * dy < MIN_POINT_STEP * MIN_POINT_STEP) return
                        }
                        live.add(x)
                        live.add(y)
                    }
                    add(down.position)
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (change.positionChange() != Offset.Zero) add(change.position)
                        change.consume()
                        if (!change.pressed) break
                    }
                    if (live.isNotEmpty()) {
                        currentOnStroke(PenStroke(color = currentColor, width = currentSize.fraction, points = live.toList()))
                    }
                } finally {
                    live.clear()
                }
            }
        }
    }

    Canvas(modifier = modifier.fillMaxSize().then(gestures)) {
        strokes.forEach { drawPenStroke(it.points, Color(it.color), it.width) }
        if (live.isNotEmpty()) drawPenStroke(live, Color(penColor), penSize.fraction)
    }
}

/** One stroke, from fractions of the upright photo to this canvas — the same scaling the render
 * uses, so what is drawn here is what is sent. */
private fun DrawScope.drawPenStroke(points: List<Float>, color: Color, width: Float) {
    val px = width * minOf(size.width, size.height)
    if (points.size == 2) {
        drawCircle(color, radius = px / 2f, center = Offset(points[0] * size.width, points[1] * size.height))
        return
    }
    val path = Path().apply {
        moveTo(points[0] * size.width, points[1] * size.height)
        var i = 2
        while (i < points.size) {
            lineTo(points[i] * size.width, points[i + 1] * size.height)
            i += 2
        }
    }
    drawPath(path, color, style = Stroke(width = px, cap = StrokeCap.Round, join = StrokeJoin.Round))
}
