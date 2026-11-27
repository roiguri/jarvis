package com.jarvis.app.ui.chat.attachments

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jarvis.app.ui.theme.LocalJarvisColors

/** Shared by both thumbnail strips because they genuinely agree on it — unlike their tile sizes
 * and content padding, which they do not, and which stay with each strip. */
private val MEDIA_THUMBNAIL_CORNER = 8.dp
private val MEDIA_THUMBNAIL_BORDER_WIDTH = 2.dp

/** The thumbnail strip's current-vs-rest treatment: full opacity (plus a border, drawn by
 * [MediaThumbnailTile]) on the selected tile, the rest dimmed. */
internal const val THUMBNAIL_DIMMED_ALPHA = 0.5f
internal fun thumbnailAlpha(isSelected: Boolean): Float = if (isSelected) 1f else THUMBNAIL_DIMMED_ALPHA

/**
 * The `animateScrollToItem(page, offset)` offset that lands the target tile near the middle of the
 * strip rather than flush at its start — the standard "negative half the viewport, plus half the
 * item" centering formula: shifting the scroll target back by `viewportWidthPx / 2` would put the
 * item's own start at the viewport's center, and shifting it forward again by `itemWidthPx / 2`
 * moves the item's CENTER there instead. Only approximate near the strip's own ends (there is no
 * content before the first tile or after the last to center into), which is fine —
 * `animateScrollToItem` clamps there on its own, nothing forces it.
 */
internal fun centeredThumbnailScrollOffset(viewportWidthPx: Int, itemWidthPx: Int): Int =
    -(viewportWidthPx / 2 - itemWidthPx / 2)

/**
 * One tile in either thumbnail strip — the part the two surfaces agree on completely: dimmed
 * unless it is the open page, clipped to the shared corner, bordered while selected, and tappable
 * to jump the pager to it.
 *
 * **Sizing is the caller's**, passed in [modifier], because it is one of the things the two strips
 * genuinely disagree about (44dp in the gallery, 52dp in the send preview) — along with how each
 * reaches the platform's touch-target floor. [content] is the image itself: the gallery loads
 * through an attachment request, the preview from a picked `Uri`, and neither belongs here.
 *
 * There is deliberately no overlay slot. Only the preview draws anything over a tile (its remove
 * ✕), so a slot here would be a parameter that exists for one caller and is `null` for the other.
 */
@Composable
internal fun MediaThumbnailTile(
    selected: Boolean,
    onClickLabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = LocalJarvisColors.current
    val shape = RoundedCornerShape(MEDIA_THUMBNAIL_CORNER)
    Box(
        modifier = modifier
            .alpha(thumbnailAlpha(selected))
            .clip(shape)
            .then(
                if (selected) {
                    Modifier.border(MEDIA_THUMBNAIL_BORDER_WIDTH, colors.imageViewerCloseStroke, shape)
                } else {
                    Modifier
                },
            )
            .clickable(role = Role.Button, onClickLabel = onClickLabel, onClick = onClick),
        content = content,
    )
}

/**
 * Keeps [currentPage]'s tile centered under the open image as the page changes — by swipe, arrow,
 * or a thumbnail tap, all three of which move the pager's page the same way, so one effect covers
 * all three.
 *
 * Keyed on the pager's LIVE page, not its settled one: the strip should track a swipe smoothly as
 * it happens rather than snap only once it lands — the opposite of what the zoom gating wants, and
 * the reason these two read different page values from the same pager.
 *
 * [stripWidthPx] is measured by the caller (`Modifier.onSizeChanged` on its own strip) and is 0
 * until the first layout pass, which is why nothing scrolls until it is real.
 */
@Composable
internal fun ThumbnailStripFollowsPager(
    listState: LazyListState,
    currentPage: Int,
    stripWidthPx: Int,
    tileSize: Dp,
) {
    val density = LocalDensity.current
    LaunchedEffect(currentPage, stripWidthPx) {
        if (stripWidthPx > 0) {
            val itemWidthPx = with(density) { tileSize.toPx() }.toInt()
            listState.animateScrollToItem(currentPage, centeredThumbnailScrollOffset(stripWidthPx, itemWidthPx))
        }
    }
}
