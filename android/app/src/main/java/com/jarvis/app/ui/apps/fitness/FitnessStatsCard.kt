package com.jarvis.app.ui.apps.fitness

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.data.apps.FitnessPlanDto
import com.jarvis.app.ui.theme.LocalJarvisColors

private val CARD_SHAPE = RoundedCornerShape(20.dp)
private val SQUARE = 13.dp
private val SQUARE_GAP = 2.5.dp
private val SQUARE_RADIUS = 2.5.dp

/**
 * The plan list is a fixed height whether it scrolls or not, so the card does not change size
 * with how many plans exist. A card that grows with its content would move everything below it
 * on every load, and the grid beside it is a fixed twelve columns regardless.
 */
private val PLAN_LIST_HEIGHT = 94.dp
private val FADE_HEIGHT = 18.dp

/** Above this the list scrolls and wears the fade; at or below it, it simply fits. */
private const val PLANS_WITHOUT_SCROLL = 3

/**
 * The one card that answers "how is training going" — a year of marks on the left, this week
 * against each plan's target on the right.
 */
@Composable
fun FitnessStatsCard(
    plans: List<FitnessPlanDto>,
    weeksStart: String?,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val scheme = MaterialTheme.colorScheme

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(CARD_SHAPE)
            .background(scheme.surface)
            .border(1.dp, colors.borderCard, CARD_SHAPE)
            .padding(start = 15.dp, end = 15.dp, top = 13.dp, bottom = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column {
            YearGrid(plans = plans, weeksStart = weeksStart)
            Spacer(Modifier.height(7.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                GridFooterText(yearStartLabel(weeksStart))
                GridFooterText("${yearTotal(plans)} / YR")
            }
        }
        Spacer(Modifier.width(13.dp))
        PlanList(plans = plans, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun YearGrid(plans: List<FitnessPlanDto>, weeksStart: String?) {
    val colors = LocalJarvisColors.current
    val ramp = listOf(
        colors.chipBackground,
        colors.fitnessGridLevel1,
        colors.fitnessGridLevel2,
        colors.fitnessGridLevel3,
        colors.fitnessGridLevel4,
    )

    Row(horizontalArrangement = Arrangement.spacedBy(SQUARE_GAP)) {
        buildYearGrid(plans, weeksStart).forEach { month ->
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
private fun GridFooterText(text: String) {
    Text(
        text = text,
        fontSize = 9.5.sp,
        fontWeight = FontWeight.ExtraBold,
        color = LocalJarvisColors.current.textQuaternary,
    )
}

@Composable
private fun PlanList(plans: List<FitnessPlanDto>, modifier: Modifier = Modifier) {
    val scrolls = plans.size > PLANS_WITHOUT_SCROLL

    Box(modifier = modifier.height(PLAN_LIST_HEIGHT)) {
        Column(
            modifier = if (scrolls) {
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            } else {
                Modifier.fillMaxSize()
            },
        ) {
            plans.forEachIndexed { index, plan ->
                if (index > 0) {
                    HorizontalDivider(color = LocalJarvisColors.current.borderHairline)
                }
                PlanRow(plan)
            }
        }
        if (scrolls) {
            // Says the list continues past the card's edge. Without it a row clipped mid-height
            // reads as a rendering fault rather than as more to scroll to.
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(FADE_HEIGHT)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, MaterialTheme.colorScheme.surface),
                        ),
                    ),
            )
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
        StreakFlame()
        Spacer(Modifier.width(3.dp))
        Text(
            text = "${plan.streak}d",
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Black,
            color = colors.fitnessStreak,
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = plan.short,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.ExtraBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = "${plan.done}/${plan.target}",
            fontSize = 12.sp,
            fontWeight = FontWeight.ExtraBold,
            // Met and unmet are the whole point of the number, so they are not the same colour.
            color = if (plan.done >= plan.target) {
                colors.fitnessGridLevel4
            } else {
                colors.textSecondary
            },
        )
    }
}

/**
 * The streak glyph. Drawn rather than an icon resource because it is one shape used once, and
 * a vector asset for it would be a file to find before you could read this row.
 */
@Composable
private fun StreakFlame() {
    Box(
        modifier = Modifier
            .size(9.dp)
            .clip(RoundedCornerShape(topStart = 9.dp, topEnd = 3.dp, bottomStart = 9.dp, bottomEnd = 9.dp))
            .background(LocalJarvisColors.current.fitnessStreak),
    )
}
