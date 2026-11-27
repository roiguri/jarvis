package com.jarvis.app.ui.apps.travel

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jarvis.app.data.apps.TravelDayDto
import com.jarvis.app.data.apps.TravelItemDto
import com.jarvis.app.ui.components.BottomDrawer

private val ROW_GAP = 9.dp
private val LIST_TOP_SPACE = 11.dp

/**
 * The day's items that are on no clock, off the timeline and one tap away.
 *
 * **A drawer rather than rows sorted to the end of the day.** An item with no time is not late,
 * it is not on the schedule at all — putting it after the last stop would place it in the
 * evening, which is a time nobody set.
 *
 * The rows are [TravelPlaceCard] **unchanged**, in the payload's own order: there is no time to
 * sort by, and any other order would be the screen inventing a priority. The design draws them a
 * step smaller with a bare dot for the category chip, and that is deliberately not built — the
 * timeline supplies the time column *around* the card rather than inside it, so a card here is
 * already missing nothing a card there has, and shrinking it would be the only difference
 * between two renderings of the same thing.
 */
@Composable
fun TravelUntimedSheet(
    day: TravelDayDto,
    items: List<TravelItemDto>,
    onDismiss: () -> Unit,
) {
    BottomDrawer(
        // Where these came from, not what to do with them: they are the day's own items, put
        // there deliberately and left off the clock. A heading offering them as ideas would
        // credit the app with a suggestion nobody made.
        title = "Also on this day",
        // Which day, and the one thing they share. The drawer covers the strip that would
        // otherwise say the first, and the pill — now a bare count — never said the second.
        subtitle = "${fullDate(day.date)} · no time scheduled for these yet",
        onDismiss = onDismiss,
    ) {
        UntimedList(items)
    }
}

/** Split out so the list can take [ColumnScope.weight] — the heading above it stays put while
 * only the rows scroll, on a day with more of them than the drawer's height allows. */
@Composable
private fun ColumnScope.UntimedList(items: List<TravelItemDto>) {
    LazyColumn(
        // `fill = false` is the whole of it: a short list keeps the drawer short, and only a
        // list past the cap is stretched to it.
        modifier = Modifier.weight(1f, fill = false),
        contentPadding = PaddingValues(top = LIST_TOP_SPACE),
    ) {
        items(items, key = { it.entryId }) { item ->
            TravelPlaceCard(
                itemType = item.itemType,
                title = item.title,
                notes = item.notes,
                place = item.place,
                fromLocation = item.fromLocation,
                toLocation = item.toLocation,
                modifier = Modifier.padding(bottom = ROW_GAP),
            )
        }
    }
}
