package com.jarvis.app.ui.apps.fitness

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.data.apps.FitnessSessionDto
import com.jarvis.app.ui.theme.LocalJarvisColors

private val CARD_SHAPE = RoundedCornerShape(18.dp)
private val PILL_SHAPE = RoundedCornerShape(6.dp)

/** What a cancelled or missed session fades to. Still legible; plainly no longer live. */
private const val INACTIVE_ALPHA = 0.62f
private const val MISSED_ALPHA = 0.72f

/**
 * The kind pill — `CROSSFIT`, `RUNNING`.
 *
 * **Two colours over an open set of types.** Running is the one kind the mock distinguishes;
 * everything else takes the accent, including a type this build has never heard of. That is
 * deliberate rather than lazy: a per-type palette would need a colour decided here for a value
 * the agent may add tomorrow, and an unknown type drawn in the default reads correctly while
 * an unknown type drawn in a colour picked by hashing its name reads as meaning something.
 */
@Composable
fun FitnessKindPill(sessionType: String, modifier: Modifier = Modifier) {
    if (sessionType.isBlank()) return
    val colors = LocalJarvisColors.current
    val tint = if (sessionType == FitnessSessionDto.TYPE_RUNNING) colors.success else MaterialTheme.colorScheme.primary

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
 * One booked session in the next 72 hours.
 *
 * **Not tappable, and it has to read as complete that way.** The detail sheet is a later slice
 * and every action the mock draws on it is deferred, so a tap affordance here would promise a
 * destination that does not exist.
 */
@Composable
fun FitnessUpcomingCard(
    session: FitnessSessionDto,
    today: String?,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val cancelled = session.status == FitnessSessionDto.STATUS_CANCELLED
    val statusColor = if (cancelled) MaterialTheme.colorScheme.error else colors.success
    val friends = friendsLine(session.friends)

    SessionCard(modifier = modifier, dimmed = cancelled, alpha = INACTIVE_ALPHA) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FitnessKindPill(session.sessionType)
            Spacer(Modifier.width(8.dp))
            Text(
                text = session.title,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            val whenText = sessionWhenText(session, today)
            if (whenText.isNotEmpty()) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = whenText,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = colors.textSecondary,
                )
            }
        }
        Spacer(Modifier.size(5.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusLabel(session.status, statusColor, struckThrough = cancelled)
            // A cancelled session's friends are no longer news about your evening.
            if (friends.isNotEmpty() && !cancelled) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = friends,
                    fontSize = 12.sp,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** One logged session in the history list. Not tappable, for [FitnessUpcomingCard]'s reason. */
@Composable
fun FitnessWorkoutCard(session: FitnessSessionDto, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    val missed = session.status == FitnessSessionDto.STATUS_MISSED

    SessionCard(modifier = modifier, dimmed = missed, alpha = MISSED_ALPHA) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FitnessKindPill(session.sessionType)
            Spacer(Modifier.width(9.dp))
            Text(
                text = session.title,
                fontSize = 15.sp,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            val date = shortDateText(session.date)
            if (date.isNotEmpty()) {
                Spacer(Modifier.width(9.dp))
                Text(
                    text = date,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textTertiary,
                )
            }
        }
        if (!session.summary.isNullOrBlank() || missed) {
            Spacer(Modifier.size(9.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (missed) {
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
                    Spacer(Modifier.width(8.dp))
                }
                if (!session.summary.isNullOrBlank()) {
                    Text(
                        text = session.summary,
                        fontSize = 14.5.sp,
                        fontWeight = if (missed) FontWeight.SemiBold else FontWeight.ExtraBold,
                        color = if (missed) colors.textSecondary else MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * `Registered` · `Cancelled` · `Completed` · `Missed`, with the tick the mock puts on a live
 * registration. An unrecognised status draws nothing — the set is closed agent-side, and a
 * value outside it has no honest label to take.
 */
@Composable
private fun StatusLabel(status: String?, color: Color, struckThrough: Boolean) {
    val label = when (status) {
        FitnessSessionDto.STATUS_REGISTERED -> "Registered"
        FitnessSessionDto.STATUS_CANCELLED -> "Cancelled"
        FitnessSessionDto.STATUS_COMPLETED -> "Completed"
        FitnessSessionDto.STATUS_MISSED -> "Missed"
        else -> return
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (status == FitnessSessionDto.STATUS_REGISTERED) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(10.dp),
            )
        }
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.ExtraBold,
            color = color,
            textDecoration = if (struckThrough) TextDecoration.LineThrough else null,
        )
    }
}

@Composable
private fun SessionCard(
    modifier: Modifier,
    dimmed: Boolean,
    alpha: Float,
    content: @Composable () -> Unit,
) {
    val colors = LocalJarvisColors.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (dimmed) alpha else 1f)
            .clip(CARD_SHAPE)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, colors.borderCard, CARD_SHAPE)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Column { content() }
    }
}
