package com.jarvis.app.ui.apps.travel

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.jarvis.app.data.apps.TravelDayDto
import com.jarvis.app.data.apps.TravelItemDto
import com.jarvis.app.ui.components.BottomDrawer
import com.jarvis.app.ui.components.JarvisTextButton
import com.jarvis.app.ui.theme.LocalJarvisColors

private val ROW_GAP = 10.dp
private val FRAME_GAP_BELOW = 12.dp
private val LIST_TOP_SPACE = 10.dp

/**
 * A day of the trip, read without leaving the grid.
 *
 * **Everything here is the itinerary's own rendering, not a smaller copy of it.** The bed rows and
 * the tags are [TravelDayFrame] itself, so the night count and the checkout wording cannot drift
 * from what the day view says; the schedule is [TravelTimelineRow], the same clock column and card
 * the timeline draws. A compact row was drawn for this in the design and is deliberately not built
 * — the column sits *around* the card rather than inside it, so there is nothing for a drawer
 * variant to strip out, and a second rendering is a second thing to keep true.
 *
 * The untimed items are named rather than dropped: a day's items are read in three places and the
 * three have to partition it, or an item is shown twice and another nowhere.
 */
@Composable
fun TravelOverviewSheet(
    day: TravelDayDto,
    days: List<TravelDayDto>,
    lodging: List<TravelItemDto>,
    onOpenDay: () -> Unit,
    onDismiss: () -> Unit,
) {
    BottomDrawer(
        title = fullDate(day.date),
        subtitle = overviewSheetSubtitle(day, days),
        onDismiss = onDismiss,
    ) {
        DayContent(day = day, days = days, lodging = lodging)
        // Names where it goes, not what it opens. The sheet already carries the whole day, so
        // "the full day" would promise something more than what is being read.
        JarvisTextButton(text = "Open in itinerary", onClick = onOpenDay)
    }
}

/**
 * Split out so the list can take [ColumnScope.weight] — the heading and the way into the day stay
 * put while only the day itself scrolls.
 */
@Composable
private fun ColumnScope.DayContent(
    day: TravelDayDto,
    days: List<TravelDayDto>,
    lodging: List<TravelItemDto>,
) {
    val colors = LocalJarvisColors.current
    val timed = remember(day) { scheduleOrder(day.items) }
    val untimed = remember(day) { untimedItems(day) }
    val frameRows = remember(day, days, lodging) { dayFrame(day, days, lodging) }
    val hasFrame = frameRows.isNotEmpty() || day.tags.isNotEmpty()

    LazyColumn(
        // `fill = false` so a quiet day keeps the sheet short and only a full one is stretched to
        // the drawer's cap.
        modifier = Modifier.weight(1f, fill = false),
        contentPadding = PaddingValues(top = LIST_TOP_SPACE),
    ) {
        if (hasFrame) {
            item("frame") {
                TravelDayFrame(
                    day = day,
                    days = days,
                    lodging = lodging,
                    modifier = Modifier.padding(bottom = FRAME_GAP_BELOW),
                )
            }
        }

        itemsIndexed(timed, key = { _, item -> item.entryId }) { index, item ->
            TravelTimelineRow(
                item = item,
                drawLineAbove = index > 0,
                drawLineBelow = index < timed.lastIndex,
                bottomGap = ROW_GAP,
            )
        }

        if (untimed.isNotEmpty()) {
            item("untimed-heading") {
                Text(
                    // The same words the day view's own drawer uses for the same items, so moving
                    // between the two does not rename them.
                    text = "ALSO ON THIS DAY",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.08.em,
                    color = colors.textTertiary,
                    modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
                )
            }
            items(untimed, key = { it.entryId }) { item ->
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

        // Only when there is genuinely nothing — no bed, no tag, nothing on or off the clock. The
        // subtitle has already said the day is empty, so this exists to stop the sheet opening onto
        // a blank space that reads as something that failed to load.
        if (!hasFrame && timed.isEmpty() && untimed.isEmpty()) {
            item("empty") {
                Text(
                    text = "Nothing on this day yet.",
                    fontSize = 13.sp,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            }
        }
    }
}
