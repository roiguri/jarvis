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

private val CARD_SHAPE = RoundedCornerShape(16.dp)
private val CARD_BORDER_WIDTH = 1.dp
private val NOTE_MAX_LINES = 2

/**
 * The card both tabs draw — the timeline places it in a row beside [TravelTimeColumn] and its
 * connector, the wishlist (not built yet) will place it full width, and this file knows about
 * neither: it takes an item's own content and nothing about where the item sits in a day.
 *
 * `itemType` stays a parameter rather than being resolved away here, because the transit and
 * note shapes this card does not draw yet both branch on it — adding those branches later
 * costs no seam change, only new `when` arms.
 */
@Composable
fun TravelPlaceCard(
    itemType: String,
    title: String,
    notes: String?,
    place: TravelPlaceDto?,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val mapsTarget = resolveMapsTarget(place?.mapsUrl, place?.lat, place?.lng)
    val hasFooter = place?.address != null || mapsTarget != null

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(CARD_SHAPE)
            .background(MaterialTheme.colorScheme.surface)
            .border(CARD_BORDER_WIDTH, colors.borderCard, CARD_SHAPE)
            .padding(start = 14.dp, top = 12.dp, end = 14.dp, bottom = 14.dp),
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
