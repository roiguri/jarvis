package com.jarvis.app.ui.apps.travel

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.jarvis.app.R
import com.jarvis.app.data.apps.TravelDayDto
import com.jarvis.app.data.apps.TravelItemDto
import com.jarvis.app.ui.theme.LocalJarvisColors

private val CELL_HEIGHT = 74.dp
private val CELL_RADIUS = 11.dp
private val CELL_SHAPE = RoundedCornerShape(CELL_RADIUS)
private val CELL_GAP = 4.dp
private val CELL_BORDER_WIDTH = 1.dp

/** The weekday rail. One letter wide, since the column headings carry the real dates. */
private val RAIL_WIDTH = 20.dp

/**
 * The narrowest a cell may get before its bed name and tags stop fitting. It is what decides how
 * many columns are drawn, so widening a cell's contents means raising this rather than accepting
 * ellipses everywhere.
 */
private val MIN_COLUMN_WIDTH = 140.dp

private val GRID_PADDING = 14.dp
private val NAV_BUTTON_SIZE = 30.dp
private val NAV_BUTTON_SHAPE = RoundedCornerShape(9.dp)
/** The stadium the itinerary's own tag chips are drawn in. */
private val TAG_SHAPE = RoundedCornerShape(percent = 50)
private val BED_GLYPH_SIZE = 17.dp

/**
 * The trip's weeks as columns, weekdays down the side.
 *
 * **A lens over the tile the itinerary is already showing**, not a screen of its own: it is handed
 * the same day list, so it costs no query and cannot disagree with the strip it was opened from.
 * Back leaves the lens rather than the app, which is the price of not pushing a destination — and
 * the destination would have cost a second view model and a second relayed query for the same
 * trip.
 */
@Composable
fun TravelOverview(
    days: List<TravelDayDto>,
    lodging: List<TravelItemDto>,
    onOpenDay: (Int) -> Unit,
    onExit: () -> Unit,
    // The day strip's own measurement of the toggle chip, carried across the lens swap so both
    // draw it at the same size — see where TravelScreen.kt remembers it.
    chipDrawnHeightPx: Int,
    modifier: Modifier = Modifier,
) {
    // Only the grid's own back: with a day's sheet up, back closes that first. Dismissing the sheet
    // and leaving the lens on one press would lose the grid you were reading.
    var openDate by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler(enabled = openDate == null, onBack = onExit)

    val weeks = remember(days, lodging) { overviewWeeks(days, lodging) }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        // The rail and the gap that follows it are not the grid's to divide, so they come off
        // before the columns are counted.
        val available = maxWidth - GRID_PADDING * 2 - RAIL_WIDTH - CELL_GAP
        val columns = overviewColumnCount(
            availableDp = available.value.toInt(),
            minColumnDp = MIN_COLUMN_WIDTH.value.toInt(),
            gapDp = CELL_GAP.value.toInt(),
        )
        val pages = remember(weeks, columns) { overviewPages(weeks, columns) }

        // Re-seeded when the page count changes, which is what a rotation does: the page index from
        // a two-column portrait means something else entirely once four columns fit.
        var page by rememberSaveable(pages.size) { mutableIntStateOf(defaultOverviewPage(pages, days)) }
        val current = page.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        val visible = pages.getOrNull(current).orEmpty()

        Column(modifier = Modifier.fillMaxSize().padding(horizontal = GRID_PADDING)) {
            OverviewHeading(
                title = overviewHeading(visible),
                // Absent entirely on a trip whose weeks already fit. There is no month behind this
                // grid to walk into — the payload carries the trip window and nothing else — so an
                // arrow that is always present would be promising a screen that cannot exist.
                paged = pages.size > 1,
                canGoBack = current > 0,
                canGoForward = current < pages.lastIndex,
                onBack = { page = current - 1 },
                onForward = { page = current + 1 },
                onExit = onExit,
                chipDrawnHeightPx = chipDrawnHeightPx,
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(CELL_GAP),
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
            ) {
                Spacer(modifier = Modifier.width(RAIL_WIDTH))
                visible.forEach { week ->
                    Text(
                        text = overviewWeekLabel(week),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.05.em,
                        color = LocalJarvisColors.current.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(start = 4.dp),
                    )
                }
            }

            // Seven rows are a week whatever the trip does with them, so the rail never changes
            // shape between trips. On a screen too short to hold them the grid scrolls rather than
            // the cell giving up what it says.
            Column(
                verticalArrangement = Arrangement.spacedBy(CELL_GAP),
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            ) {
                TRAVEL_OVERVIEW_WEEKDAYS.forEachIndexed { row, label ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(CELL_GAP),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = label,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.06.em,
                            color = LocalJarvisColors.current.textTertiary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.width(RAIL_WIDTH),
                        )
                        visible.forEach { week ->
                            val cell = week.cells[row]
                            OverviewCell(
                                cell = cell,
                                onClick = cell.day?.let { { openDate = it.date } },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }

        val open = days.firstOrNull { it.date == openDate }
        if (open != null) {
            TravelOverviewSheet(
                day = open,
                days = days,
                lodging = lodging,
                onOpenDay = {
                    openDate = null
                    onOpenDay(days.indexOfFirst { it.date == open.date })
                },
                onDismiss = { openDate = null },
            )
        }
    }
}

/**
 * The span on screen, the only way to reach the weeks that are not, and — at its head, where the
 * day strip pins the same control — the way back to a single day.
 */
@Composable
private fun OverviewHeading(
    title: String,
    paged: Boolean,
    canGoBack: Boolean,
    canGoForward: Boolean,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onExit: () -> Unit,
    chipDrawnHeightPx: Int,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 4.dp),
    ) {
        OverviewToggleChip(inOverview = true, onClick = onExit, drawnHeightPx = chipDrawnHeightPx)
        Text(
            text = title,
            fontSize = 19.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = (-0.5).sp,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 10.dp),
        )
        if (paged) {
            NavButton(R.drawable.ic_chevron_up, rotation = -90f, enabled = canGoBack, onClick = onBack, label = "Earlier weeks")
            NavButton(R.drawable.ic_chevron_up, rotation = 90f, enabled = canGoForward, onClick = onForward, label = "Later weeks")
        }
    }
}

/**
 * One paging control. The drawn square is under the touch floor, so the target is an unpainted box
 * around it and the ripple is put back on the clipped square by hand.
 *
 * The end of the trip dims the button rather than removing it: a control that disappears at the
 * last page would move the heading beside it on every step.
 *
 * **It sits back rather than fading.** Two earlier attempts read wrong for the same reason: a pale
 * glyph in a fully drawn button, and then the whole button at low alpha, both say *not ready yet*
 * — the look of something still loading. A control filled a shade below the background says there
 * is nothing that way, which is what is actually true at the ends of a trip.
 */
@Composable
private fun NavButton(
    @DrawableRes icon: Int,
    rotation: Float,
    enabled: Boolean,
    onClick: () -> Unit,
    label: String,
) {
    val colors = LocalJarvisColors.current
    val interactions = remember { MutableInteractionSource() }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .clickable(
                interactionSource = interactions,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            )
            .size(MIN_TOUCH_TARGET),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(NAV_BUTTON_SIZE)
                .clip(NAV_BUTTON_SHAPE)
                .background(
                    if (enabled) MaterialTheme.colorScheme.surface else colors.controlInertSurface,
                )
                .border(CELL_BORDER_WIDTH, colors.borderCard, NAV_BUTTON_SHAPE)
                .indication(interactions, ripple()),
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = label,
                tint = if (enabled) colors.textSecondary else colors.textTertiary,
                modifier = Modifier.size(15.dp).rotate(rotation),
            )
        }
    }
}

/**
 * One day of the grid.
 *
 * **A day the trip does not cover keeps its outline and loses its fill**, rather than being drawn
 * as nothing at all: an empty space in a grid of tiles reads as a tile that failed to arrive, not
 * as a day that is not part of the trip. The outline is fainter than a trip day's and there is no
 * touch behind it — the itinerary has no such day at all, so anything more would be this lens
 * claiming something the other one denies.
 */
@Composable
private fun OverviewCell(
    cell: TravelOverviewCell,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    Column(
        modifier = modifier
            .height(CELL_HEIGHT)
            .then(
                if (cell.inTrip) {
                    Modifier
                        .clip(CELL_SHAPE)
                        .background(MaterialTheme.colorScheme.surface)
                        .border(CELL_BORDER_WIDTH, colors.borderCard, CELL_SHAPE)
                } else {
                    Modifier.border(CELL_BORDER_WIDTH, colors.borderDivider, CELL_SHAPE)
                },
            )
            // After the clip, so the ripple is bounded by the cell rather than by its row. The cell
            // is well past the touch floor at 74 dp, so it needs no box around it.
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(start = 8.dp, top = 6.dp, end = 8.dp, bottom = 7.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = cell.date.dayOfMonth.toString(),
                fontSize = 14.sp,
                fontWeight = if (cell.inTrip) FontWeight.Black else FontWeight.SemiBold,
                letterSpacing = (-0.3).sp,
                color = if (cell.inTrip) {
                    MaterialTheme.colorScheme.onBackground
                } else {
                    colors.textTertiary
                },
            )
            val bed = cell.bed
            if (bed != null) {
                // The frame's own bed mark, not a second one: a name on its own read as any other
                // label the cell might carry, where the glyph says which fact it is at a glance.
                Icon(
                    painter = painterResource(R.drawable.ic_travel_cat_lodging),
                    contentDescription = null,
                    tint = when (bed) {
                        is TravelOverviewBed.Booked -> colors.textTertiary
                        TravelOverviewBed.Unbooked -> colors.onWarningSurface
                    },
                    modifier = Modifier.size(BED_GLYPH_SIZE).padding(start = 6.dp),
                )
                Text(
                    text = when (bed) {
                        is TravelOverviewBed.Booked -> bed.name
                        TravelOverviewBed.Unbooked -> "No bed"
                    },
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.1).sp,
                    // The frame says an absent bed in this tone; the two views of one missing
                    // night should not be two different colours.
                    color = when (bed) {
                        is TravelOverviewBed.Booked -> colors.textSecondary
                        TravelOverviewBed.Unbooked -> colors.onWarningSurface
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 3.dp),
                )
            }
        }

        if (cell.tags.isNotEmpty()) {
            // One row, never wrapped. A cell is a fixed height, so a second chip row pushed the
            // count and the stop line past the bottom edge and both were simply clipped away —
            // the count in particular has to be the one thing that cannot be crowded out, since
            // it is what admits the cell is not showing everything.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(top = 3.dp),
            ) {
                cell.tags.forEach { TagChip(it, modifier = Modifier.weight(1f, fill = false)) }
                if (cell.hiddenTags > 0) {
                    // Text, not another chip: it is not a tag, and a chip saying "+3" reads as one.
                    Text(
                        text = "+${cell.hiddenTags}",
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = colors.textTertiary,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
            }
        }

        if (cell.inTrip) {
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = cell.stops,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                color = colors.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * One day tag: the stadium the itinerary's own chips are drawn in, filled with the warm stock the
 * design gives a tag.
 *
 * **The shape is the itinerary's and the fill is not**, which is the point of it. A chip in a grid
 * cell has a fraction of the width the frame's scrolling row has and sits among a day's other
 * facts rather than in a row of its own, so the tint is what separates it from the bed above and
 * the stop count below without spending any width on doing so.
 */
@Composable
private fun TagChip(name: String, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    Text(
        text = name,
        fontSize = 9.5.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = (-0.1).sp,
        color = colors.travelTagInk,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clip(TAG_SHAPE)
            .background(colors.travelTagSurface)
            .border(CELL_BORDER_WIDTH, colors.travelTagBorder, TAG_SHAPE)
            .padding(horizontal = 7.dp, vertical = 2.dp),
    )
}
