package com.jarvis.app.ui.apps.travel

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.data.apps.TravelItemDto
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * What a row's time column has to say, independent of Compose — the role→time mapping the
 * card's own seam depends on, since the card itself takes no role at all.
 *
 * A `single` row shows its one time. `start` and `end` each show the moment *this* day sees
 * as [primary], and — only when the item's other time is also known — the moment the other
 * day sees as [secondary], marked `+1`/`−1` and placed by [secondaryBeforePrimary]: an arrival
 * reads what it departed with *before* its own time, a departure reads what it arrives with
 * *after*. `continuation` has no moment at all and never reaches this column in practice — it
 * takes no slot — but is answered here rather than left a silent gap.
 */
data class TravelTimeColumnContent(
    val primary: String?,
    val secondary: String?,
    val secondaryMark: String?,
    val secondaryBeforePrimary: Boolean,
)

fun timeColumnContent(
    role: String,
    startTime: String?,
    endTime: String?,
    startDate: String,
    endDate: String?,
): TravelTimeColumnContent? =
    when (role) {
        // A range, when there is one: an item that runs 10:00–12:30 says something the start
        // alone does not, and dropping the end silently made every timed item look momentary.
        TravelItemDto.ROLE_SINGLE -> TravelTimeColumnContent(
            primary = startTime ?: endTime,
            secondary = if (startTime != null && endTime != null) endTime else null,
            secondaryMark = null,
            secondaryBeforePrimary = false,
        )
        TravelItemDto.ROLE_START -> TravelTimeColumnContent(
            primary = startTime,
            secondary = endTime,
            secondaryMark = "+${dayOffset(startDate, endDate)}",
            secondaryBeforePrimary = false,
        )
        TravelItemDto.ROLE_END -> TravelTimeColumnContent(
            primary = endTime,
            // Minus sign, not a hyphen: this is a day offset, not a range.
            secondary = startTime,
            secondaryMark = "−${dayOffset(startDate, endDate)}",
            secondaryBeforePrimary = true,
        )
        else -> null
    }

/**
 * How many days apart an item's two ends are — the figure the `±` mark carries.
 *
 * **It was hardcoded to 1 until the DTO carried dates**, which was the only guess available then and
 * wrong for anything spanning further: a journey landing two days out marked its arrival `+1`,
 * quietly claiming a day that does not exist. Now it is derived, so a three-day leg says `+2`.
 *
 * Falls back to 1 rather than 0 when there is no `endDate`: a `start` or `end` role means the item
 * spans days by construction, so an absent end date is a payload that disagrees with itself, and
 * "the next day" is the least wrong thing to say. Never 0 — that would print `+0` and read as a
 * mark where the point is that there is a difference.
 */
private fun dayOffset(startDate: String, endDate: String?): Long {
    if (endDate == null) return 1
    return runCatching {
        ChronoUnit.DAYS.between(LocalDate.parse(startDate), LocalDate.parse(endDate))
    }.getOrDefault(1L).coerceAtLeast(1L)
}

/**
 * Which edge of the day a row's card runs past, from the same `role` the time column reads.
 *
 * **Here rather than in the card, and that is the point.** The column's `±1` marks and the stub
 * of rail above an arrival's dot already tell the cross-day story from outside the card; this is
 * the same story told a third way, and routing it through [TravelCardEdge] rather than handing
 * the card a `role` is what keeps the card ignorant of the timeline — the wishlist places the
 * identical card in a flat list, where a border missing for a reason that does not exist there
 * would be a defect rather than a device.
 */
fun cardEdgeForRole(role: String): TravelCardEdge =
    when (role) {
        TravelItemDto.ROLE_END -> TravelCardEdge.CONTINUES_ABOVE
        TravelItemDto.ROLE_START -> TravelCardEdge.CONTINUES_BELOW
        else -> TravelCardEdge.WHOLE
    }

private val COLUMN_WIDTH = 46.dp
private val RAIL_WIDTH = 11.dp
private val DOT_SIZE = 8.dp
private val CONNECTOR_LINE_WIDTH = 1.5.dp
private val RAIL_TOP = 17.dp
private val RAIL_TOP_ARRIVING = 35.dp
private val TIME_RAIL_GAP = 10.dp
private val MARK_SIZE = 8.5.sp

/**
 * **The dot lines up with today's time, which is not always the first one printed.**
 *
 * The column stacks its two times chronologically, so a departure that already happened sits
 * above the arrival. On an arrival day that puts *yesterday's* time first — and aligning the dot
 * with the first line would point the day's position marker at a time from another day, while
 * the arrival that actually places the item in this morning hung below it.
 *
 * So the offset is derived per case: the dot's centre is [RAIL_TOP] plus half a dot, and the
 * column is pushed down so that **the unmarked line** — the one with no day-offset superscript,
 * which is today's by definition — lands on it. On an arrival that means skipping a line first,
 * which also carries the marked time up beside the stub of rail arriving from the day before.
 */
private val TIME_LINE = 16.dp
private val MARK_LINE = 14.dp
private val TIME_TOP = RAIL_TOP + DOT_SIZE / 2 - TIME_LINE / 2
private val TIME_TOP_ARRIVING = RAIL_TOP_ARRIVING + DOT_SIZE / 2 - TIME_LINE / 2 - MARK_LINE
private val MONOSPACE = FontFamily.Monospace

/**
 * A line box that is exactly its glyphs — no font padding above, no leftover slack below.
 *
 * Every offset in this file is arithmetic over [TIME_LINE] and [MARK_LINE]; a default text box
 * is taller than the value it was given, so without this the arithmetic is computed against a
 * number the layout does not actually use. Two stacked lines make the error visible where one
 * line hides it, which is why a single-role row looked right while a crossing one did not.
 */
private val FLUSH_TIME = TextStyle(
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.Both,
    ),
)

/**
 * The 46dp time column and the connector beside it — a dot at this row's own moment, and the
 * line threading down to the next row. Both read off [role] and the two clock fields, so a
 * caller never has to compute [TravelTimeColumnContent] itself.
 *
 * The connector's line only has somewhere to grow because the caller lays this row out at
 * [androidx.compose.foundation.layout.IntrinsicSize.Min] beside the card that sets its
 * height — [Modifier.fillMaxHeight] here is otherwise a no-op inside unbounded space.
 */
@Composable
fun TravelTimeColumn(
    role: String,
    startTime: String?,
    endTime: String?,
    startDate: String,
    endDate: String?,
    drawLineBelow: Boolean,
    drawLineAbove: Boolean,
    dotColor: Color,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val content = timeColumnContent(role, startTime, endTime, startDate, endDate)
    val arriving = role == TravelItemDto.ROLE_END

    Row(
        modifier = modifier.fillMaxHeight(),
        horizontalArrangement = Arrangement.spacedBy(TIME_RAIL_GAP),
    ) {
        Column(
            modifier = Modifier
                .width(COLUMN_WIDTH)
                // Not centred on the card: nudged just past the card's own top padding so the
                // time sits level with the title. An arrival starts lower, under the stub of
                // rail that carries it in from the day before.
                .padding(top = if (arriving) TIME_TOP_ARRIVING else TIME_TOP),
            horizontalAlignment = Alignment.End,
        ) {
            if (content?.secondaryBeforePrimary == true && content.secondary != null) {
                TimeMark(content.secondary, content.secondaryMark, colors.textSecondary)
            }
            if (content?.primary != null) {
                Text(
                    text = content.primary,
                    fontFamily = MONOSPACE,
                    fontSize = 13.sp,
                    // Pinned rather than left to the default: the padding above is calculated
                    // against this to land the time on the dot's centre line, so a line box of
                    // unknown height would put the two out by however much the font decided.
                    lineHeight = TIME_LINE.value.sp,
                    // Without this the box is taller than the number by however much font
                    // padding the typeface asks for, and every offset below is computed
                    // against the box — so the time lands near the dot rather than on it.
                    style = FLUSH_TIME,
                    fontWeight = FontWeight.Bold,
                    color = colors.iconPrimary,
                )
            }
            if (content?.secondaryBeforePrimary == false && content.secondary != null) {
                TimeMark(content.secondary, content.secondaryMark, colors.textSecondary)
            }
        }
        Column(
            modifier = Modifier.fillMaxHeight().widthIn(min = RAIL_WIDTH),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val railTop = if (arriving) RAIL_TOP_ARRIVING else RAIL_TOP
            if (drawLineAbove || arriving) {
                Box(
                    modifier = Modifier
                        .height(railTop)
                        .width(CONNECTOR_LINE_WIDTH)
                        .background(colors.travelChipBorder),
                )
            } else {
                Spacer(modifier = Modifier.height(railTop))
            }
            Box(modifier = Modifier.size(DOT_SIZE).background(dotColor, CircleShape))
            if (drawLineBelow) {
                Box(
                    modifier = Modifier
                        .weight(1f, fill = true)
                        .width(CONNECTOR_LINE_WIDTH)
                        .background(colors.travelChipBorder),
                )
            }
        }
    }
}

@Composable
private fun TimeMark(time: String, mark: String?, color: Color) {
    // One string, not a row of two: the mark is a modifier on the time the way a footnote is
    // on a word, and raising it says "this clock reading belongs to another day" without
    // spending a second line or reading as part of the number.
    Text(
        text = buildAnnotatedString {
            append(time)
            if (mark != null) {
                withStyle(
                    SpanStyle(
                        baselineShift = BaselineShift.Superscript,
                        fontSize = MARK_SIZE,
                        fontWeight = FontWeight.ExtraBold,
                    ),
                ) {
                    append(mark)
                }
            }
        },
        fontFamily = MONOSPACE,
        fontSize = 11.sp,
        // Pinned for the same reason the primary's is: the offsets above count this line.
        lineHeight = MARK_LINE.value.sp,
        style = FLUSH_TIME,
        fontWeight = FontWeight.SemiBold,
        color = color,
    )
}
