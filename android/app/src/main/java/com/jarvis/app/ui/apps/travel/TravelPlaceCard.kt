package com.jarvis.app.ui.apps.travel

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    val shape = when (edge) {
        TravelCardEdge.WHOLE -> CARD_SHAPE
        TravelCardEdge.CONTINUES_ABOVE -> CARD_SHAPE_OPEN_TOP
        TravelCardEdge.CONTINUES_BELOW -> CARD_SHAPE_OPEN_BOTTOM
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            // Outside the clip, so the fade takes the border with it rather than being clipped
            // to the inside of a hairline that survives at full strength.
            .crossDayFade(edge)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .border(CARD_BORDER_WIDTH, colors.borderCard, shape)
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
            NoteLine(
                notes = notes,
                collapsedLines = if (itemType == TravelItemDto.TYPE_NOTE) {
                    NOTE_LINES_COLLAPSED_ON_NOTE
                } else {
                    NOTE_LINES_COLLAPSED
                },
                color = colors.textSecondary,
            )
        }
        if (hasFooter) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 6.dp),
            ) {
                when (detail) {
                    is TravelCardDetail.Address -> DetailText(
                        text = detail.text,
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
 * The note, truncated to [collapsedLines] until it is asked for.
 *
 * **The tap exists only where it does something** (§7b): a note that already fits has nothing to
 * reveal, so `hasVisualOverflow` — read while collapsed, since expanding makes it false — is what
 * decides whether there is an affordance at all.
 *
 * **The tap is the text's own bounds, which is under 48 dp on a one-line note, and that is the
 * owner's call to follow the mock.** The mock puts its handler on the note alone; the alternatives
 * were a card-wide tap or a chevron button, and both were declined. It is recorded rather than
 * quietly shipped because CLAUDE.md's 48 dp bar is otherwise unconditional — a later reader finding
 * a 19 dp target here should know it was chosen, not missed. What makes it defensible: the target is
 * the full width of the card, and no invisible box could grow it vertically without covering the
 * title above and the address below.
 *
 * `rememberSaveable` rather than `remember`, and it needs no key: a `LazyColumn` scopes saveable
 * state to its item key already, so this survives being scrolled away and back, and rotation with
 * it. Reading [expanded] in the clickable's condition is what keeps a restored-expanded note
 * collapsible — its first layout never overflows, so overflow alone would strand it open.
 */
@Composable
private fun NoteLine(notes: String, collapsedLines: Int, color: Color) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var overflows by remember(notes) { mutableStateOf(false) }

    Text(
        text = notes,
        fontSize = 13.sp,
        lineHeight = 18.8.sp,
        color = color,
        maxLines = if (expanded) Int.MAX_VALUE else collapsedLines,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { if (!expanded) overflows = it.hasVisualOverflow },
        modifier = Modifier
            .padding(top = 4.dp)
            .then(
                if (overflows || expanded) {
                    Modifier.clickable { expanded = !expanded }
                } else {
                    Modifier
                },
            ),
    )
}

/** A transit leg's two ends. **No arrow unless both are known** — see [TravelCardDetail.Route]. */
@Composable
private fun RouteLine(route: TravelCardDetail.Route, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        if (route.from != null) {
            DetailText(
                text = route.from,
                color = colors.textTertiary,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        if (route.from != null && route.to != null) {
            DetailText(
                text = "→",
                // Dimmer than the ends it joins: it is punctuation between two facts, and at the
                // same weight it competes with the place names for the eye.
                color = colors.travelChipBorder,
                modifier = Modifier.padding(horizontal = 5.dp),
            )
        }
        if (route.to != null) {
            DetailText(
                text = route.to,
                color = colors.textTertiary,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

/** The mono detail line's one styling, so an address and a route cannot drift apart. */
@Composable
private fun DetailText(text: String, color: Color, modifier: Modifier = Modifier) {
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
