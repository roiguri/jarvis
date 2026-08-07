package com.jarvis.app.ui.apps.fitness

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.data.apps.FitnessPlanDto
import com.jarvis.app.ui.theme.LocalJarvisColors

private val CARD_SHAPE = RoundedCornerShape(20.dp)
private val SQUARE = 11.dp
private val SQUARE_GAP = 2.5.dp
private val SQUARE_RADIUS = 2.5.dp

/**
 * One plan: how this week is going, how long the streak has run, and the year behind it.
 *
 * **A card per plan rather than one card over all of them.** The marks are plan-scoped agent-side
 * and blending them was rejected there — two plans answer different questions, and a combined
 * strip hides which one is behind. The design mock draws a single grid because its fixture had
 * two plans and it chose to sum them; the payload's shape is what settles it.
 */
@Composable
fun FitnessPlanCard(plan: FitnessPlanDto, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    val grid = buildYearGrid(plan.marks)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(CARD_SHAPE)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, colors.borderCard, CARD_SHAPE)
            .padding(start = 15.dp, end = 15.dp, top = 13.dp, bottom = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = plan.name,
                fontSize = 15.sp,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            // A plan with no weekly target has nothing to be behind on and no streak to hold,
            // so both are absent rather than drawn as zero.
            if (plan.weeklyTargetCount != null) {
                Spacer(Modifier.width(9.dp))
                StreakBadge(plan.streakWeeks)
                Spacer(Modifier.width(9.dp))
                Text(
                    text = "${plan.thisWeekDone}/${plan.weeklyTargetCount}",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (plan.thisWeekDone >= plan.weeklyTargetCount) {
                        colors.fitnessGridLevel4
                    } else {
                        colors.textSecondary
                    },
                )
            }
        }

        if (grid.isNotEmpty()) {
            Spacer(Modifier.height(11.dp))
            YearGrid(grid)
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                FooterText(monthYearLabel(plan.marks.firstOrNull()?.weekStart))
                FooterText("${plan.totalYear} / YR")
            }
        }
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

    // A year of real months is thirteen columns rather than twelve, and a narrow phone in
    // landscape can still run out of room — so it scrolls rather than compressing the squares
    // to a size that stops reading as a grid.
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(SQUARE_GAP),
    ) {
        months.forEach { month ->
            Column(
                verticalArrangement = Arrangement.spacedBy(SQUARE_GAP),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                month.weeks.forEach { week ->
                    if (week.spacer) {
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
                Spacer(Modifier.height(3.dp))
                Text(
                    text = month.initial,
                    fontSize = 8.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = colors.textQuaternary,
                )
            }
        }
    }
}

/**
 * Weeks, not days — the agent counts a streak in whole weeks that met the target, and labelling
 * it `43d` when it means 43 weeks would be wrong by a factor of seven.
 */
@Composable
private fun StreakBadge(streakWeeks: Int?) {
    if (streakWeeks == null) return
    val colors = LocalJarvisColors.current

    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(
                    RoundedCornerShape(
                        topStart = 8.dp,
                        topEnd = 3.dp,
                        bottomStart = 8.dp,
                        bottomEnd = 8.dp,
                    ),
                )
                .background(colors.fitnessStreak),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = if (streakWeeks == 1) "1 wk" else "$streakWeeks wks",
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Black,
            color = colors.fitnessStreak,
        )
    }
}

@Composable
private fun FooterText(text: String) {
    if (text.isEmpty()) return
    Text(
        text = text,
        fontSize = 9.5.sp,
        fontWeight = FontWeight.ExtraBold,
        color = LocalJarvisColors.current.textQuaternary,
    )
}
