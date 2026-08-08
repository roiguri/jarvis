package com.jarvis.app.ui.apps.travel

import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jarvis.app.data.apps.TravelItemDto

private val CARD_GAP = 10.dp

/**
 * One timed entry: the clock column, and the card beside it.
 *
 * **The column is around the card, never inside it** — that seam is what lets the same card stand
 * full width in the wishlist and in the untimed drawer with nothing to strip out, and it is why no
 * surface here draws a smaller variant of either half.
 *
 * [drawLineAbove]/[drawLineBelow] are the caller's because only the caller knows where in its own
 * list this row sits; a row cannot see its neighbours.
 */
@Composable
fun TravelTimelineRow(
    item: TravelItemDto,
    drawLineAbove: Boolean,
    drawLineBelow: Boolean,
    bottomGap: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
) {
    Row(
        // The column draws the connector down to the next row, so it has to know its own height —
        // which only exists once the card beside it has set one. Min-intrinsic is what makes that
        // height available here.
        modifier = modifier.height(IntrinsicSize.Min),
    ) {
        TravelTimeColumn(
            role = item.role,
            startTime = item.startTime,
            endTime = item.endTime,
            startDate = item.startDate,
            endDate = item.endDate,
            drawLineBelow = drawLineBelow,
            drawLineAbove = drawLineAbove,
            dotColor = categoryColors(
                categoryGlyph(resolveBadge(item.itemType, item.place?.category))?.family,
            ).first,
        )
        TravelPlaceCard(
            itemType = item.itemType,
            title = item.title,
            notes = item.notes,
            place = item.place,
            modifier = Modifier.padding(start = CARD_GAP, bottom = bottomGap),
            edge = cardEdgeForRole(item.role),
            fromLocation = item.fromLocation,
            toLocation = item.toLocation,
        )
    }
}
