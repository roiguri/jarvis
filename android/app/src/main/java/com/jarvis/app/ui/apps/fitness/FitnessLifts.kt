package com.jarvis.app.ui.apps.fitness

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.data.apps.FitnessLiftDto
import com.jarvis.app.data.apps.FitnessLiftEntryDto
import com.jarvis.app.ui.theme.LocalJarvisColors

private val CARD_SHAPE = RoundedCornerShape(18.dp)
private val PB_SHAPE = RoundedCornerShape(5.dp)

/** The date column's width, so loads line up down the card rather than stepping with the date. */
private val DATE_COLUMN = 52.dp

/**
 * Narrows the lift list by exercise name.
 *
 * **Substring, case-insensitive, and nothing cleverer.** A fuzzy match would let "squat" pull
 * up "Snatch" on a shared letter run, and on a list this size the exact thing you typed is
 * always visible — there is nothing for fuzziness to rescue.
 */
fun filterLifts(lifts: List<FitnessLiftDto>, query: String): List<FitnessLiftDto> {
    val needle = query.trim()
    if (needle.isEmpty()) return lifts
    return lifts.filter { it.name.contains(needle, ignoreCase = true) }
}

/** One exercise and every set logged against it, newest first as the payload ordered them. */
@Composable
fun FitnessLiftCard(lift: FitnessLiftDto, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(CARD_SHAPE)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, colors.borderCard, CARD_SHAPE)
            .padding(start = 15.dp, end = 15.dp, top = 13.dp, bottom = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = lift.name,
                fontSize = 15.sp,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = entryCountLabel(lift.entries.size),
                fontSize = 11.5.sp,
                color = colors.textTertiary,
            )
        }
        Spacer(Modifier.width(4.dp))
        lift.entries.forEachIndexed { index, entry ->
            if (index > 0) HorizontalDivider(color = colors.borderHairline)
            LiftEntryRow(entry)
        }
    }
}

private fun entryCountLabel(count: Int): String =
    if (count == 1) "1 entry" else "$count entries"

@Composable
private fun LiftEntryRow(entry: FitnessLiftEntryDto) {
    val colors = LocalJarvisColors.current

    Column(modifier = Modifier.padding(vertical = 9.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = shortDateText(entry.date),
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                color = colors.textTertiary,
                modifier = Modifier.width(DATE_COLUMN),
            )
            Spacer(Modifier.width(9.dp))
            Text(
                text = entry.load,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.width(9.dp))
            Text(
                text = entry.reps,
                fontSize = 12.5.sp,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (entry.pr) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "PB",
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 0.8.sp,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(PB_SHAPE)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        if (!entry.note.isNullOrBlank()) {
            Text(
                text = entry.note,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = colors.textSecondary,
                // Indented to the load column, so the note reads as belonging to this set
                // rather than to the card.
                modifier = Modifier.padding(start = DATE_COLUMN + 9.dp, top = 3.dp),
            )
        }
    }
}
