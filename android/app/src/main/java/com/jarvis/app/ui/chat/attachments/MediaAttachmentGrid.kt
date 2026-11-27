package com.jarvis.app.ui.chat.attachments

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.ui.chat.messageBubbleShape
import com.jarvis.app.ui.theme.LocalJarvisColors

private val GRID_CONTAINER_WIDTH = 220.dp
private val GRID_GAP = 4.dp

/** The 2×2 / overflow tile size — the one arrangement the design actually mocks. Every other
 * arrangement below derives its own tile sizes from [GRID_CONTAINER_WIDTH] rather than each
 * inventing an unrelated second guess. */
private val FOUR_TILE_SIZE = 108.dp

/** Two side-by-side tiles splitting the same container width the 4-tile grid uses — not mocked
 * (design: 2- and 3-image counts are on-glass trim), and happens to land on [FOUR_TILE_SIZE]
 * itself, kept computed rather than restated as a coincidence that could silently drift. */
private val TWO_TILE_SIZE = (GRID_CONTAINER_WIDTH - GRID_GAP) / 2

/** The 3-image layout's small (stacked, right-hand) tile — not mocked, chosen so the big tile
 * still reads as the clear majority of the container. */
private val THREE_SMALL_TILE_SIZE = 70.dp
private val THREE_BIG_TILE_WIDTH = GRID_CONTAINER_WIDTH - GRID_GAP - THREE_SMALL_TILE_SIZE

/** Not a second style choice: the big tile's height MUST equal the two stacked small tiles'
 * combined height (plus the gap between them) for both columns' rows to align — computed rather
 * than hardcoded so it can never drift out of alignment if [THREE_SMALL_TILE_SIZE] is retuned. */
private val THREE_BIG_TILE_HEIGHT = THREE_SMALL_TILE_SIZE * 2 + GRID_GAP

private val OVERFLOW_COUNT_FONT_SIZE = 22.sp

/** A video tile's play disc — small enough to leave the 70 dp tiles of the 3-item layout a poster. */
private val GRID_PLAY_SIZE = 30.dp

/**
 * The inline mosaic for a message's photos and videos (design "C · media — multiple") — the entry
 * point 2+ media attachments in one message render through; a single one never reaches this
 * composable (see `AttachmentSlot`, which keeps that on the single-cell path). A video is a tile
 * like a photo, drawn from its poster with a small play disc and its length. Tapping any tile
 * opens the gallery pager at that tile's own item ([gridTileImageIndex]) — including the overflow
 * tile, which shows item index 3 and opens there too, so swiping onward reaches the rest, videos
 * among them.
 *
 * [media] and [galleryItems] are the SAME filtered, ordered list built once in `AttachmentSlot` —
 * index-for-index the same attachment — so this never re-derives either from the other. [media]
 * supplies what a tile renders ([Attachment.blurPreview], the same blur-up placeholder
 * [ImageAttachmentCell] uses, and a video's poster); [galleryItems] supplies what a tap reports
 * (the pager's own `(items, startIndex)` entry).
 *
 * [isOutbound] picks each tile's reserved-space fill ([attachmentSurfaceFor]) — the same
 * white-vs-beige role signal [ImageAttachmentCell] carries for a lone image — and, via
 * [messageBubbleShape], which of this outer Box's corners carries the bubble's tail. The
 * bubble corners live ONLY on this outer Box: tiles themselves are square-cornered and clipped
 * to it, never rounded on their own (design: "overflow:hidden") — a message's media must read
 * the same shape whether it lands as one cell or this grid.
 */
@Composable
internal fun MediaAttachmentGrid(
    media: List<Attachment>,
    galleryItems: List<GalleryItem>,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier,
    isOutbound: Boolean = false,
    onMediaTap: ((items: List<GalleryItem>, startIndex: Int) -> Unit)? = null,
) {
    val count = media.size

    Box(
        modifier = modifier
            .width(GRID_CONTAINER_WIDTH)
            .clip(messageBubbleShape(isOutbound)),
    ) {
        when (gridArrangementFor(count)) {
            GridArrangement.SIDE_BY_SIDE -> Row(horizontalArrangement = Arrangement.spacedBy(GRID_GAP)) {
                GridTile(0, DpSize(TWO_TILE_SIZE, TWO_TILE_SIZE), media, galleryItems, imageLoader, isOutbound, onMediaTap)
                GridTile(1, DpSize(TWO_TILE_SIZE, TWO_TILE_SIZE), media, galleryItems, imageLoader, isOutbound, onMediaTap)
            }
            GridArrangement.BIG_LEFT_TWO_SMALL_RIGHT -> Row(horizontalArrangement = Arrangement.spacedBy(GRID_GAP)) {
                GridTile(
                    0,
                    DpSize(THREE_BIG_TILE_WIDTH, THREE_BIG_TILE_HEIGHT),
                    media,
                    galleryItems,
                    imageLoader,
                    isOutbound,
                    onMediaTap,
                )
                Column(verticalArrangement = Arrangement.spacedBy(GRID_GAP)) {
                    val smallSize = DpSize(THREE_SMALL_TILE_SIZE, THREE_SMALL_TILE_SIZE)
                    GridTile(1, smallSize, media, galleryItems, imageLoader, isOutbound, onMediaTap)
                    GridTile(2, smallSize, media, galleryItems, imageLoader, isOutbound, onMediaTap)
                }
            }
            GridArrangement.GRID_2X2, GridArrangement.GRID_2X2_OVERFLOW -> Column(
                verticalArrangement = Arrangement.spacedBy(GRID_GAP),
            ) {
                val tileSize = DpSize(FOUR_TILE_SIZE, FOUR_TILE_SIZE)
                Row(horizontalArrangement = Arrangement.spacedBy(GRID_GAP)) {
                    GridTile(0, tileSize, media, galleryItems, imageLoader, isOutbound, onMediaTap)
                    GridTile(1, tileSize, media, galleryItems, imageLoader, isOutbound, onMediaTap)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(GRID_GAP)) {
                    GridTile(2, tileSize, media, galleryItems, imageLoader, isOutbound, onMediaTap)
                    GridTile(3, tileSize, media, galleryItems, imageLoader, isOutbound, onMediaTap)
                }
            }
        }
    }
}

/**
 * One tile. A photo is the same blur-up-then-sharp `AsyncImage` [ImageAttachmentCell] uses,
 * `Crop`ped into a fixed [size] instead of a wire-dimension-reserved one — a grid tile's box never
 * reflows, so there is nothing to measure; a video is its [SentVideoPoster] under a small play
 * disc and its length. No retry affordance: a failed load just keeps showing the blur placeholder
 * (or the plain background, if there was none) — the tap always opens the viewer, which owns its
 * own retry, so a second, competing tap-to-retry here would only race it.
 */
@Composable
private fun GridTile(
    tileIndex: Int,
    size: DpSize,
    media: List<Attachment>,
    galleryItems: List<GalleryItem>,
    imageLoader: ImageLoader,
    isOutbound: Boolean,
    onMediaTap: ((items: List<GalleryItem>, startIndex: Int) -> Unit)?,
) {
    val colors = LocalJarvisColors.current
    val attachment = media[tileIndex]
    val item = galleryItems[tileIndex]
    val overflow = isOverflowTile(tileIndex, media.size)

    Box(
        modifier = Modifier
            .size(size)
            .background(attachmentSurfaceFor(isOutbound))
            // No affordance where there is nothing to do (§7b) — mirrors `ImageAttachmentCell`'s
            // own `canTap` gate.
            .then(
                if (onMediaTap != null) {
                    Modifier.clickable(
                        role = Role.Button,
                        onClickLabel = if (item.isVideo) "Play video" else "Open image",
                        onClick = { onMediaTap(galleryItems, gridTileImageIndex(tileIndex)) },
                    )
                } else {
                    Modifier
                },
            ),
    ) {
        if (item.isVideo) {
            SentVideoPoster(attachment, Modifier.fillMaxSize())
            if (!overflow) {
                CellPlayDisc(discSize = GRID_PLAY_SIZE, modifier = Modifier.align(Alignment.Center))
                attachment.durationMs?.let {
                    LengthPill(it.toLong(), Modifier.align(Alignment.BottomStart).padding(6.dp), fontSize = 10.5.sp)
                }
            }
        } else {
            GridPhoto(attachment, item.url, imageLoader)
        }

        if (overflow) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.imageGridOverflowScrim),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "+${gridOverflowCount(media.size)}",
                    color = colors.imageViewerCloseStroke,
                    fontSize = OVERFLOW_COUNT_FONT_SIZE,
                    fontWeight = FontWeight.ExtraBold,
                )
            }
        }
    }
}

@Composable
private fun GridPhoto(attachment: Attachment, url: String, imageLoader: ImageLoader) {
    val blurBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = attachment.blurPreview) {
        value = attachment.blurPreview?.let { decodeBlurPreview(it) }
    }
    // Also the error painter, not just the loading placeholder: a failed tile should keep
    // showing the blur rather than going blank — there is no retry UI here to replace it with.
    val placeholder = blurBitmap?.let { BitmapPainter(it) }
    AsyncImage(
        model = attachmentImageRequest(LocalPlatformContext.current, url),
        contentDescription = "Image attachment",
        imageLoader = imageLoader,
        placeholder = placeholder,
        error = placeholder,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
    )
}
