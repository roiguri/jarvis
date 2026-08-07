package com.jarvis.app.ui.apps.travel

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.R
import com.jarvis.app.data.apps.TravelItemDto
import com.jarvis.app.data.apps.TravelPlaceDto
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * A text whose line box is its letters, with no font padding above or leftover slack below.
 * Only for text being aligned against something that is not text — beside a plain paragraph the
 * default box is what keeps successive lines evenly spaced.
 */
private val FLUSH_TEXT = TextStyle(
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.Both,
    ),
)

private val CARD_RADIUS = 16.dp
private val CARD_SHAPE = RoundedCornerShape(CARD_RADIUS)
private val CARD_SHAPE_OPEN_TOP = RoundedCornerShape(bottomStart = CARD_RADIUS, bottomEnd = CARD_RADIUS)
private val CARD_SHAPE_OPEN_BOTTOM = RoundedCornerShape(topStart = CARD_RADIUS, topEnd = CARD_RADIUS)
private val CARD_BORDER_WIDTH = 1.dp

/**
 * How much of a note is shown before it has to be asked for.
 *
 * **A `note` gets three lines and everything else gets one, and the reason is the card rather
 * than the note.** Having no place, a note draws neither an address line nor a Maps action, so
 * the room those take on every other card is already free; three lines spend it on the only
 * content a note carries. The mechanism does not vary — same overflow test, same tap.
 */
private const val NOTE_LINES_COLLAPSED = 1
private const val NOTE_LINES_COLLAPSED_ON_NOTE = 3

/**
 * The paper slip a note sits on. **All four corners rounded** — the design squares one of them,
 * and dropping that is the owner's call, so nothing has to explain why a single corner is sharp.
 */
private val NOTE_SLIP_SHAPE = RoundedCornerShape(11.dp)
private val NOTE_SLIP_GAP = 9.dp

/** The bare note glyph, sized to the other title-row marks rather than to the design's 13 px. */
private val NOTE_GLYPH_SIZE = 15.dp
private val NOTE_GLYPH_GAP = 7.dp

/**
 * The mono line under a card's title, which is the whole of what `item_type` decides here.
 *
 * [Address] is the ordinary case. [Route] takes its place on a transit leg, whose two ends are
 * independently nullable — so it may hold one, and the renderer draws **no arrow** unless it
 * holds both: an arrow pointing at an absence reads as a rendering fault rather than as a
 * missing value. That is a guard against a payload state that should not exist (`P25.22`), not
 * a case being designed for.
 */
sealed interface TravelCardDetail {
    data class Address(val text: String) : TravelCardDetail
    data class Route(val from: String?, val to: String?) : TravelCardDetail
}

/**
 * What goes in the detail slot, per item type.
 *
 * A transit leg and a note both arrive with a null `place` by design agent-side, so their
 * address is already absent and the `note` arm changes nothing today. **It is written anyway**:
 * it makes "a note draws no address" a rule this file states rather than a coincidence it
 * inherits, and a note that somehow arrived carrying a place would still not draw one.
 */
fun cardDetail(
    itemType: String,
    address: String?,
    fromLocation: String?,
    toLocation: String?,
): TravelCardDetail? =
    when (itemType) {
        TravelItemDto.TYPE_TRANSIT ->
            if (fromLocation != null || toLocation != null) {
                TravelCardDetail.Route(fromLocation, toLocation)
            } else {
                null
            }
        TravelItemDto.TYPE_NOTE -> null
        else -> address?.let(TravelCardDetail::Address)
    }

/** How far the card dissolves into the edge the day runs past. */
private val FADE_DEPTH = 28.dp

/**
 * Content clears the fade rather than sitting inside it — a title at half opacity reads as a
 * rendering fault, where an empty fading margin reads as the card running off the day.
 */
private val PADDING_UNDER_FADE = 30.dp
private val PADDING_OVER_FADE = 34.dp

/**
 * Which of the card's own edges the day runs past — an arrival continues above the day it is
 * read on, a departure continues below it, and everything else is a whole card.
 *
 * **Deliberately not the item's `role`.** The wishlist draws this same card in a flat list
 * where "continues above" is not a thing that can be true, so the card is told about its
 * edges and never about the timeline it may or may not be standing in. The mapping from
 * `role` lives with the timeline's other role reading, in [TravelTimeColumn]'s file.
 */
enum class TravelCardEdge { WHOLE, CONTINUES_ABOVE, CONTINUES_BELOW }

/**
 * Dissolves the card towards [edge] — background, border and text together, since the mask is
 * applied over the finished card rather than to any one of them.
 *
 * **This is why no per-side border handling is needed.** The mock squares the crossing corners
 * *and* zeroes that side's border width; here the hairline lands exactly where the gradient has
 * already taken the alpha to nothing, so squaring the corners is the whole of the difference.
 *
 * [CompositingStrategy.Offscreen] is what makes this a mask instead of a hole: with no layer of
 * its own, `DstIn` would multiply the alpha of everything already drawn behind the card.
 */
private fun Modifier.crossDayFade(edge: TravelCardEdge): Modifier =
    if (edge == TravelCardEdge.WHOLE) {
        this
    } else {
        this
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val depth = FADE_DEPTH.toPx()
                val brush = if (edge == TravelCardEdge.CONTINUES_ABOVE) {
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black),
                        startY = 0f,
                        endY = depth,
                    )
                } else {
                    Brush.verticalGradient(
                        colors = listOf(Color.Black, Color.Transparent),
                        startY = size.height - depth,
                        endY = size.height,
                    )
                }
                drawRect(brush = brush, blendMode = BlendMode.DstIn)
            }
    }

/**
 * The card both tabs draw — the timeline places it in a row beside [TravelTimeColumn] and its
 * connector, the wishlist (not built yet) will place it full width, and this file knows about
 * neither: it takes an item's own content and nothing about where the item sits in a day.
 *
 * **`itemType` decides content and nothing else** — which of [cardDetail]'s lines goes under the
 * title, and how much of a note is shown before it is asked for. It never reaches the time column
 * or the card's shape, which is the proof the two axes stayed apart.
 *
 * [edge] is the one thing here that is about placement, and it defaults to a whole card so the
 * wishlist can leave it alone entirely.
 */
@Composable
fun TravelPlaceCard(
    itemType: String,
    title: String,
    notes: String?,
    place: TravelPlaceDto?,
    modifier: Modifier = Modifier,
    edge: TravelCardEdge = TravelCardEdge.WHOLE,
    fromLocation: String? = null,
    toLocation: String? = null,
) {
    val colors = LocalJarvisColors.current
    val mapsTarget = resolveMapsTarget(place?.mapsUrl, place?.lat, place?.lng)
    val detail = cardDetail(itemType, place?.address, fromLocation, toLocation)
    val hasFooter = detail != null || mapsTarget != null
    val isNote = itemType == TravelItemDto.TYPE_NOTE
    val shape = when (edge) {
        TravelCardEdge.WHOLE -> CARD_SHAPE
        TravelCardEdge.CONTINUES_ABOVE -> CARD_SHAPE_OPEN_TOP
        TravelCardEdge.CONTINUES_BELOW -> CARD_SHAPE_OPEN_BOTTOM
    }

    // Hoisted to the card because on a note the card *is* the slip, and the slip is what you tap.
    var expanded by rememberSaveable { mutableStateOf(false) }
    var overflows by remember(notes) { mutableStateOf(false) }
    val canExpand = overflows || expanded

    Column(
        modifier = modifier
            .fillMaxWidth()
            // Outside the clip, so the fade takes the border with it rather than being clipped
            // to the inside of a hairline that survives at full strength.
            .crossDayFade(edge)
            .clip(shape)
            .background(if (isNote) colors.travelNoteSurface else MaterialTheme.colorScheme.surface)
            .border(CARD_BORDER_WIDTH, if (isNote) colors.travelNoteBorder else colors.borderCard, shape)
            .then(
                // The whole card is the slip here, so tapping it is tapping the note — the same
                // rule as an ordinary card, applied to the container the note actually has.
                if (isNote && canExpand) {
                    Modifier.clickable { expanded = !expanded }
                } else {
                    Modifier
                },
            )
            .padding(
                start = 14.dp,
                top = if (edge == TravelCardEdge.CONTINUES_ABOVE) PADDING_UNDER_FADE else 12.dp,
                end = 14.dp,
                bottom = if (edge == TravelCardEdge.CONTINUES_BELOW) PADDING_OVER_FADE else 14.dp,
            ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TravelCategoryIcon(
                itemType = itemType,
                category = place?.category,
                modifier = Modifier.padding(end = 8.dp),
            )
            if (isNote) {
                // Bare, with no tinted chip behind it: a badge would claim a kind, and a note
                // has none. [TravelCategoryIcon] has already drawn nothing for exactly that
                // reason, so these two are not competing for the slot — only one ever fills it.
                Icon(
                    painter = painterResource(R.drawable.ic_travel_note),
                    // Decorative: the title carries the meaning, this is a supporting mark.
                    contentDescription = null,
                    tint = colors.travelNoteInk,
                    modifier = Modifier.padding(end = NOTE_GLYPH_GAP).size(NOTE_GLYPH_SIZE),
                )
            }
            Text(
                text = title,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.2).sp,
                lineHeight = 20.sp,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.weight(1f),
            )
        }
        if (place?.typeLabel != null) {
            Text(
                text = place.typeLabel,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        if (notes != null) {
            val collapsedLines =
                if (isNote) NOTE_LINES_COLLAPSED_ON_NOTE else NOTE_LINES_COLLAPSED
            if (isNote) {
                // No slip inside a slip: the card is already the stock this note is written on.
                NoteText(
                    notes = notes,
                    collapsedLines = collapsedLines,
                    expanded = expanded,
                    color = colors.travelNoteInk,
                    onOverflowChange = { overflows = it },
                    modifier = Modifier.padding(top = 6.dp),
                )
            } else {
                NoteSlip(
                    notes = notes,
                    collapsedLines = collapsedLines,
                    expanded = expanded,
                    canExpand = canExpand,
                    onToggle = { expanded = !expanded },
                    onOverflowChange = { overflows = it },
                )
            }
        }
        if (hasFooter) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 6.dp),
            ) {
                when (detail) {
                    is TravelCardDetail.Address -> DetailText(
                        text = AnnotatedString(detail.text),
                        color = colors.textTertiary,
                        modifier = Modifier.weight(1f),
                    )
                    is TravelCardDetail.Route -> RouteLine(
                        route = detail,
                        modifier = Modifier.weight(1f),
                    )
                    null -> Spacer(modifier = Modifier.weight(1f))
                }
                TravelMapsButton(mapsUrl = place?.mapsUrl, lat = place?.lat, lng = place?.lng)
            }
        }
    }
}

/**
 * The frame an ordinary card's note sits in — a hairline rule, and the tap that opens it.
 *
 * **Outline only: the rule without the stock.** A `note` item still gets the filled slip, because
 * there the card *is* the note and the stock is what says so. Inside an ordinary card the note is
 * one part of several, and a second filled surface on a card that is already a filled surface reads
 * as a panel rather than as something tucked in — the border alone carries the same enclosure at a
 * fraction of the weight.
 *
 * **The slip is the tap target, not the text inside it.** That is what the note's container *is* on
 * this card, and its padding takes a one-line note from ~19 dp of bare text to ~36 dp. Still under
 * CLAUDE.md's 48 dp bar, and that is a **knowing exception**, recorded so a later reader does not
 * read it as the rule being missed a third time: the target already spans the card's full width, and
 * no invisible box could grow it vertically without covering the title above and the detail line
 * below — it would steal area rather than add it. The rule's second half needs nothing done, because
 * the slip is the drawn shape: the ripple lands on exactly what was tapped.
 *
 * **The tap exists only where it does something** (§7b) — [canExpand] is false for a note that
 * already fits, so a slip with nothing to reveal is inert rather than a dead affordance.
 */
@Composable
private fun NoteSlip(
    notes: String,
    collapsedLines: Int,
    expanded: Boolean,
    canExpand: Boolean,
    onToggle: () -> Unit,
    onOverflowChange: (Boolean) -> Unit,
) {
    val colors = LocalJarvisColors.current
    Column(
        modifier = Modifier
            .padding(top = NOTE_SLIP_GAP)
            // Still clipped though nothing is filled: the ripple is what it shapes now, and an
            // unclipped one would ignore the corners the border draws.
            .clip(NOTE_SLIP_SHAPE)
            .border(CARD_BORDER_WIDTH, colors.travelNoteBorder, NOTE_SLIP_SHAPE)
            .then(if (canExpand) Modifier.clickable(onClick = onToggle) else Modifier)
            .padding(start = 11.dp, top = 8.dp, end = 11.dp, bottom = 9.dp),
    ) {
        NoteText(
            notes = notes,
            collapsedLines = collapsedLines,
            expanded = expanded,
            color = colors.travelNoteInk,
            onOverflowChange = onOverflowChange,
        )
    }
}

/**
 * The note's text, truncated to [collapsedLines] until it is asked for.
 *
 * `hasVisualOverflow` is read **only while collapsed** — expanding removes the overflow, so a card
 * that kept reading it would forget the note was ever long enough to fold. The caller pairs that
 * with its own `expanded` when deciding whether a tap exists, which is what keeps a note restored
 * open after rotation collapsible: its first layout does not overflow either.
 */
@Composable
private fun NoteText(
    notes: String,
    collapsedLines: Int,
    expanded: Boolean,
    color: Color,
    onOverflowChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Text(
        text = notes,
        fontSize = 13.sp,
        lineHeight = 18.8.sp,
        color = color,
        maxLines = if (expanded) Int.MAX_VALUE else collapsedLines,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { if (!expanded) onOverflowChange(it.hasVisualOverflow) },
        modifier = modifier,
    )
}

/**
 * A transit leg's two ends. **No arrow unless both are known** — see [TravelCardDetail.Route].
 *
 * **One text run, not a row of three, and that is what keeps the arrow level.** Drawn as its own
 * `Text` the arrow got its own line box, and `→` is often missing from the monospace face — so the
 * platform substituted a font with different ascent and descent, the row centred two boxes of
 * unequal height, and the arrow sat visibly below the words. Inside a single run there is one box
 * and one baseline, so no substitution can shift it. [TimeMark] reaches the same conclusion for the
 * `±1` marks, for the same reason.
 *
 * The gap around the arrow is a monospace space either side rather than a padding, since there is
 * no longer a box to pad — in a fixed-pitch face that is an exactly predictable width.
 */
@Composable
private fun RouteLine(route: TravelCardDetail.Route, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    DetailText(
        text = buildAnnotatedString {
            route.from?.let(::append)
            if (route.from != null && route.to != null) {
                // A step lighter than the ends it joins: it is punctuation between two facts, and
                // at their weight it competes with the place names. **Not a border token** — an
                // earlier draft used the chip's hairline, which is the ink at 9% and all but
                // invisible as text.
                withStyle(SpanStyle(color = colors.textQuaternary)) { append(" → ") }
            }
            route.to?.let(::append)
        },
        color = colors.textTertiary,
        modifier = modifier,
    )
}

/** The mono detail line's one styling, so an address and a route cannot drift apart. */
@Composable
private fun DetailText(text: AnnotatedString, color: Color, modifier: Modifier = Modifier) {
    Text(
        text = text,
        fontFamily = FontFamily.Monospace,
        fontSize = 11.5.sp,
        lineHeight = 16.sp,
        // Centring the row centres line *boxes*, and a text's box is taller than its letters
        // with the slack hung unevenly below the baseline — so the ink ends up above the icon
        // it is supposedly level with. Trimming the box to the glyphs makes the two agree.
        style = FLUSH_TEXT,
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}
