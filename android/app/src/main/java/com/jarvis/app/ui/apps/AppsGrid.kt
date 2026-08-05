package com.jarvis.app.ui.apps

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt

/** The icon's drawn size, and the whole of the tile's touch target. Comfortably past 48dp. */
private val TILE_ICON = 62.dp

/** The ghost that follows the finger, drawn a little larger than the tile it left behind. */
private val GHOST_ICON = 70.dp

/**
 * The corner radius the icons are cut with, as a fraction of their width.
 *
 * **Measured from the assets, not chosen**, and expressed as a fraction so it survives a
 * change to the drawn size. Every icon is masked with the same rounded corner when it is
 * extracted, and the shape here has to be that one: too small and the ripple squares off
 * the artwork's corners, too large and the clip cuts the corners away — which is what a
 * hand-picked 16dp on a 62dp icon did, overshooting by nine percentage points and
 * shaving the pale border ring at each corner.
 */
private const val ICON_CORNER_FRACTION = 0.142f

/** Matches the rounded card the icon art is drawn on, so the press ripple follows the art. */
private val ICON_SHAPE = RoundedCornerShape(TILE_ICON * ICON_CORNER_FRACTION)
private val GHOST_SHAPE = RoundedCornerShape(GHOST_ICON * ICON_CORNER_FRACTION)

/**
 * Lifts the icon off the section card. The art is cream on a cream surface, so without
 * this the tile has no edge of its own at a glance.
 *
 * **A shadow rather than a drawn border, and the reason is in the source art**: three of
 * the icons carry a pencil outline around their card and four do not, so a stroke would
 * double up on some and be the only edge on others — one treatment producing two results.
 * A shadow sits outside the artwork and lands the same way on all of them.
 */
private val ICON_ELEVATION = 6.dp

/** The ghost is the only thing off the surface while a drag is running. */
private val GHOST_ELEVATION = 18.dp

/** The ghost's tilt, so a dragged icon reads as picked up rather than merely moved. */
private const val GHOST_TILT = -3f

/**
 * The grid's inset inside the section card — the same on every side, so the first icon
 * sits as far from the card's left edge as the top row does from its top.
 */
private val GRID_INSET = 18.dp

/** Between rows, measured icon-bottom to next icon-top rather than label to icon. */
private val ROW_GAP = 10.dp

/** Never let a very narrow screen close the columns up entirely. */
private val MIN_COLUMN_GAP = 8.dp

/**
 * Rows are shorter than they are wide, so a finger a whole row away should not win over
 * one a column away. Weighting the vertical term keeps the nearest slot the one that
 * looks nearest.
 */
private const val VERTICAL_BIAS = 1.15f

private const val COLUMNS = 4

/**
 * The apps home screen: every app this build knows, in the owner's order.
 *
 * **A tile is exactly as wide as its icon, and the leftover width becomes the gaps
 * between tiles.** Equal-weight cells would be the obvious layout and are wrong here:
 * they centre each icon in a cell wider than itself, so the leading icon carries the
 * grid's padding *plus* half a cell of dead space and sits visibly further from the card's
 * edge than the top row does from its top. Distributing the slack between the columns
 * instead leaves the first icon's left edge on the padding, where it belongs.
 *
 * Laid out as fixed rows rather than a lazy grid because it sizes to its contents — it
 * sits inside the menu's Apps card, which has to wrap what it holds rather than claim the
 * rest of the panel. That is also why dragging needs no edge auto-scrolling: the grid
 * cannot scroll, because it is never taller than what it holds.
 *
 * **Dragging is handled here, for the whole grid, rather than by each tile.** A tile that
 * owned its own drag would be listening for moves while the reorder it just caused slides
 * it somewhere else, so every pointer position would arrive measured from a different
 * origin than the last. One listener on a container that never moves has one coordinate
 * space for the whole gesture.
 */
@Composable
fun AppsGrid(
    tiles: List<AppTileModel>,
    editing: Boolean,
    onOpen: (String) -> Unit,
    onEnterEdit: () -> Unit,
    onMove: (Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Slot geometry, keyed by POSITION rather than by app. Slots are the fixed holes in
    // the layout; reordering moves apps between them and leaves them where they are, so
    // these stay valid for the whole drag.
    //
    // Held in ROOT coordinates, and converted only when a drag asks. Rebasing them onto
    // the grid as they arrive would mean each tile reading a value its parent writes in
    // the same layout pass — and the children are called first, so on the grid's first
    // layout every slot would be rebased against an origin still sitting at zero.
    val slots = remember { mutableStateMapOf<Int, Rect>() }
    var gridCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var dragIndex by remember { mutableIntStateOf(-1) }
    var dragPoint by remember { mutableStateOf(Offset.Zero) }

    val latestTiles by rememberUpdatedState(tiles)
    val latestOnMove by rememberUpdatedState(onMove)
    val latestOnEnterEdit by rememberUpdatedState(onEnterEdit)

    /** The slot whose centre is nearest a pointer at [point], given in grid coordinates. */
    fun nearestSlot(point: Offset): Int {
        val coordinates = gridCoords ?: return -1
        val inRoot = coordinates.localToRoot(point)
        return slots.entries
            .filter { it.key in latestTiles.indices }
            .minByOrNull { (_, rect) ->
                abs(rect.center.x - inRoot.x) + abs(rect.center.y - inRoot.y) * VERTICAL_BIAS
            }?.key ?: -1
    }

    BoxWithConstraints(
        modifier = modifier
            .padding(GRID_INSET)
            .onGloballyPositioned { gridCoords = it }
            // Long-press then drag is one gesture, so picking a tile up and moving it is
            // one motion rather than a press, a release and a second press.
            .pointerInput(Unit) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { start ->
                        val index = nearestSlot(start)
                        if (index >= 0) {
                            latestOnEnterEdit()
                            dragIndex = index
                            dragPoint = start
                        }
                    },
                    onDrag = { change, _ ->
                        if (dragIndex < 0) return@detectDragGesturesAfterLongPress
                        // The finger's position, not a running total of how far it has
                        // moved. A sum would have to be corrected every time the tile
                        // beneath it changed slots; a position is simply where it is.
                        dragPoint = change.position
                        val target = nearestSlot(dragPoint)
                        if (target >= 0 && target != dragIndex) {
                            latestOnMove(dragIndex, target)
                            dragIndex = target
                        }
                    },
                    onDragEnd = { dragIndex = -1 },
                    onDragCancel = { dragIndex = -1 },
                )
            },
    ) {
        val columnGap = ((maxWidth - TILE_ICON * COLUMNS) / (COLUMNS - 1))
            .coerceAtLeast(MIN_COLUMN_GAP)

        Column(verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
            tiles.chunked(COLUMNS).forEachIndexed { rowIndex, row ->
                // A short row packs from the left on the same column centres as a full
                // one, because the gap is fixed rather than distributed across the row.
                Row(horizontalArrangement = Arrangement.spacedBy(columnGap)) {
                    row.forEachIndexed { columnIndex, tile ->
                        val index = rowIndex * COLUMNS + columnIndex
                        AppTile(
                            tile = tile,
                            index = index,
                            editing = editing,
                            // The tile being dragged leaves its slot empty: what the eye
                            // follows is the ghost below, and drawing both would be two
                            // copies of one icon.
                            hidden = index == dragIndex,
                            onClick = { onOpen(tile.ns) },
                            onSlot = { rect -> slots[index] = rect },
                            modifier = Modifier.width(TILE_ICON),
                        )
                    }
                }
            }
        }

        if (dragIndex in tiles.indices) {
            val ghost = tiles[dragIndex]
            Image(
                painter = painterResource(ghost.icon),
                contentDescription = null,
                modifier = Modifier
                    .offset {
                        // Held slightly above centre, where a finger's own contact patch
                        // would otherwise cover the thing being moved.
                        IntOffset(
                            (dragPoint.x - GHOST_ICON.toPx() / 2f).roundToInt(),
                            (dragPoint.y - GHOST_ICON.toPx() * 0.56f).roundToInt(),
                        )
                    }
                    .size(GHOST_ICON)
                    .graphicsLayer { rotationZ = GHOST_TILT }
                    .shadow(
                        elevation = GHOST_ELEVATION,
                        shape = GHOST_SHAPE,
                        ambientColor = MaterialTheme.colorScheme.onBackground,
                        spotColor = MaterialTheme.colorScheme.onBackground,
                    )
                    .clip(GHOST_SHAPE),
            )
        }
    }
}

@Composable
private fun AppTile(
    tile: AppTileModel,
    index: Int,
    editing: Boolean,
    hidden: Boolean,
    onClick: () -> Unit,
    onSlot: (Rect) -> Unit,
    modifier: Modifier = Modifier,
) {
    val angle = wiggleAngle(index = index, active = editing && !hidden)

    Column(
        // Root coordinates: the one frame of reference both a tile and a pointer can be
        // expressed in without either waiting on the other to be measured.
        modifier = modifier.onGloballyPositioned {
            onSlot(Rect(it.positionInRoot(), it.size.toSize()))
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(
            painter = painterResource(tile.icon),
            contentDescription = null,
            modifier = Modifier
                .graphicsLayer { rotationZ = angle }
                .alpha(if (hidden) 0f else 1f)
                .size(TILE_ICON)
                .shadow(
                    elevation = ICON_ELEVATION,
                    shape = ICON_SHAPE,
                    ambientColor = MaterialTheme.colorScheme.onBackground,
                    spotColor = MaterialTheme.colorScheme.onBackground,
                )
                // Clipped BEFORE clickable so the ripple takes the icon's rounded shape.
                // The other order ripples a square over the artwork's corners. Stated
                // explicitly rather than relying on the shadow's own clip, which would
                // vanish if the elevation ever went to zero.
                .clip(ICON_SHAPE)
                // Only outside edit mode. While arranging, the icon is a handle and a tap
                // that opened something would be a rearrange ending on a screen nobody
                // asked for — and the grid above owns the gesture in any case.
                .then(if (editing) Modifier else Modifier.clickable(onClick = onClick)),
        )
        Text(
            text = tile.label,
            fontSize = 12.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .alpha(if (hidden) 0f else 1f)
                .padding(top = 7.dp),
        )
    }
}
