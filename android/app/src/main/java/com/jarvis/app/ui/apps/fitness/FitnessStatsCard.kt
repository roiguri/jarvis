package com.jarvis.app.ui.apps.fitness

import androidx.compose.foundation.background
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.sp
import com.jarvis.app.R
import com.jarvis.app.data.apps.FitnessDashboardDto
import com.jarvis.app.data.apps.FitnessPlanDto
import com.jarvis.app.ui.theme.LocalJarvisColors

private val CARD_SHAPE = RoundedCornerShape(20.dp)
private val SQUARE = 10.dp
private val SQUARE_GAP = 2.5.dp
private val SQUARE_RADIUS = 2.5.dp

/** The flame reads as a flame at this size; smaller and the path collapses into a wedge. */
private val FLAME_SIZE = 11.dp

private val FOOTER_SIZE = 9.5.sp
private val GRID_FOOTER_GAP = 7.dp

/** Roughly one line of [FOOTER_SIZE] — what the caption under the grid occupies. */
private val FOOTER_LINE = 13.dp

/** Half the space between two plan rows — each contributes one of these. */
private val ROW_GAP = 5.dp

/**
 * Balances the footer, and exists so the **grid** ends up centred rather than the column holding
 * it. Centring the column puts the squares high by exactly the footer's own height, because that
 * height is all below them — and the squares are what the eye centres on, not the caption under
 * them. Mirroring the footer above the grid makes the two cancel.
 */
private val FOOTER_BALANCE = GRID_FOOTER_GAP + FOOTER_LINE

private val TRACK_WIDTH = 2.5.dp
private val TRACK_INSET = 2.dp

/** Below this the thumb stops reading as a thumb and becomes a dot. */
private val TRACK_MIN_THUMB = 14.dp

/** Clearance between the track and the first thing in a row, so neither sits on the other. */
private val TRACK_GUTTER = 7.dp

/** With no chart to measure against, the rows still need a bound to scroll within. */
private val PLAN_LIST_FALLBACK = 94.dp

/**
 * How training is going: a year of every session on the left, and each plan's own standing on the
 * right.
 *
 * **The grid is all training and the rows keep the plans apart, and that split is the whole design.**
 * The strip answers *how much did I train* — one question over everything, and the agent counts it
 * directly with no filter by plan or plan status. *Which plan is behind* is a different question,
 * answered by the target and streak on that plan's own row inches away.
 *
 * **The client used to sum the per-plan series and that was structurally wrong**, not merely
 * approximate: a session on a stopped plan, or one never attached to a plan, appears in no plan's
 * array at all, so no amount of summing could reach it.
 */
@Composable
fun FitnessStatsCard(dashboard: FitnessDashboardDto, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    val plans = dashboard.plans
    val grid = buildYearGrid(dashboard.marks)
    // Every column is padded to the same length by `buildYearGrid`, so any one of them gives the
    // row count — and the card's whole height follows from the chart, not from how many plans
    // happen to exist.
    val gridRows = grid.firstOrNull()?.weeks?.size ?: 0
    // The whole left block, not just the squares: the balance spacer above the grid mirrors the
    // gap and caption below it, so the block is the grid plus twice that. The rows span this
    // rather than the squares alone — the chart still decides the card's height, but the list is
    // not made shorter than the container it sits in.
    val chartHeight = if (gridRows > 0) {
        SQUARE * gridRows + SQUARE_GAP * (gridRows - 1) + FOOTER_BALANCE * 2
    } else {
        PLAN_LIST_FALLBACK
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(CARD_SHAPE)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, colors.borderCard, CARD_SHAPE)
            .padding(start = 15.dp, end = 15.dp, top = 13.dp, bottom = 12.dp),
        // Centred, not top-aligned: the card is now as tall as its plan list, so a short list
        // beside a fixed-height grid would otherwise leave the grid pinned high with the gap all
        // below it. Neither side is the one the other should hang from.
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (grid.isNotEmpty()) {
            // **Sized to the grid, not to the card.** The footer below fills its parent's width,
            // and without an intrinsic width this Column is measured against the whole card — so
            // the footer claims all of it and the weighted plan list beside it collapses to
            // nothing. `IntrinsicSize.Min` pins the Column to its widest child, which is the grid.
            Column(modifier = Modifier.width(IntrinsicSize.Min)) {
                Spacer(Modifier.height(FOOTER_BALANCE))
                YearGrid(grid)
                Spacer(Modifier.height(GRID_FOOTER_GAP))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    FooterText(monthYearLabel(dashboard.marks.firstOrNull()?.weekStart))
                    Spacer(Modifier.width(10.dp))
                    FooterText("${dashboard.totalYear} / YR")
                }
            }
            Spacer(Modifier.width(13.dp))
        }
        PlanList(plans = plans, height = chartHeight, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun YearGrid(months: List<FitnessGridMonth>) {
    val colors = LocalJarvisColors.current
    val ramp = listOf(
        colors.chipBackground,
        colors.fitnessGridLevel1,
        colors.fitnessGridLevel2,
        colors.fitnessGridLevel3,
        colors.fitnessGridLevel4,
    )

    Row(horizontalArrangement = Arrangement.spacedBy(SQUARE_GAP)) {
        months.forEach { month ->
            Column(verticalArrangement = Arrangement.spacedBy(SQUARE_GAP)) {
                month.weeks.forEach { week ->
                    if (week.spacer) {
                        // Holds the column's height so short months line up with long ones.
                        Spacer(Modifier.size(SQUARE))
                    } else {
                        Box(
                            modifier = Modifier
                                .size(SQUARE)
                                .clip(RoundedCornerShape(SQUARE_RADIUS))
                                .background(ramp.getOrElse(week.level) { ramp.first() })
                                .clearAndSetSemantics {
                                    contentDescription = week.description
                                },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FooterText(text: String) {
    if (text.isEmpty()) return
    Text(
        text = text,
        fontSize = FOOTER_SIZE,
        fontWeight = FontWeight.ExtraBold,
        color = LocalJarvisColors.current.textQuaternary,
    )
}

/**
 * Every plan, inside the height the chart sets, scrolling if there are more than fit.
 *
 * **The height is the chart block's, computed from it rather than guessed.** A dp constant was
 * carried here before and was a guess about the chart dressed as a layout rule; deriving it means
 * the two sides cannot drift when the square size or the month bucketing changes. It spans the
 * whole block rather than the squares alone, so the rows use the container they are in.
 *
 * **It refuses to chain its scroll to the page, and that is the whole reason this is usable.** A
 * vertical scroller inside the page's own vertical scroller hands the gesture upward the moment it
 * bottoms out, so a flick that starts on the plans finishes by moving the whole screen. The
 * connection below swallows whatever this list could not use, drag and fling alike, so the page
 * stays still while a finger is inside the card.
 */
@Composable
private fun PlanList(plans: List<FitnessPlanDto>, height: Dp, modifier: Modifier = Modifier) {
    val scrollState = rememberScrollState()
    val stayHere = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset = available

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
                available
        }
    }

    Box(
        modifier = modifier
            .height(height)
            // No inset of its own: `PlanRow` already carries vertical padding, so an extra gap
            // here stacked on top of it and pushed the first row visibly below the chart.
            .nestedScroll(stayHere),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                // Leaves the track its own lane. Without it the rows run under the thumb, which
                // is what put it on top of the counts when it lived on the other edge.
                .padding(start = TRACK_WIDTH + TRACK_GUTTER)
                .verticalScroll(scrollState),
        ) {
            plans.forEachIndexed { index, plan ->
                if (index > 0) {
                    HorizontalDivider(color = LocalJarvisColors.current.borderHairline)
                }
                PlanRow(plan, isFirst = index == 0)
            }
        }
        // **A scrollbar rather than a fade, and the fade is gone rather than kept alongside.** A
        // gradient could only ever say "something continues", and it said it by washing out the
        // clipped row — the one cue that already read as more-below. The track says how much more
        // there is, which is the thing neither the fade nor a cut row can express.
        if (scrollState.maxValue > 0) {
            ScrollTrack(
                scrollState = scrollState,
                // **On the inner edge, not the outer one.** A row ends with its count — `4/4` —
                // so a track on the right sat on the one part of the row that is never truncated
                // and always read. The left edge is the row's own quiet side, and it puts the
                // thumb next to the chart the list is measured against.
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .fillMaxHeight(),
            )
        }
    }
}

/**
 * The plan list's own scrollbar: a track the height of the viewport, with a thumb whose length is
 * the visible fraction of the content and whose position is how far through it you are.
 *
 * Drawn only while there is something to scroll, so a list that fits shows nothing at all.
 */
@Composable
private fun ScrollTrack(scrollState: ScrollState, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current

    Box(
        modifier = modifier
            .width(TRACK_WIDTH)
            .padding(vertical = TRACK_INSET),
    ) {
        BoxWithConstraints {
            val viewport = maxHeight
            // `maxValue` is the scrollable distance, so viewport + maxValue is the whole content.
            // The thumb is the visible share of it, floored so it never shrinks to a dot on a very
            // long list.
            val content = with(LocalDensity.current) { viewport + scrollState.maxValue.toDp() }
            val thumb = (viewport * (viewport / content)).coerceAtLeast(TRACK_MIN_THUMB)
            val travel = viewport - thumb
            val progress = scrollState.value.toFloat() / scrollState.maxValue.toFloat()

            Box(
                modifier = Modifier
                    .offset(y = travel * progress.coerceIn(0f, 1f))
                    .width(TRACK_WIDTH)
                    .height(thumb)
                    .clip(RoundedCornerShape(50))
                    .background(colors.textQuaternary),
            )
        }
    }
}

@Composable
private fun PlanRow(plan: FitnessPlanDto, isFirst: Boolean) {
    val colors = LocalJarvisColors.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            // The first row loses its top padding so it starts level with the chart. The rest
            // keep theirs, because that padding is also the space *between* rows — compressing
            // every row to move one of them would thin the whole list.
            .padding(top = if (isFirst) 0.dp else ROW_GAP, bottom = ROW_GAP),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // A plan with no weekly target has nothing to be behind on and no streak to hold, so
        // both are absent rather than drawn as zero.
        if (plan.streakWeeks != null) {
            // **A streak of zero is dimmed, not hidden.** Removing the badge would shift the
            // name left the week a streak breaks and back again when it restarts, so a row
            // would move for a reason that has nothing to do with reading it. Greyed, the slot
            // holds and the flame stops claiming a run that is not happening.
            val live = plan.streakWeeks > 0
            StreakFlame(lit = live)
            Spacer(Modifier.width(3.dp))
            Text(
                text = if (plan.streakWeeks == 1) "1w" else "${plan.streakWeeks}w",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Black,
                color = if (live) colors.fitnessStreak else colors.textTertiary,
            )
            Spacer(Modifier.width(7.dp))
        }
        Text(
            text = plan.name,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.ExtraBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (plan.weeklyTargetCount != null) {
            Spacer(Modifier.width(7.dp))
            Text(
                text = "${plan.thisWeekDone}/${plan.weeklyTargetCount}",
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold,
                // Met and unmet are the whole point of the number, so they are not the same colour.
                color = if (plan.thisWeekDone >= plan.weeklyTargetCount) {
                    colors.fitnessGridLevel4
                } else {
                    colors.textSecondary
                },
            )
        }
    }
}

/**
 * The streak glyph — the design's own flame path, not an approximation of it. A rounded box was
 * tried first and read as a blob at this size.
 *
 * [lit] is the difference between a run in progress and none: unlit it takes the same neutral the
 * rest of the row's quiet text uses, so it reads as a slot waiting to be filled rather than as a
 * warm signal about training that has not happened.
 */
@Composable
private fun StreakFlame(lit: Boolean) {
    val colors = LocalJarvisColors.current
    Icon(
        painter = painterResource(R.drawable.ic_fitness_streak),
        contentDescription = null,
        tint = if (lit) colors.fitnessStreak else colors.textQuaternary,
        modifier = Modifier.size(FLAME_SIZE),
    )
}
