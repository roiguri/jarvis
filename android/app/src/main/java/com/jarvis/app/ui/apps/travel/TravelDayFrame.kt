package com.jarvis.app.ui.apps.travel

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.jarvis.app.R
import com.jarvis.app.data.apps.TravelDayDto
import com.jarvis.app.data.apps.TravelItemDto
import com.jarvis.app.ui.theme.LocalJarvisColors

private val FRAME_SHAPE = RoundedCornerShape(13.dp)

/**
 * A collapsed row's band, and **a knowing exception to CLAUDE.md's 48 dp touch-target rule** —
 * recorded here because this is the frame's primary interaction and its default state, so a later
 * reader finding a 29 dp target must know it was chosen rather than missed a third time.
 *
 * **The rule's usual remedy is unavailable, not merely inconvenient.** It says to hang an invisible
 * 48 dp box around an undersized control; here the rows are stacked flush and *each one is itself a
 * control*, so a 48 dp box would overhang its neighbours by ~9 dp a side and swallow their taps.
 * That trades one row's reach for another's — strictly worse than the honest 29 dp, and the argument
 * is stronger than the note slip's own documented exception, where the neighbours were only text.
 *
 * What makes it defensible: the target is the **full width** of the frame, so it is easy to hit on
 * the axis that has room. And the rule's second half needs nothing done — the band is the drawn
 * shape, so its press indication already lands on exactly what was tapped.
 *
 * Raising this to 48 dp was considered and declined: the frame is fixed chrome above the day's
 * scroll, and three rows would take ~144 dp instead of ~87 dp straight out of the timeline, which is
 * the pressure the design's 29 dp exists to relieve.
 */
private val COLLAPSED_HEIGHT = 29.dp
private val CELL_ICON = 15.dp
private val CELL_ICON_EXPANDED = 13.dp
private val CELL_PADDING_H = 11.dp
private val CELL_PADDING_V = 10.dp
private val SPLIT_WIDTH = 1.dp
private val SPLIT_DASH = 3.dp
private val SPLIT_DASH_GAP = 3.dp

/**
 * The frame is **fixed chrome**, so it cannot be allowed to grow without bound — an expanded note is
 * unbounded text, and left alone it pushed the day's timeline to nothing at all. Past this it scrolls
 * inside itself rather than taking the day's space: still pinned, still never scrolling *away*.
 */
private val FRAME_MAX_HEIGHT = 260.dp

/**
 * A label whose line box is its letters, with no font padding above or slack below.
 *
 * **This is what makes the cell's padding symmetric.** A default text box is taller than the glyphs
 * it holds and hangs the slack unevenly, so 10 dp of padding above the box reads as noticeably less
 * than 10 dp below it. Mirrors `TravelPlaceCard`'s own flush style, which exists for the same reason
 * — this is the third place in this app where a text box has been mistaken for its ink.
 */
private val FLUSH_LABEL = TextStyle(
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.Both,
    ),
)

/**
 * Everything the day pins above its timeline — a bed, a handover, a night with no bed, an all-day
 * event, and what kind of day it is — as **fixed chrome under the date strip**, outside the scroll,
 * so the hotel's address stays reachable at any scroll position.
 *
 * **Nothing here is a slot.** A stay has no moment and an all-day event has no clock position, so
 * neither takes a place on the timeline and neither is counted by the day-meta line's stop count. A
 * tag is not even an event: it describes the day the rest of this sits in, which is why it is drawn
 * above the rows and as chips rather than as another row.
 *
 * **Always collapsed on arrival, and one row expanded at a time** — both the owner's calls against
 * the design, which opens a lone row expanded and allows several. Tapping a row toggles it; there is
 * no separate collapse control, because the row is already the target and a chevron would be a
 * second way to do one thing.
 *
 * Expansion is keyed to the day, so moving along the strip resets it rather than carrying one day's
 * open row onto the next, where it would be a different row entirely.
 */
@Composable
fun TravelDayFrame(
    day: TravelDayDto,
    days: List<TravelDayDto>,
    lodging: List<TravelItemDto>,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val rows = remember(day, days, lodging) { dayFrame(day, days, lodging) }
    // A day can carry a tag and nothing else — and that is the ordinary case rather than an edge
    // one, since what kind of day it is gets said precisely when little is booked on it.
    if (rows.isEmpty() && day.tags.isEmpty()) return

    var expanded by rememberSaveable(day.date) { mutableStateOf(-1) }
    var openTag by rememberSaveable(day.date) { mutableStateOf<Int?>(null) }
    val scroll = rememberScrollState()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = FRAME_MAX_HEIGHT)
            .clip(FRAME_SHAPE)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, colors.travelChipBorder, FRAME_SHAPE)
            .verticalScroll(scroll),
        // No vertical padding: a row's press indication should reach the frame's own edge, and an
        // inset of even 2 dp reads as the overlay failing to fill its container.
    ) {
        // Above the rows: a tag describes the day the bookings sit in, so it is read first.
        TravelDayTags(tags = day.tags, selected = openTag, onSelect = { openTag = it })
        rows.forEachIndexed { index, row ->
            // A rule under the chips as well as between rows — without it the first row's band
            // butts straight onto the chips and the two read as one block.
            if (index > 0 || day.tags.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(colors.borderDivider),
                )
            }
            FrameRow(
                row = row,
                expanded = expanded == index,
                onToggle = { expanded = if (expanded == index) -1 else index },
            )
        }
    }
}

@Composable
private fun FrameRow(row: TravelFrameRow, expanded: Boolean, onToggle: () -> Unit) {
    val half = row.cells.size > 1
    val colors = LocalJarvisColors.current
    // Dashed when the right-hand cell is a cliff: a solid rule joins two facts of the same kind,
    // and a bed you have not booked is not one of those.
    val splitIsCliff = row.cells.getOrNull(1)?.tone == TravelFrameTone.CLIFF
    val splitColor = if (splitIsCliff) colors.travelUndatedBorder else colors.travelChipBorder

    Row(
        modifier = Modifier
            .fillMaxWidth()
            // Collapsed is a fixed band. Expanded is left to wrap its content, and **must be**:
            // an earlier version forced `IntrinsicSize.Min` here so the split could fill the
            // height, but that pins the row to its children's *minimum intrinsic* height, which
            // for text is measured as if wrapped at its narrowest — reliably taller than what is
            // actually drawn. The split is painted below instead, so nothing needs that measure.
            .then(if (expanded) Modifier else Modifier.height(COLLAPSED_HEIGHT))
            .clickable(onClick = onToggle)
            .then(
                // Painted on the row rather than as a sibling of the cells, because only the row
                // knows its own final height — a cell tall enough for a note beside one with none
                // would otherwise leave the split short of the bottom.
                if (row.cells.size == 2) {
                    Modifier.drawBehind {
                        val x = size.width / 2f
                        drawLine(
                            color = splitColor,
                            start = Offset(x, 0f),
                            end = Offset(x, size.height),
                            strokeWidth = SPLIT_WIDTH.toPx(),
                            pathEffect = if (splitIsCliff) {
                                PathEffect.dashPathEffect(
                                    floatArrayOf(SPLIT_DASH.toPx(), SPLIT_DASH_GAP.toPx()),
                                )
                            } else {
                                null
                            },
                        )
                    }
                } else {
                    Modifier
                },
            ),
    ) {
        row.cells.forEach { cell ->
            if (expanded) {
                ExpandedCell(
                    cell = cell,
                    half = half,
                    // A handover's two cells rarely both have a progress line — a check-in counts
                    // its first night, a checkout has no night to count. Without reserving the
                    // line on the cell that lacks one, the two hotel names sit at different
                    // heights either side of the split.
                    reserveProgress = row.cells.any { it.progress != null },
                    modifier = Modifier.weight(1f),
                )
            } else {
                CollapsedCell(cell = cell, half = half, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun CollapsedCell(cell: TravelFrameCell, half: Boolean, modifier: Modifier = Modifier) {
    val tone = frameToneColors(cell)
    Row(
        // Fills the row's 29 dp band before centring in it. Without this the cell is only as tall
        // as its text, the enclosing row leaves it at the top (a `Row` aligns to `Top` by
        // default), and `CenterVertically` then centres it inside its own height rather than the
        // band's — which reads as no space above the text and too much below.
        modifier = modifier.fillMaxHeight().padding(horizontal = CELL_PADDING_H),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (half) 6.dp else 10.dp),
    ) {
        // The glyph is drawn in every case, half cell or not — the design drops it on a handover to
        // buy width, and keeping it is the owner's call: a bed row should look like a bed row before
        // it is read. The label survives beside it because on a handover it is the only thing that
        // says which end this is; the name gives up the width instead and ellipsizes.
        CellGlyph(cell = cell, color = tone.ink, size = if (half) CELL_ICON_EXPANDED else CELL_ICON)
        if (half && cell.tone != TravelFrameTone.CLIFF) {
            CellLabel(text = cell.label, color = tone.label, size = 9.sp)
        }
        Text(
            text = cell.shortName,
            fontSize = if (half) 12.5.sp else 13.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-0.15).sp,
            style = FLUSH_LABEL,
            color = if (cell.tone == TravelFrameTone.CLIFF) tone.ink else tone.name,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        cell.collapsedMeta?.let { CellMeta(text = it, color = tone.meta, size = 11.sp) }
    }
}

@Composable
private fun ExpandedCell(
    cell: TravelFrameCell,
    half: Boolean,
    reserveProgress: Boolean,
    modifier: Modifier = Modifier,
) {
    val tone = frameToneColors(cell)
    var noteExpanded by rememberSaveable { mutableStateOf(false) }
    var noteOverflows by remember(cell.note) { mutableStateOf(false) }

    Column(
        modifier = modifier.padding(
            start = CELL_PADDING_H,
            top = CELL_PADDING_V,
            end = CELL_PADDING_H,
            bottom = CELL_PADDING_V,
        ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CellGlyph(cell = cell, color = tone.ink, size = CELL_ICON_EXPANDED)
            CellLabel(
                text = cell.label,
                color = tone.label,
                size = 9.5.sp,
                modifier = Modifier.padding(start = 6.dp),
            )
            cell.meta?.let {
                CellMeta(
                    text = it,
                    color = tone.meta,
                    size = 11.5.sp,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
            Box(modifier = Modifier.weight(1f))
            TravelMapsButton(mapsUrl = cell.mapsUrl, lat = cell.lat, lng = cell.lng)
        }
        // Directly under the label and its time, not under the name — it qualifies *those*: which
        // night this is of the stay, and when the stay ends. It takes a full line of its own
        // because "checkout tomorrow at 11:00" cannot fit beside the label and the Maps button.
        //
        // No gap: it is the second half of that line's statement, not a new one. Both texts are
        // trimmed to their ink, so butting them together leaves the leading their glyphs need and
        // nothing more.
        // A blank standing in for the missing line rather than a fixed-height spacer: it is the
        // same text at the same size and style, so the two cells match by construction instead of
        // by a number that would drift the moment the type did.
        (cell.progress ?: " ".takeIf { reserveProgress })?.let {
            Text(
                text = it,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                style = FLUSH_LABEL,
                color = tone.meta,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = cell.name,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-0.15).sp,
            color = tone.name,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 7.dp),
        )
        cell.note?.let { note ->
            TravelNoteSlip(
                notes = note,
                collapsedLines = NOTE_LINES_COLLAPSED,
                expanded = noteExpanded,
                canExpand = noteOverflows || noteExpanded,
                onToggle = { noteExpanded = !noteExpanded },
                onOverflowChange = { noteOverflows = it },
                compact = half,
            )
        }
    }
}

/**
 * A cell's mark.
 *
 * **Every bed case wears the lodging glyph** — arriving, staying and leaving are one kind of thing,
 * and the label and the tone are what separate them. The directional arrows the design used said the
 * same thing the `OUT`/`IN` labels beside them already said, twice.
 *
 * The two exceptions earn theirs: a **cliff** is reporting an absence rather than a bed, and an
 * **event** wears its own category's mark, which is the only thing telling a festival from a hike
 * when both are pinned as the day's frame.
 */
@Composable
private fun CellGlyph(cell: TravelFrameCell, color: Color, size: Dp) {
    val glyph = when (cell.tone) {
        TravelFrameTone.STAY, TravelFrameTone.OUT, TravelFrameTone.IN ->
            R.drawable.ic_travel_cat_lodging
        TravelFrameTone.CLIFF -> R.drawable.ic_travel_alert
        TravelFrameTone.EVENT -> categoryGlyph(resolveBadge("place", cell.category))?.icon
            ?: R.drawable.ic_travel_cat_other
    }
    Icon(
        painter = painterResource(glyph),
        // Decorative: the label beside it already names what this row is.
        contentDescription = null,
        tint = color,
        modifier = Modifier.size(size),
    )
}

@Composable
private fun CellLabel(text: String, color: Color, size: TextUnit, modifier: Modifier = Modifier) {
    Text(
        text = text,
        fontSize = size,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = 0.11.em,
        style = FLUSH_LABEL,
        color = color,
        maxLines = 1,
        modifier = modifier,
    )
}

@Composable
private fun CellMeta(text: String, color: Color, size: TextUnit, modifier: Modifier = Modifier) {
    Text(
        text = text,
        fontFamily = FontFamily.Monospace,
        fontSize = size,
        fontWeight = FontWeight.Bold,
        style = FLUSH_LABEL,
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

private data class FrameToneColors(
    val ink: Color,
    val label: Color,
    val name: Color,
    val meta: Color,
)

/**
 * A tone's four inks.
 *
 * **Derived from tokens, never fresh hexes** — the same rule DG5 ran on. `in` borrows the success
 * family because arriving somewhere is the one positive state the frame has; `cliff` borrows the
 * warning family because a night with no bed is the only thing here worth flagging; an `event` takes
 * **its own category's colour**, so a row in the frame and the same category on the timeline agree by
 * construction rather than by a second lookup.
 */
@Composable
private fun frameToneColors(cell: TravelFrameCell): FrameToneColors {
    val colors = LocalJarvisColors.current
    return when (cell.tone) {
        TravelFrameTone.STAY -> FrameToneColors(
            ink = colors.textSecondary,
            label = colors.textTertiary,
            name = MaterialTheme.colorScheme.onBackground,
            meta = colors.textSecondary,
        )
        // The bed being left recedes: a muted name, and the lightest ink in the set.
        TravelFrameTone.OUT -> FrameToneColors(
            ink = colors.textQuaternary,
            label = colors.textQuaternary,
            name = colors.textSecondary,
            meta = colors.textSecondary,
        )
        TravelFrameTone.IN -> FrameToneColors(
            ink = colors.onSuccessSurface,
            label = colors.onSuccessSurface,
            name = MaterialTheme.colorScheme.onBackground,
            meta = MaterialTheme.colorScheme.onBackground,
        )
        TravelFrameTone.EVENT -> {
            val family = categoryGlyph(resolveBadge("place", cell.category))?.family
            val (foreground, _) = categoryColors(family)
            FrameToneColors(
                ink = foreground,
                label = foreground,
                name = MaterialTheme.colorScheme.onBackground,
                meta = colors.textSecondary,
            )
        }
        TravelFrameTone.CLIFF -> FrameToneColors(
            ink = colors.onWarningSurface,
            label = colors.onWarningSurface,
            name = colors.textSecondary,
            meta = colors.textQuaternary,
        )
    }
}
