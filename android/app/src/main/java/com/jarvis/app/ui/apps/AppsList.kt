package com.jarvis.app.ui.apps

import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.math.sign

/**
 * A row's drawn height. Past the 48dp floor on its own, so the whole row is the touch target, and
 * tall enough to leave a margin around [ICON] rather than having the artwork touch both edges.
 */
private val ROW_HEIGHT = 60.dp

/** Between rows. Small: the list reads as one column, not as a stack of cards. */
private val ROW_GAP = 6.dp

private val ROW_SHAPE = RoundedCornerShape(16.dp)
private val ROW_PADDING = 12.dp

/** The list's inset inside whatever holds it. */
private val LIST_INSET = 8.dp

private val ICON = 46.dp
private val ICON_GAP = 14.dp

/**
 * The corner radius the icons are cut with, as a fraction of their width — **measured from the
 * assets, not chosen**. Every icon is masked with the same rounded corner when it is extracted,
 * and a hand-picked radius either squares off the artwork's corners under the press ripple or
 * shaves the pale border ring away at each one.
 */
private const val ICON_CORNER_FRACTION = 0.142f
private val ICON_SHAPE = RoundedCornerShape(ICON * ICON_CORNER_FRACTION)

/**
 * Lifts the icon off the page. The art is cream on a cream surface, so without this it has no
 * edge of its own at a glance. **A shadow rather than a stroke, and the reason is in the source
 * art**: three of the icons carry a pencil outline around their card and four do not, so a border
 * would double up on some and be the only edge on others.
 */
private val ICON_ELEVATION = 2.dp

/** The lifted row, while it is being dragged. */
private val DRAG_ELEVATION = 12.dp
private const val DRAG_SCALE = 1.03f

/**
 * How close to the viewport's edge a dragged row has to get before the list starts scrolling
 * under it. Roughly a row: near enough that reaching for it is deliberate, far enough that the
 * scroll begins before the row is already jammed against the edge.
 */
private val AUTO_SCROLL_EDGE = 64.dp

/** The fastest the list travels per frame, at the very edge. Ramped in, never applied flat. */
private val AUTO_SCROLL_MAX_STEP = 12.dp

/**
 * The slot a row dragged [offsetY] from position [from] has reached.
 *
 * Rows swap once the finger has travelled **half a row**, in either direction — so the row under
 * the finger is always the one nearest the finger, rather than swapping only after a full row of
 * travel (which reads as the list lagging behind the drag).
 *
 * [offsetY] is measured from [from]'s own home position, **not** from where the gesture started:
 * the caller rebases both every time a swap lands, because the dragged row's home moves with it.
 * Without that the second swap would be measured from a position the row no longer occupies.
 *
 * Clamped rather than wrapped — dragging past either end parks against it. A zero or negative
 * [stride] returns [from] untouched: that is a drag arriving before the first layout has given
 * the rows a height, not a state to divide by.
 */
fun reorderTarget(from: Int, offsetY: Float, stride: Float, count: Int): Int {
    if (count <= 0 || stride <= 0f) return from
    val travelled = offsetY / stride
    // Half a row in EITHER direction. `roundToInt` breaks ties upward, so at exactly half a row
    // a downward drag would swap and an upward one would not — an asymmetry too small to see
    // and, because it sits right on the threshold every drag crosses, easy to feel.
    val steps = (travelled + 0.5f * sign(travelled)).toInt()
    return (from + steps).coerceIn(0, count - 1)
}

/**
 * The row a press at [y] landed on, or `-1` past the end of the list.
 *
 * The gap between rows belongs to the row above it, so there is no dead strip between two rows
 * where a hold would start nothing.
 */
fun rowAt(y: Float, stride: Float, count: Int): Int {
    if (count <= 0 || stride <= 0f || y < 0f) return -1
    return (y / stride).toInt().takeIf { it < count } ?: -1
}

/**
 * Every app this build knows, in the owner's order, as one scrolling column.
 *
 * **One axis, which is the whole reason this is not the grid it replaces.** A grid has to
 * hit-test a pointer against every slot in two dimensions and re-measure them as they move; a
 * column only has to ask how many rows the finger has travelled, which is arithmetic
 * ([reorderTarget]) rather than geometry — and arithmetic can be tested without a device.
 *
 * **The drag is handled here, for the whole list, rather than by each row.** A row that owned its
 * own gesture would be listening for moves while the reorder it just caused slides it somewhere
 * else, so every pointer position would arrive measured from a different origin than the last.
 * One listener on a container that never moves has one coordinate space for the whole gesture.
 *
 * Long-press *then* drag is a single gesture, so picking a row up and moving it is one motion.
 * It also leaves an ordinary vertical drag alone, which is what lets a scrolling parent keep it.
 *
 * **There is no edit mode.** Rearranging begins and ends with the hold, so the list is never in a
 * state the owner has to leave — which is what a Done button and a greyed-out footer existed to
 * get them out of. Nothing on screen has to announce a mode that cannot be entered by accident.
 *
 * [scrollState] is the scroll this list sits inside, and it is a parameter rather than something
 * owned here because **a reorder that cannot scroll can only reach the rows already on screen.**
 * A finger held near the viewport's edge scrolls the list under the dragged row; without it, an
 * app twelve rows down can never be dragged to the top however long you hold it. The caller keeps
 * the `verticalScroll` modifier — it also needs this state to say whether there is more list
 * above or below.
 */
@Composable
fun AppsList(
    tiles: List<AppTileModel>,
    scrollState: ScrollState,
    onOpen: (String) -> Unit,
    onMove: (Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var dragIndex by remember { mutableIntStateOf(-1) }
    var dragOffset by remember { mutableFloatStateOf(0f) }

    /** Pixels per frame the list should travel under the finger; 0 when it should sit still. */
    var autoScroll by remember { mutableFloatStateOf(0f) }

    val density = LocalDensity.current
    val stride = with(density) { (ROW_HEIGHT + ROW_GAP).toPx() }
    val edge = with(density) { AUTO_SCROLL_EDGE.toPx() }
    val maxStep = with(density) { AUTO_SCROLL_MAX_STEP.toPx() }

    // The gesture callbacks outlive the composition that installed them (`pointerInput(Unit)`),
    // so they must not close over a stale list or a stale callback.
    val latestTiles by rememberUpdatedState(tiles)
    val latestOnMove by rememberUpdatedState(onMove)

    /**
     * Applies whatever swap the current offset has earned. Shared by the drag and the auto-scroll,
     * because scrolling the list under a still finger moves the row past its neighbours just as
     * surely as moving the finger does.
     */
    fun settle() {
        if (dragIndex < 0) return
        val target = reorderTarget(dragIndex, dragOffset, stride, latestTiles.size)
        if (target != dragIndex) {
            latestOnMove(dragIndex, target)
            // Rebase onto the slot just reached: the row's home moved with it, and the next swap
            // has to be measured from where it is now.
            dragOffset -= (target - dragIndex) * stride
            dragIndex = target
        }
    }

    // Runs only while a drag is parked in an edge zone. Each frame it scrolls, then carries the
    // dragged row by exactly what the scroll consumed — the finger has not moved, but the content
    // beneath it has, so the row has to travel that far to stay under the finger. `consumed`
    // rather than the requested step, so hitting either end of the list stops the loop instead of
    // spinning against a scroll that cannot go further.
    LaunchedEffect(autoScroll != 0f) {
        while (autoScroll != 0f) {
            val consumed = scrollState.scrollBy(autoScroll)
            if (consumed == 0f) break
            dragOffset += consumed
            settle()
            withFrameNanos { }
        }
    }

    Column(
        modifier = modifier
            .padding(LIST_INSET)
            .pointerInput(Unit) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { start ->
                        val index = rowAt(start.y, stride, latestTiles.size)
                        if (index >= 0) {
                            dragIndex = index
                            dragOffset = 0f
                        }
                    },
                    onDrag = { change, delta ->
                        if (dragIndex < 0) return@detectDragGesturesAfterLongPress
                        change.consume()
                        dragOffset += delta.y
                        settle()

                        // `change.position` is in CONTENT space — this node scrolls with the list
                        // — so the scroll offset has to come back out of it to know where the
                        // finger is against the viewport's own edges.
                        val viewportY = change.position.y - scrollState.value
                        val viewport = scrollState.viewportSize
                        autoScroll = when {
                            viewport <= 0 -> 0f
                            viewportY < edge ->
                                -maxStep * ((edge - viewportY) / edge).coerceIn(0f, 1f)
                            viewportY > viewport - edge ->
                                maxStep * ((viewportY - (viewport - edge)) / edge).coerceIn(0f, 1f)
                            else -> 0f
                        }
                    },
                    onDragEnd = {
                        dragIndex = -1
                        dragOffset = 0f
                        autoScroll = 0f
                    },
                    onDragCancel = {
                        dragIndex = -1
                        dragOffset = 0f
                        autoScroll = 0f
                    },
                )
            },
        verticalArrangement = Arrangement.spacedBy(ROW_GAP),
    ) {
        tiles.forEachIndexed { index, tile ->
            AppRow(
                tile = tile,
                dragging = index == dragIndex,
                offsetY = if (index == dragIndex) dragOffset else 0f,
                // **Guarded on a row being lifted, and the ordering is the reason.** `clickable`
                // sits on the row and the drag detector on the column above it, and a Main-pass
                // event reaches the child first — so on release from a hold that never moved,
                // the click would fire before the drag detector ever sees the finger lift, and a
                // rearrange would end on a screen nobody asked for.
                onClick = { if (dragIndex < 0) onOpen(tile.ns) },
            )
        }
    }
}

@Composable
private fun AppRow(
    tile: AppTileModel,
    dragging: Boolean,
    offsetY: Float,
    onClick: () -> Unit,
) {
    val lift = MaterialTheme.colorScheme.onBackground

    // **Every part of the lift is conditional, and none of it is a no-op left in the chain.** A
    // shadow needs an opaque shape to be cast from; at rest the row's background is the page
    // showing through, and a layer still carrying an elevation over that falls back to deriving
    // the shadow from the CONTENT's alpha — which paints a faint, offset copy of the icon and
    // name under the settled row. Dropping the modifiers entirely leaves nothing to fall back.
    val lifted = if (!dragging) {
        Modifier
    } else {
        Modifier
            // The dragged row is the only thing off the surface, and it has to draw over the rows
            // it is passing rather than under them.
            .zIndex(1f)
            .graphicsLayer {
                translationY = offsetY
                scaleX = DRAG_SCALE
                scaleY = DRAG_SCALE
            }
            .shadow(
                elevation = DRAG_ELEVATION,
                shape = ROW_SHAPE,
                clip = false,
                ambientColor = lift,
                spotColor = lift,
            )
            // The opaque surface the shadow above is cast from, and what the row it is passing
            // over is hidden by.
            .background(MaterialTheme.colorScheme.surface, ROW_SHAPE)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(ROW_HEIGHT)
            .then(lifted)
            // Clipped BEFORE clickable so the press ripple takes the row's rounded shape rather
            // than painting a rectangle over it.
            .clip(ROW_SHAPE)
            .clickable(onClick = onClick)
            .padding(horizontal = ROW_PADDING),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ICON_GAP),
    ) {
        Image(
            painter = painterResource(tile.icon),
            contentDescription = null,
            modifier = Modifier
                .size(ICON)
                .shadow(
                    elevation = ICON_ELEVATION,
                    shape = ICON_SHAPE,
                    ambientColor = lift,
                    spotColor = lift,
                )
                .clip(ICON_SHAPE),
        )
        Text(
            text = tile.label,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}
