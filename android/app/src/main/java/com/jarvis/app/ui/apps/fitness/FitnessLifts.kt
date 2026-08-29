package com.jarvis.app.ui.apps.fitness

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.data.apps.FitnessExerciseDto
import com.jarvis.app.data.apps.FitnessLogEntryDto
import com.jarvis.app.ui.components.WaitingGlyph
import com.jarvis.app.ui.theme.LocalJarvisColors

private val CARD_SHAPE = RoundedCornerShape(18.dp)
private val PB_SHAPE = RoundedCornerShape(5.dp)

/** The date column's width, so loads line up down the card rather than stepping with the date. */
private val DATE_COLUMN = 52.dp

/**
 * Narrows the browse list by exercise name.
 *
 * **Substring, case-insensitive, and client-side.** The agent has no search entry — `exercises`
 * returns every name — so this filters what is already in hand rather than costing a round trip
 * per keystroke. Substring rather than fuzzy for the same reason as anywhere else: on a list this
 * size the thing you typed is always visible, so there is nothing for fuzziness to rescue.
 */
fun filterExercises(
    exercises: List<FitnessExerciseDto>,
    query: String,
): List<FitnessExerciseDto> {
    val needle = query.trim()
    if (needle.isEmpty()) return exercises
    return exercises.filter { it.exerciseName.contains(needle, ignoreCase = true) }
}

/**
 * One exercise in the browse list, and its history once opened.
 *
 * **Opening is disclosure in place, not navigation.** The log is a second query, so it cannot be
 * drawn until it arrives — but it belongs to the row that asked for it, and pushing a screen for
 * it would need the detail sheet this bin does not have.
 */
@Composable
fun FitnessExerciseCard(
    exercise: FitnessExerciseDto,
    open: Boolean,
    log: FitnessLogState,
    onToggle: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(CARD_SHAPE)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, colors.borderCard, CARD_SHAPE)
            .animateContentSize(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = ripple(),
                    role = Role.Button,
                    onClick = onToggle,
                )
                // The row is the target and it already clears 48dp on its own, so nothing here
                // needs an invisible box around a smaller shape.
                .heightIn(min = 48.dp)
                .padding(horizontal = 15.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = exercise.exerciseName,
                fontSize = 15.sp,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(10.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = entryCountLabel(exercise.logCount),
                    fontSize = 11.5.sp,
                    color = colors.textTertiary,
                )
                // The agent sorts this list newest-used-first. Without saying when, that
                // ordering reads as arbitrary — and "am I still doing this" is most of what
                // the list is scanned for.
                val last = lastLoggedText(exercise.lastLoggedAt)
                if (last.isNotEmpty()) {
                    Text(
                        text = last,
                        fontSize = 11.sp,
                        color = colors.textQuaternary,
                    )
                }
            }
        }

        if (open) {
            HorizontalDivider(color = colors.borderHairline)
            when {
                log.loading -> WaitingGlyph(
                    modifier = Modifier.padding(vertical = 22.dp),
                )

                log.error != null -> Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 15.dp, vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = log.error,
                        fontSize = 13.sp,
                        color = colors.textSecondary,
                    )
                    TextButton(onClick = onRetry) {
                        Text("Try again", fontWeight = FontWeight.ExtraBold)
                    }
                }

                log.entries.isEmpty() -> Text(
                    text = "Nothing logged for this exercise.",
                    fontSize = 13.sp,
                    color = colors.textTertiary,
                    modifier = Modifier.padding(horizontal = 15.dp, vertical = 16.dp),
                )

                else -> LogEntries(log.entries)
            }
        }
    }
}

@Composable
private fun LogEntries(entries: List<FitnessLogEntryDto>) {
    val best = personalBest(entries)

    Column(modifier = Modifier.padding(horizontal = 15.dp, vertical = 2.dp)) {
        entries.forEachIndexed { index, entry ->
            if (index > 0) HorizontalDivider(color = LocalJarvisColors.current.borderHairline)
            LogEntryRow(entry = entry, isBest = best != null && entry.weight == best)
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun LogEntryRow(entry: FitnessLogEntryDto, isBest: Boolean) {
    val colors = LocalJarvisColors.current
    val load = loadText(entry)
    val setsReps = setsRepsText(entry)

    Column(modifier = Modifier.padding(vertical = 9.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = shortDateText(entry.loggedAt),
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                color = colors.textTertiary,
                modifier = Modifier.width(DATE_COLUMN),
            )
            Spacer(Modifier.width(9.dp))
            if (load.isNotEmpty()) {
                Text(
                    text = load,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.width(9.dp))
            }
            Text(
                text = setsReps,
                fontSize = 12.5.sp,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (isBest) {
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
        if (!entry.notes.isNullOrBlank()) {
            Text(
                text = entry.notes,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = colors.textSecondary,
                // Indented to the load column, so a note reads as belonging to its set rather
                // than to the card.
                modifier = Modifier.padding(start = DATE_COLUMN + 9.dp, top = 3.dp),
            )
        }
    }
}
