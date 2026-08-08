package com.jarvis.app.ui.apps.fitness

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.data.apps.FitnessSessionDto
import com.jarvis.app.data.apps.FitnessUpcomingDto
import com.jarvis.app.ui.theme.LocalJarvisColors

private val CARD_SHAPE = RoundedCornerShape(18.dp)
private val PILL_SHAPE = RoundedCornerShape(6.dp)
private val WOD_SHAPE = RoundedCornerShape(10.dp)

/** What a missed session fades to. Still legible; plainly not something that happened. */
private const val MISSED_ALPHA = 0.72f

/**
 * The kind pill — `CROSSFIT`, `RUNNING`.
 *
 * **Two colours over an open set of types.** Running is the one kind the design distinguishes;
 * anything else takes the accent, including a type this build has never heard of. An unknown
 * type drawn in the default reads correctly, where one drawn in a colour derived from its name
 * would read as meaning something.
 */
@Composable
fun FitnessKindPill(sessionType: String, modifier: Modifier = Modifier) {
    if (sessionType.isBlank()) return
    val colors = LocalJarvisColors.current
    val tint = if (sessionType == FitnessSessionDto.TYPE_RUNNING) {
        colors.success
    } else {
        MaterialTheme.colorScheme.primary
    }

    Text(
        text = sessionType.uppercase(),
        fontSize = 10.sp,
        fontWeight = FontWeight.Black,
        letterSpacing = 0.9.sp,
        color = tint,
        modifier = modifier
            .clip(PILL_SHAPE)
            .background(tint.copy(alpha = 0.12f))
            .padding(horizontal = 7.dp, vertical = 3.5.dp),
    )
}

/**
 * One booked class.
 *
 * **No registration status and no attending friends**, because the payload carries neither: every
 * row here is `scheduled` by construction, and the friend matching the mock draws is never
 * persisted agent-side. Drawing either would be the app stating something nothing told it.
 *
 * Opens its own detail — a booked class answers `session` like any other, with nothing logged
 * against it yet, which is what distinguishes it from one that happened.
 */
@Composable
fun FitnessUpcomingCard(
    session: FitnessUpcomingDto,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current

    Card(modifier = modifier, onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FitnessKindPill(session.sessionType)
            Spacer(Modifier.weight(1f))
            val whenText = upcomingWhenText(session.scheduledTime)
            if (whenText.isNotEmpty()) {
                Text(
                    text = whenText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        val wod = session.description?.takeIf { it.isNotBlank() }
        // **One container either way.** A posted WOD and a not-yet-posted one are the same slot in
        // the card holding two states of the same fact, so the panel is drawn once and only its
        // contents differ. Left as a bare line, the absence made the card change shape between two
        // classes that are otherwise identical.
        Text(
            text = wod ?: "Not posted yet",
            fontSize = if (wod != null) 12.sp else 12.5.sp,
            lineHeight = 17.sp,
            // Monospace is the workout's own formatting — rounds and reps line up under each
            // other. There is nothing to line up in its absence.
            fontFamily = if (wod != null) FontFamily.Monospace else FontFamily.Default,
            fontStyle = if (wod != null) FontStyle.Normal else FontStyle.Italic,
            color = if (wod != null) colors.textSecondary else colors.textTertiary,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .clip(WOD_SHAPE)
                .background(colors.chipBackground)
                .padding(horizontal = 10.dp, vertical = 7.dp),
        )
    }
}

/**
 * One logged session.
 *
 * **[FitnessSessionDto.summary] is drawn whole and is the row's only content line.** The agent
 * already resolved it out of a result, notes or the posted WOD for a class, and out of whichever
 * cardio fields exist for a run — so there is no title to pair it with and no splitting it into a
 * figure and a caption. Tapping opens the session's full detail.
 */
@Composable
fun FitnessHistoryCard(
    session: FitnessSessionDto,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val missed = session.status == FitnessSessionDto.STATUS_MISSED

    Card(modifier = modifier.alpha(if (missed) MISSED_ALPHA else 1f), onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FitnessKindPill(session.sessionType)
            if (missed) {
                Spacer(Modifier.width(7.dp))
                Text(
                    text = "Missed",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 0.9.sp,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .clip(PILL_SHAPE)
                        .background(MaterialTheme.colorScheme.error.copy(alpha = 0.11f))
                        .padding(horizontal = 7.dp, vertical = 3.5.dp),
                )
            }
            Spacer(Modifier.weight(1f))
            val date = shortDateText(session.scheduledTime)
            if (date.isNotEmpty()) {
                Text(
                    text = date,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textTertiary,
                )
            }
        }
        if (session.summary.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = session.summary,
                fontSize = 14.5.sp,
                lineHeight = 20.sp,
                fontWeight = if (missed) FontWeight.SemiBold else FontWeight.ExtraBold,
                color = if (missed) colors.textSecondary else MaterialTheme.colorScheme.onSurface,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * The card both lists wear. The whole card is the touch target and it clears 48dp on its own
 * content, so nothing here needs an invisible box around a smaller shape — the ripple is on the
 * clipped card itself rather than on an inflated rectangle around it.
 */
@Composable
private fun Card(modifier: Modifier, onClick: () -> Unit, content: @Composable () -> Unit) {
    val colors = LocalJarvisColors.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(CARD_SHAPE)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, colors.borderCard, CARD_SHAPE)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(),
                role = Role.Button,
                onClick = onClick,
            )
            .heightIn(min = 48.dp)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Column { content() }
    }
}

