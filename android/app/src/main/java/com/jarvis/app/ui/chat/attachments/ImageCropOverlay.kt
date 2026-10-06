package com.jarvis.app.ui.chat.attachments

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.jarvis.app.ui.theme.LocalJarvisColors
import kotlin.math.roundToInt

private const val CROP_SHADE_ALPHA = 0.62f
private const val CROP_GRID_ALPHA = 0.55f
private val CROP_HANDLE_TARGET = 48.dp
private val CROP_CORNER_ARM = 20.dp
private val CROP_CORNER_STROKE = 3.dp
private val CROP_EDGE_LENGTH = 22.dp
private val CROP_EDGE_THICKNESS = 4.dp

/** How far the overlay reaches past the photo on every side: half a handle's target, so a
 * handle on the photo's edge has its whole 48 dp inside the overlay. A child outside its parent's
 * bounds is not reliably hit-tested, so the room is the overlay's own rather than borrowed. */
internal val CROP_OVERLAY_MARGIN = 24.dp

/**
 * The crop frame over the turned photo. The caller sizes it to the photo's drawn bounds plus
 * [CROP_OVERLAY_MARGIN] on every side; the photo sits in the middle. Outside the window is
 * dimmed, not hidden, so what is being cut away stays visible.
 *
 * When [interactive], the window itself moves the frame and eight handles resize it — four
 * corners, and four edges unless [aspect] is locked (an edge cannot keep a ratio). Each handle is
 * drawn small and dragged through a 48 dp invisible target centred on it. There is no press
 * ripple anywhere here, so there is no target rectangle to paint by mistake; the press shows as
 * the thirds grid, which is drawn only while a drag is held. Not interactive, the frame is only
 * the dimmed outside — a crop already set, seen from another tool.
 *
 * [frameAspect] is the turned photo's pixel aspect, which a locked corner needs to keep its ratio.
 */
@Composable
internal fun ImageCropOverlay(
    crop: CropRect,
    interactive: Boolean,
    aspect: CropAspect,
    frameAspect: Float,
    onCrop: (CropRect) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val light = colors.imageViewerCloseStroke
    val shade = colors.imageViewerScrim.copy(alpha = CROP_SHADE_ALPHA)
    var dragging by remember { mutableStateOf(false) }
    // Read at the moment a drag starts and on every move, never captured once: a gesture outlives
    // the composition that started it, and a stale crop would snap the frame back on the next move.
    val currentCrop by rememberUpdatedState(crop)
    val currentAspect by rememberUpdatedState(aspect)
    val currentFrameAspect by rememberUpdatedState(frameAspect)
    val currentOnCrop by rememberUpdatedState(onCrop)

    BoxWithConstraints(modifier = modifier) {
        val density = LocalDensity.current
        val margin = with(density) { CROP_OVERLAY_MARGIN.toPx() }
        val frameW = with(density) { maxWidth.toPx() } - 2 * margin
        val frameH = with(density) { maxHeight.toPx() } - 2 * margin
        // A drag outlives the layout it started in (a window resize, say); its deltas are scaled by
        // the frame as it is now, not as it was when the gesture was set up.
        val currentFrameW by rememberUpdatedState(frameW)
        val currentFrameH by rememberUpdatedState(frameH)

        Canvas(modifier = Modifier.fillMaxSize()) {
            val pl = margin
            val pt = margin
            val pr = margin + frameW
            val pb = margin + frameH
            val l = pl + crop.left * frameW
            val t = pt + crop.top * frameH
            val r = l + crop.width * frameW
            val b = t + crop.height * frameH
            drawRect(shade, Offset(pl, pt), Size(frameW, t - pt))
            drawRect(shade, Offset(pl, b), Size(frameW, pb - b))
            drawRect(shade, Offset(pl, t), Size(l - pl, b - t))
            drawRect(shade, Offset(r, t), Size(pr - r, b - t))
            if (interactive) {
                drawRect(light, Offset(l, t), Size(r - l, b - t), style = Stroke(width = 1.dp.toPx()))
            }
            if (interactive && dragging) {
                val grid = light.copy(alpha = CROP_GRID_ALPHA)
                for (i in 1..2) {
                    val x = l + (r - l) * i / 3f
                    val y = t + (b - t) * i / 3f
                    drawLine(grid, Offset(x, t), Offset(x, b), 1.dp.toPx())
                    drawLine(grid, Offset(l, y), Offset(r, y), 1.dp.toPx())
                }
            }
        }
        if (!interactive) return@BoxWithConstraints

        fun Modifier.cropDrag(handle: CropHandle): Modifier = pointerInput(handle) {
            var start = CropRect.FULL
            var total = Offset.Zero
            detectDragGestures(
                onDragStart = {
                    start = currentCrop
                    total = Offset.Zero
                    dragging = true
                },
                onDragEnd = { dragging = false },
                onDragCancel = { dragging = false },
            ) { change, amount ->
                change.consume()
                total += amount
                currentOnCrop(
                    dragCrop(start, handle, total.x / currentFrameW, total.y / currentFrameH, currentFrameAspect, currentAspect),
                )
            }
        }

        val windowW = with(density) { (crop.width * frameW).toDp() }
        val windowH = with(density) { (crop.height * frameH).toDp() }
        Box(
            modifier = Modifier
                .offset { IntOffset((margin + crop.left * frameW).roundToInt(), (margin + crop.top * frameH).roundToInt()) }
                .size(windowW, windowH)
                .semantics { contentDescription = "Crop area" }
                .cropDrag(CropHandle.Move),
        )

        val handles = buildList {
            add(CropHandle.TopLeft); add(CropHandle.TopRight); add(CropHandle.BottomLeft); add(CropHandle.BottomRight)
            if (aspect == CropAspect.Free) {
                add(CropHandle.Top); add(CropHandle.Bottom); add(CropHandle.Left); add(CropHandle.Right)
            }
        }
        val half = with(density) { (CROP_HANDLE_TARGET / 2).toPx() }
        for (handle in handles) {
            val (fx, fy) = handleAnchor(handle, crop)
            Box(
                modifier = Modifier
                    .offset { IntOffset((margin + fx * frameW - half).roundToInt(), (margin + fy * frameH - half).roundToInt()) }
                    .size(CROP_HANDLE_TARGET)
                    .semantics { contentDescription = handleLabel(handle) }
                    .cropDrag(handle),
            ) {
                CropHandleMark(handle)
            }
        }
    }
}

/** Where on the window a handle sits, as fractions of the photo. */
private fun handleAnchor(handle: CropHandle, crop: CropRect): Pair<Float, Float> {
    val l = crop.left
    val t = crop.top
    val r = crop.left + crop.width
    val b = crop.top + crop.height
    val cx = l + crop.width / 2f
    val cy = t + crop.height / 2f
    return when (handle) {
        CropHandle.TopLeft -> l to t
        CropHandle.TopRight -> r to t
        CropHandle.BottomLeft -> l to b
        CropHandle.BottomRight -> r to b
        CropHandle.Top -> cx to t
        CropHandle.Bottom -> cx to b
        CropHandle.Left -> l to cy
        CropHandle.Right -> r to cy
        CropHandle.Move -> cx to cy
    }
}

private fun handleLabel(handle: CropHandle): String = when (handle) {
    CropHandle.TopLeft -> "Top-left crop corner"
    CropHandle.TopRight -> "Top-right crop corner"
    CropHandle.BottomLeft -> "Bottom-left crop corner"
    CropHandle.BottomRight -> "Bottom-right crop corner"
    CropHandle.Top -> "Top crop edge"
    CropHandle.Bottom -> "Bottom crop edge"
    CropHandle.Left -> "Left crop edge"
    CropHandle.Right -> "Right crop edge"
    CropHandle.Move -> "Crop area"
}

/**
 * A handle's drawn mark inside its 48 dp target, whose centre is the anchor: a corner is an L
 * whose bend sits on the anchor, an edge a short bar centred on it.
 */
@Composable
private fun CropHandleMark(handle: CropHandle) {
    val light = LocalJarvisColors.current.imageViewerCloseStroke
    Canvas(modifier = Modifier.fillMaxSize()) {
        val c = Offset(size.width / 2f, size.height / 2f)
        val stroke = CROP_CORNER_STROKE.toPx()
        val arm = CROP_CORNER_ARM.toPx()
        // The L's bend is offset inward by half a stroke so its outer edge lies on the frame line.
        val inset = stroke / 2f
        fun corner(sx: Float, sy: Float) {
            val bend = Offset(c.x + sx * inset, c.y + sy * inset)
            drawLine(light, bend, Offset(bend.x + sx * arm, bend.y), stroke)
            drawLine(light, bend, Offset(bend.x, bend.y + sy * arm), stroke)
        }
        fun bar(length: Dp, thickness: Dp, vertical: Boolean) {
            val half = length.toPx() / 2f
            val start = if (vertical) Offset(c.x, c.y - half) else Offset(c.x - half, c.y)
            val end = if (vertical) Offset(c.x, c.y + half) else Offset(c.x + half, c.y)
            drawLine(light, start, end, thickness.toPx(), cap = StrokeCap.Round)
        }
        when (handle) {
            CropHandle.TopLeft -> corner(1f, 1f)
            CropHandle.TopRight -> corner(-1f, 1f)
            CropHandle.BottomLeft -> corner(1f, -1f)
            CropHandle.BottomRight -> corner(-1f, -1f)
            CropHandle.Top, CropHandle.Bottom -> bar(CROP_EDGE_LENGTH, CROP_EDGE_THICKNESS, vertical = false)
            CropHandle.Left, CropHandle.Right -> bar(CROP_EDGE_LENGTH, CROP_EDGE_THICKNESS, vertical = true)
            CropHandle.Move -> Unit
        }
    }
}
