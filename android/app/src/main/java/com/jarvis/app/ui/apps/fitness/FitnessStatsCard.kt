package com.jarvis.app.ui.apps.fitness

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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

/**
 * Balances the footer, and exists so the **grid** ends up centred rather than the column holding
 * it. Centring the column puts the squares high by exactly the footer's own height, because that
 * height is all below them — and the squares are what the eye centres on, not the caption under
 * them. Mirroring the footer above the grid makes the two cancel.
 */
private val FOOTER_BALANCE = GRID_FOOTER_GAP + 13.dp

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
        PlanList(plans = plans, modifier = Modifier.weight(1f))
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
 * **Every plan, at whatever height that takes — this list does not scroll.**
 *
 * It used to: a fixed-height box with its own `verticalScroll` and a fade at the bottom. Inside a
 * `LazyColumn` that is a vertical scroller nested in a vertical scroller, and the two fight. The
 * inner one hands the gesture to the page the moment it bottoms out, so a flick that starts on the
 * plans finishes by moving the whole screen, and which one a given drag reaches is a coin toss.
 * Tuning the chaining only makes that less bad.
 *
 * So the card grows instead and the page scrolls, which is the one scroll surface there was ever a
 * reason to have. The cost is a card whose height varies with how many plans exist — real, and far
 * cheaper than a gesture that cannot be relied on.
 */
@Composable
private fun PlanList(plans: List<FitnessPlanDto>, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        plans.forEachIndexed { index, plan ->
            if (index > 0) {
                HorizontalDivider(color = LocalJarvisColors.current.borderHairline)
            }
            PlanRow(plan)
        }
    }
}

@Composable
private fun PlanRow(plan: FitnessPlanDto) {
    val colors = LocalJarvisColors.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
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
