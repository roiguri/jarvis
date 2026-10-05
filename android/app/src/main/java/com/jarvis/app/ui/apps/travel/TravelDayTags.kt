package com.jarvis.app.ui.apps.travel

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jarvis.app.data.apps.TravelTagDto
import com.jarvis.app.ui.apps.AppChipStrip
import com.jarvis.app.ui.apps.AppFilterChip

/**
 * The tag whose description is showing, given what was last tapped — or null for none.
 *
 * **Two guards, and neither is theoretical.** A tag with no description can never be the open one,
 * which is what makes tapping it read as *closing* rather than as opening an empty panel. And the
 * selection is a bare `entry_id` restored across rotation and surviving a refetch, so it can name a
 * tag this day no longer carries — that resolves to nothing rather than to whatever now sits in its
 * place.
 */
internal fun openTag(tags: List<TravelTagDto>, selected: Int?): TravelTagDto? =
    tags.firstOrNull { it.entryId == selected && it.notes != null }

/**
 * What tapping [tag] selects next.
 *
 * **Every chip answers a press, including one with nothing to say.** A row of chips reads as a set,
 * and one that refuses the touch reads as broken rather than as empty — so a description-less tag
 * takes the tap and spends it closing whatever was open. That is a real effect whenever something
 * *is* open, which is the only time the row has anything to undo.
 *
 * Tapping the open one closes it, which is the same answer by a different route.
 */
internal fun tagSelection(tag: TravelTagDto, selected: Int?): Int? =
    if (tag.notes == null || tag.entryId == selected) null else tag.entryId

private val CHIP_GAP = 6.dp

/**
 * The strip's inset. Horizontal matches a frame cell's, so the first chip's *drawn* left edge lines
 * up with the row glyph beneath it — and because the strip scrolls, it is also the margin a chip
 * scrolled to the edge stops at rather than being clipped by the frame.
 *
 * **Vertically there is none, and that is the 48 dp box being spent rather than stacked on.** The
 * target is ~13 dp taller than the pill on each side, so it already draws the clear space the mock
 * asks for above and below; padding on top of it would count the same gap twice. `CompactPill`'s
 * caller does the same thing for the same reason.
 */
private val CHIP_STRIP_PADDING = PaddingValues(horizontal = 11.dp)

/** Under an open description only — see [TravelDayTags]. */
private val DESCRIPTION_GAP_BELOW = 10.dp

/**
 * What kind of day this is — the day's tags, and whichever one's description has been asked for.
 *
 * **One scrolling line, never a wrapping block.** The frame is fixed chrome above the day's
 * timeline, and wrapping spent a whole 48 dp line per overflow — six tags cost three lines and
 * ~144 dp before a single booking appeared. Scrolling costs 48 dp for any number of them, so a
 * heavily tagged day takes no more of the timeline than a lightly tagged one. What it trades is
 * that tags past the fold have to be found by scrolling; the count is what the owner wrote, not
 * something the screen must total up, so that is the cheaper loss.
 *
 * It reuses the strip the date rail and the wishlist filters already run on — a third caller for
 * the same scaffold rather than a third implementation of scroll-to-selection.
 *
 * [selected] is the open tag's `entry_id`, held by the caller so it can be keyed to the day — a tag
 * left open would otherwise reappear on the next day along, where it is a different tag.
 */
@Composable
fun TravelDayTags(
    tags: List<TravelTagDto>,
    selected: Int?,
    onSelect: (Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (tags.isEmpty()) return
    val open = openTag(tags, selected)

    Column(
        // Only under an open description. With the chips alone the touch box's own slack is
        // already the space below them, and adding to it would sit them high in their strip.
        modifier = modifier.padding(bottom = if (open != null) DESCRIPTION_GAP_BELOW else 0.dp),
    ) {
        AppChipStrip(
            items = tags,
            // The open tag, so reopening a description scrolls its chip back into view. A tag
            // with none never becomes the selection, so tapping one scrolls nothing — which is
            // right: it closed something, it did not move the row's attention.
            selectedIndex = tags.indexOfFirst { it.entryId == open?.entryId },
            gap = CHIP_GAP,
            contentPadding = CHIP_STRIP_PADDING,
        ) { tag, _, isSelected ->
            // Selected means *its description is the one showing*, which is why a tag that has
            // none is never drawn selected however many times it is pressed.
            AppFilterChip(
                label = tag.title,
                selected = isSelected,
                onClick = { onSelect(tagSelection(tag, selected)) },
            )
        }
        open?.notes?.let { notes ->
            TravelNoteSlip(
                notes = notes,
                // Unread by an always-open slip, and passed rather than defaulted because the
                // parameter has no default — the surfaces that fold a note each choose their own.
                collapsedLines = NOTE_LINES_COLLAPSED,
                // **Open on arrival and not foldable**: the chip above it is already the gesture
                // that revealed this, and a second tap to see the rest of it would be two
                // disclosures for one piece of text.
                expanded = true,
                canExpand = false,
                onToggle = {},
                onOverflowChange = {},
                compact = true,
                // None of its own: the chip above is a 48 dp box around a ~22 dp pill, so it
                // already hangs ~13 dp of clear space over the slip. The slip's usual 8 would be
                // a second gap measured from the box's edge rather than from the chip you see.
                gapAbove = 0.dp,
                modifier = Modifier.padding(horizontal = CHIP_ROW_INSET),
            )
        }
    }
}

/**
 * The description's own inset. It matches the strip's [CHIP_STRIP_PADDING] rather than inheriting
 * it — the strip's is *content* padding inside a scrolling viewport, which the slip sits outside
 * of, so the two have to be stated separately to line up.
 */
private val CHIP_ROW_INSET = 11.dp
