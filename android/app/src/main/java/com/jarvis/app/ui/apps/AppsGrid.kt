package com.jarvis.app.ui.apps

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.theme.LocalJarvisColors

/** The icon's drawn size, and the whole of the tile's touch target. Comfortably past 48dp. */
private val TILE_ICON = 62.dp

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

/**
 * Lifts the icon off the section card. The art is cream on a cream surface, so without
 * this the tile has no edge of its own at a glance.
 *
 * **A shadow rather than a drawn border, and the reason is in the source art**: three of
 * the icons carry a pencil outline around their card and four do not, so a stroke would
 * double up on some and be the only edge on others — one treatment producing two results.
 * A shadow sits outside the artwork and lands the same way on all of them.
 *
 * The renders arrived with a baked-in shadow of their own, which was cropped away because
 * it was uneven between icons. This replaces it with one that has a single direction and
 * takes the theme's colour instead of a photographic grey.
 */
private val ICON_ELEVATION = 6.dp

/** A switched-off tile should not float: it loses its lift along with its colour. */
private val UNAVAILABLE_ELEVATION = 1.dp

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
 * How far an unavailable tile is faded. Enough to read as switched off next to a live
 * one, not so far that the icon becomes unidentifiable — it still has to be recognisable
 * to explain itself when tapped.
 */
private const val UNAVAILABLE_ALPHA = 0.38f

private const val COLUMNS = 4

/**
 * The apps home screen: every app this build knows, in catalog order.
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
 * rest of the panel.
 */
@Composable
fun AppsGrid(
    tiles: List<AppTileModel>,
    onOpen: (String) -> Unit,
    onUnavailable: (AppTileModel) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.padding(GRID_INSET)) {
        val columnGap = ((maxWidth - TILE_ICON * COLUMNS) / (COLUMNS - 1))
            .coerceAtLeast(MIN_COLUMN_GAP)

        Column(verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
            tiles.chunked(COLUMNS).forEach { row ->
                // A short row packs from the left on the same column centres as a full
                // one, because the gap is fixed rather than distributed across the row.
                Row(horizontalArrangement = Arrangement.spacedBy(columnGap)) {
                    row.forEach { tile ->
                        AppTile(
                            tile = tile,
                            onClick = {
                                if (tile.available) onOpen(tile.ns) else onUnavailable(tile)
                            },
                            modifier = Modifier.width(TILE_ICON),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AppTile(
    tile: AppTileModel,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(
            painter = painterResource(tile.icon),
            contentDescription = null,
            // On the image rather than a modifier layer, so fading an unavailable tile
            // fades the art and not the press ripple over it.
            alpha = if (tile.available) 1f else UNAVAILABLE_ALPHA,
            modifier = Modifier
                .size(TILE_ICON)
                .shadow(
                    elevation = if (tile.available) ICON_ELEVATION else UNAVAILABLE_ELEVATION,
                    shape = ICON_SHAPE,
                    ambientColor = MaterialTheme.colorScheme.onBackground,
                    spotColor = MaterialTheme.colorScheme.onBackground,
                )
                // Clipped BEFORE clickable so the ripple takes the icon's rounded shape.
                // The other order ripples a square over the artwork's corners. Stated
                // explicitly rather than relying on the shadow's own clip, which would
                // vanish if the elevation ever went to zero.
                .clip(ICON_SHAPE)
                // The icon alone is the target: the label is a caption, and a tile whose
                // whole column reacted would light up an area far wider than the thing
                // being pressed.
                .clickable(onClick = onClick),
        )
        Text(
            text = tile.label,
            fontSize = 12.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (tile.available) {
                MaterialTheme.colorScheme.onBackground
            } else {
                colors.textTertiary
            },
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 7.dp),
        )
    }
}
