package com.jarvis.app.ui.apps.travel

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
private val NOTE_MAX_LINES = 2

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
 * `itemType` stays a parameter rather than being resolved away here, because the transit and
 * note shapes this card does not draw yet both branch on it — adding those branches later
 * costs no seam change, only new `when` arms.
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
) {
    val colors = LocalJarvisColors.current
    val mapsTarget = resolveMapsTarget(place?.mapsUrl, place?.lat, place?.lng)
    val hasFooter = place?.address != null || mapsTarget != null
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
            Text(
                text = notes,
                fontSize = 13.sp,
                lineHeight = 18.8.sp,
                color = colors.textSecondary,
                maxLines = NOTE_MAX_LINES,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        if (hasFooter) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 6.dp),
            ) {
                if (place?.address != null) {
                    Text(
                        text = place.address,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        // Centring the row centres line *boxes*, and a text's box is taller
                        // than its letters with the slack hung unevenly below the baseline —
                        // so the ink ends up above the icon it is supposedly level with.
                        // Trimming the box to the glyphs is what makes the two agree.
                        style = FLUSH_TEXT,
                        color = colors.textTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
                TravelMapsButton(mapsUrl = place?.mapsUrl, lat = place?.lat, lng = place?.lng)
            }
        }
    }
}
