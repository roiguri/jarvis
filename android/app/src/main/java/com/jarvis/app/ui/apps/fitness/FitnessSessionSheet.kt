package com.jarvis.app.ui.apps.fitness

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.data.apps.FitnessCardioDto
import com.jarvis.app.data.apps.FitnessExerciseSetDto
import com.jarvis.app.data.apps.FitnessSessionDetailDto
import com.jarvis.app.ui.components.ActionToastHost
import com.jarvis.app.ui.components.ActionToastState
import com.jarvis.app.ui.components.BottomDrawer
import com.jarvis.app.ui.components.WaitingGlyph
import com.jarvis.app.ui.theme.LocalJarvisColors

private val BLOCK_SHAPE = RoundedCornerShape(16.dp)

/**
 * What one session's sheet is showing, or why it is not.
 *
 * [workoutId] is held here rather than read back off [detail], because the case that needs it is
 * exactly the case where [detail] is null: a first load that failed still has to know what to
 * retry.
 */
data class FitnessDetailState(
    val workoutId: Int,
    val detail: FitnessSessionDetailDto? = null,
    val heading: String = "",
    val subheading: String = "",
    val loading: Boolean = false,
    val error: String? = null,
)

/**
 * One session in full, in **travel's** drawer rather than a second one of fitness's own.
 *
 * **The heading comes from the row that opened it, not from the answer.** A sheet whose title
 * arrives with the payload is blank while it loads and then jumps, and the date and kind are
 * already known at the moment of the tap — so the drawer names the session immediately and only
 * its body waits.
 *
 * **There is one response shape for a class that happened and one that has not.** Nothing here
 * branches on "upcoming": a session with no result, no notes, no sets and no cardio simply has
 * only its posted workout to draw, which is exactly how *nothing logged yet* differs from
 * *logged, nothing recorded*.
 */
@Composable
fun FitnessSessionSheet(
    state: FitnessDetailState,
    planName: String?,
    source: String?,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    toast: ActionToastState? = null,
) {
    // **The answer wins once it arrives.** The row's copy is what opens the sheet without a
    // blank frame, but it can be stale — a class resolves from `scheduled` to `completed` on the
    // agent's own schedule, and a sheet that kept insisting on the list's version would be
    // stating something it had just been told was no longer true.
    val subtitle = state.detail
        ?.let { sessionSubheading(it.sessionType, it.status) }
        ?.takeIf { it.isNotBlank() }
        ?: state.subheading.takeIf { it.isNotBlank() }

    BottomDrawer(
        title = state.detail?.let { sessionHeading(it.scheduledTime) } ?: state.heading,
        subtitle = subtitle,
        onDismiss = onDismiss,
    ) {
        // The drawer opens its own window above the page, so a toast on the page sits behind its
        // scrim; hosting it here ensures refresh notices remain visible while the sheet is open.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false),
        ) {
            when {
                state.loading && state.detail == null ->
                    WaitingGlyph(modifier = Modifier.padding(vertical = 40.dp))

                state.error != null && state.detail == null -> Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = state.error,
                        fontSize = 14.sp,
                        color = LocalJarvisColors.current.textSecondary,
                    )
                    TextButton(onClick = onRetry) {
                        Text("Try again", fontWeight = FontWeight.ExtraBold)
                    }
                }

                state.detail != null -> SessionBody(state.detail, planName, source)
            }
            if (toast != null) {
                ActionToastHost(
                    state = toast,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun SessionBody(
    detail: FitnessSessionDetailDto,
    planName: String?,
    source: String?,
) {
    val colors = LocalJarvisColors.current
    val nothingLogged = detail.wodResult.isNullOrBlank() &&
        detail.notes.isNullOrBlank() &&
        detail.exerciseLogs.isEmpty() &&
        detail.cardio == null

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp)
            .padding(bottom = 22.dp),
    ) {
        // Which plan this counted toward, and where it came from. `planName` is null for a
        // session belonging to a plan that is no longer active — the dashboard carries active
        // plans only — and that is drawn as absence rather than guessed at.
        val provenance = listOfNotNull(planName, sourceText(source).takeIf { it.isNotEmpty() })
        if (provenance.isNotEmpty()) {
            Text(
                text = provenance.joinToString(" · "),
                fontSize = 12.5.sp,
                color = colors.textTertiary,
                modifier = Modifier.padding(top = 12.dp),
            )
        }

        if (!detail.wodResult.isNullOrBlank()) {
            Block(label = "Result") {
                Text(
                    text = detail.wodResult,
                    fontSize = 20.sp,
                    lineHeight = 26.sp,
                    fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        detail.cardio?.let { CardioGrid(it) }

        if (!detail.notes.isNullOrBlank()) {
            Block(label = "Notes") {
                Text(
                    text = detail.notes,
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                    color = colors.textSecondary,
                )
            }
        }

        // `cardio.notes` is the run's own note and `workouts.notes` is the session's. They are
        // separate columns, both can be set, and folding them together loses one.
        if (!detail.cardio?.notes.isNullOrBlank()) {
            Block(label = "On the run") {
                Text(
                    text = detail.cardio?.notes.orEmpty(),
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                    color = colors.textSecondary,
                )
            }
        }

        if (detail.exerciseLogs.isNotEmpty()) {
            Block(label = "Exercise log") {
                detail.exerciseLogs.forEachIndexed { index, set ->
                    if (index > 0) Spacer(Modifier.height(11.dp))
                    ExerciseSet(set)
                }
            }
        }

        detail.cardio?.let { PainRow(it) }

        if (!detail.description.isNullOrBlank()) {
            Block(label = if (nothingLogged) "Workout of the day" else "The workout") {
                Text(
                    text = detail.description,
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp,
                    fontFamily = FontFamily.Monospace,
                    color = colors.textSecondary,
                )
            }
        }

        // A class that has not happened has only its posted workout, and one that has not even
        // been posted has nothing at all — which is a real state rather than a failed load.
        if (nothingLogged && detail.description.isNullOrBlank()) {
            Text(
                text = "Nothing logged for this session yet.",
                fontSize = 14.sp,
                color = colors.textTertiary,
                modifier = Modifier.padding(vertical = 24.dp),
            )
        }
    }
}

@Composable
private fun Block(label: String, content: @Composable ColumnScope.() -> Unit) {
    val colors = LocalJarvisColors.current
    Column(modifier = Modifier.padding(top = 14.dp)) {
        Text(
            text = label.uppercase(),
            fontSize = 11.5.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.8.sp,
            color = colors.textTertiary,
            modifier = Modifier.padding(start = 2.dp, bottom = 7.dp),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(BLOCK_SHAPE)
                .background(MaterialTheme.colorScheme.background)
                .border(1.dp, colors.borderCard, BLOCK_SHAPE)
                .padding(horizontal = 15.dp, vertical = 13.dp),
            content = content,
        )
    }
}

@Composable
private fun CardioGrid(cardio: FitnessCardioDto) {
    // Only what was actually measured. A run logged from memory has a duration and nothing else,
    // and four tiles with three of them blank would read as a failure to load.
    val tiles = buildList {
        cardio.distanceKm?.let { add("Distance" to "${trimNumber(it)} km") }
        cardio.durationMin?.let { add("Duration" to "${trimNumber(it)} min") }
        paceText(cardio.avgPaceSec).takeIf { it.isNotEmpty() }?.let { add("Avg pace" to it) }
        cardio.avgHr?.let { add("Avg HR" to "$it bpm") }
    }
    if (tiles.isEmpty()) return

    Column(modifier = Modifier.padding(top = 14.dp)) {
        Text(
            text = "CARDIO",
            fontSize = 11.5.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.8.sp,
            color = LocalJarvisColors.current.textTertiary,
            modifier = Modifier.padding(start = 2.dp, bottom = 7.dp),
        )
        tiles.chunked(2).forEach { row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.forEach { (label, value) -> CardioTile(label, value, Modifier.weight(1f)) }
                // Keeps a lone tile at half width rather than letting it span the row, so the
                // grid stays a grid when an odd number of measurements exist.
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun CardioTile(label: String, value: String, modifier: Modifier) {
    val colors = LocalJarvisColors.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.background)
            .border(1.dp, colors.borderCard, RoundedCornerShape(14.dp))
            .padding(horizontal = 13.dp, vertical = 10.dp),
    ) {
        Text(
            text = label.uppercase(),
            fontSize = 11.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.5.sp,
            color = colors.textTertiary,
        )
        Text(
            text = value,
            fontSize = 17.sp,
            fontWeight = FontWeight.Black,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(top = 3.dp),
        )
    }
}

@Composable
private fun PainRow(cardio: FitnessCardioDto) {
    val label = painText(cardio.painLevel)
    if (label.isEmpty()) return
    val colors = LocalJarvisColors.current
    val dot = when (cardio.painLevel) {
        0 -> colors.success
        1 -> colors.textSecondary
        2 -> colors.warning
        else -> MaterialTheme.colorScheme.error
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 14.dp)
            .clip(BLOCK_SHAPE)
            .background(MaterialTheme.colorScheme.background)
            .border(1.dp, colors.borderCard, BLOCK_SHAPE)
            .padding(horizontal = 15.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(9.dp))
        Text(
            text = label,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Bold,
            color = colors.textSecondary,
        )
        if (cardio.prehabDone == 1) {
            Spacer(Modifier.weight(1f))
            Text(
                // What the prehab was, when it was recorded — the flag alone says it happened
                // and then throws away the only thing that says what.
                text = cardio.prehabNotes?.takeIf { it.isNotBlank() } ?: "Prehab done",
                fontSize = 12.5.sp,
                color = colors.textTertiary,
                textAlign = TextAlign.End,
                modifier = Modifier.padding(start = 12.dp),
            )
        }
    }
}

@Composable
private fun ExerciseSet(set: FitnessExerciseSetDto) {
    val colors = LocalJarvisColors.current
    val load = loadText(set.weight)
    val shape = setsRepsText(set.sets, set.reps)

    Column {
        Text(
            text = set.exerciseName,
            fontSize = 14.sp,
            fontWeight = FontWeight.ExtraBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Row(modifier = Modifier.padding(top = 5.dp)) {
            if (load.isNotEmpty()) {
                Chip(load)
                if (shape.isNotEmpty()) Spacer(Modifier.width(6.dp))
            }
            if (shape.isNotEmpty()) Chip(shape)
        }
        if (!set.notes.isNullOrBlank()) {
            Text(
                text = set.notes,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = colors.textSecondary,
                modifier = Modifier.padding(top = 5.dp),
            )
        }
    }
}

@Composable
private fun Chip(text: String) {
    val colors = LocalJarvisColors.current
    Text(
        text = text,
        fontSize = 12.5.sp,
        fontWeight = FontWeight.Bold,
        color = colors.textSecondary,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(colors.chipBackground)
            .border(1.dp, colors.borderHairline, RoundedCornerShape(8.dp))
            .padding(horizontal = 9.dp, vertical = 4.dp),
    )
}
