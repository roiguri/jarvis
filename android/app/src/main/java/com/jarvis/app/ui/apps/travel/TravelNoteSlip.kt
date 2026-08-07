package com.jarvis.app.ui.apps.travel

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * The note slip, shared by the timeline's card and the day's pinned frame.
 *
 * **A stay's note and an event's note are the same object in two places** — that is the design's own
 * rule, and it is why this lives in its own file rather than staying private to the card that first
 * drew it. It stays in `ui/apps/travel/` and does not move up to `ui/apps/`: both callers are
 * travel's, and two uses inside one app is evidence it is well factored, not that it is shared
 * vocabulary.
 */

/** How much of a note is shown before it has to be asked for, per surface. */
internal const val NOTE_LINES_COLLAPSED = 1
internal const val NOTE_LINES_COLLAPSED_ON_NOTE = 3

/**
 * All four corners rounded — the design squares one of them, and dropping that is the owner's call,
 * so nothing has to explain why a single corner is sharp.
 */
private val NOTE_SLIP_SHAPE = RoundedCornerShape(11.dp)
private val SLIP_BORDER_WIDTH = 1.dp

/**
 * The frame a note sits in — a hairline rule, and the tap that opens it.
 *
 * **Outline only: the rule without the stock.** A `note` *item* still gets a filled card, because
 * there the card is the note and the stock is what says so; everywhere else a second filled surface
 * on a surface reads as a panel rather than as something tucked in, and the border alone carries the
 * same enclosure at a fraction of the weight.
 *
 * **The slip is the tap target, not the text inside it.** Its padding takes a one-line note from
 * ~19 dp of bare text to ~36 dp. Still under CLAUDE.md's 48 dp bar, and that is a **knowing
 * exception**, recorded so a later reader does not read it as the rule being missed a third time:
 * the target already spans its container's full width, and no invisible box could grow it vertically
 * without covering whatever sits above and below — it would steal area rather than add it. The
 * rule's second half needs nothing done, because the slip is the drawn shape, so the ripple lands on
 * exactly what was tapped.
 *
 * **The tap exists only where it does something** (§7b) — [canExpand] is false for a note that
 * already fits, so a slip with nothing to reveal is inert rather than a dead affordance. In the
 * frame it also has to **consume its own tap**, since the row around it is tappable too; a
 * `clickable` inside a `clickable` does that without being asked.
 *
 * [compact] is the half-width cell of a handover row, where the same slip has less room to spend.
 *
 * [gapAbove] overrides the space between the slip and whatever it hangs under. It exists because
 * **one caller's control already draws that gap**: the day tags' chip sits in a 48 dp touch box
 * whose slack is the separation, and the slip's own would land on top of it. Everywhere else the
 * thing above is text, which has no such slack, so the default stands.
 */
@Composable
internal fun TravelNoteSlip(
    notes: String,
    collapsedLines: Int,
    expanded: Boolean,
    canExpand: Boolean,
    onToggle: () -> Unit,
    onOverflowChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    gapAbove: Dp = if (compact) 8.dp else 9.dp,
) {
    val colors = LocalJarvisColors.current
    Column(
        modifier = modifier
            .padding(top = gapAbove)
            // Still clipped though nothing is filled: the ripple is what it shapes now, and an
            // unclipped one would ignore the corners the border draws.
            .clip(NOTE_SLIP_SHAPE)
            .border(SLIP_BORDER_WIDTH, colors.travelNoteBorder, NOTE_SLIP_SHAPE)
            .then(if (canExpand) Modifier.clickable(onClick = onToggle) else Modifier)
            .padding(
                start = if (compact) 9.dp else 11.dp,
                top = if (compact) 7.dp else 8.dp,
                end = if (compact) 9.dp else 11.dp,
                bottom = if (compact) 8.dp else 9.dp,
            ),
    ) {
        TravelNoteText(
            notes = notes,
            collapsedLines = collapsedLines,
            expanded = expanded,
            color = colors.travelNoteInk,
            onOverflowChange = onOverflowChange,
            compact = compact,
        )
    }
}

/**
 * The note's text, truncated to [collapsedLines] until it is asked for.
 *
 * `hasVisualOverflow` is read **only while collapsed** — expanding removes the overflow, so a caller
 * that kept reading it would forget the note was ever long enough to fold. The caller pairs that
 * with its own `expanded` when deciding whether a tap exists, which is what keeps a note restored
 * open after rotation collapsible: its first layout does not overflow either.
 */
@Composable
internal fun TravelNoteText(
    notes: String,
    collapsedLines: Int,
    expanded: Boolean,
    color: Color,
    onOverflowChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    Text(
        text = notes,
        fontSize = if (compact) 12.sp else 13.sp,
        lineHeight = if (compact) 17.4.sp else 18.8.sp,
        color = color,
        maxLines = if (expanded) Int.MAX_VALUE else collapsedLines,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { if (!expanded) onOverflowChange(it.hasVisualOverflow) },
        modifier = modifier,
    )
}
