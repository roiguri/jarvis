package com.jarvis.app.ui.apps.travel

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.jarvis.app.R
import com.jarvis.app.data.apps.TravelItemDto
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * What a category draws with, kept apart from *which* colour — [TravelCategoryFamily] is the
 * pure, testable half; the actual [androidx.compose.ui.graphics.Color] only exists once a
 * theme is in scope.
 */
enum class TravelCategoryFamily { FOOD, SIGHTS, OUTDOORS, TRANSIT, NEUTRAL }

data class TravelCategoryGlyph(@DrawableRes val icon: Int, val family: TravelCategoryFamily)

/**
 * A place's own category wins; an unclassified place falls back to what its item type already
 * says about it, since `transit` and `lodging` are category values in their own right.
 *
 * **An ordinary place with no category resolves to `other`, not to nothing.** The two say the
 * same thing — the classifier could not place this — and no reader can tell "looked and gave
 * up" from "never looked". Drawing them alike is honest; drawing one of them as a hole in the
 * row is a distinction the payload does not actually support.
 *
 * A **note** still carries no badge, because it is not a place at all and has no kind to name.
 */
fun resolveBadge(itemType: String, category: String?): String? =
    category ?: when (itemType) {
        TravelItemDto.TYPE_TRANSIT, TravelItemDto.TYPE_LODGING -> itemType
        TravelItemDto.TYPE_NOTE -> null
        else -> CATEGORY_OTHER
    }

private const val CATEGORY_OTHER = "other"

private val CATEGORY_GLYPHS: Map<String, TravelCategoryGlyph> = mapOf(
    "restaurant" to TravelCategoryGlyph(R.drawable.ic_travel_cat_restaurant, TravelCategoryFamily.FOOD),
    "cafe" to TravelCategoryGlyph(R.drawable.ic_travel_cat_cafe, TravelCategoryFamily.FOOD),
    "dessert" to TravelCategoryGlyph(R.drawable.ic_travel_cat_dessert, TravelCategoryFamily.FOOD),
    "bar" to TravelCategoryGlyph(R.drawable.ic_travel_cat_bar, TravelCategoryFamily.FOOD),
    "market" to TravelCategoryGlyph(R.drawable.ic_travel_cat_market, TravelCategoryFamily.FOOD),
    "sights" to TravelCategoryGlyph(R.drawable.ic_travel_cat_sights, TravelCategoryFamily.SIGHTS),
    "outdoors" to TravelCategoryGlyph(R.drawable.ic_travel_cat_outdoors, TravelCategoryFamily.OUTDOORS),
    "shopping" to TravelCategoryGlyph(R.drawable.ic_travel_cat_shopping, TravelCategoryFamily.SIGHTS),
    "transit" to TravelCategoryGlyph(R.drawable.ic_travel_cat_transit, TravelCategoryFamily.TRANSIT),
    "lodging" to TravelCategoryGlyph(R.drawable.ic_travel_cat_lodging, TravelCategoryFamily.NEUTRAL),
    "other" to TravelCategoryGlyph(R.drawable.ic_travel_cat_other, TravelCategoryFamily.NEUTRAL),
)

/** No fallback to a default glyph: an unrecognised badge value has nothing honest to draw,
 * so it draws nothing, the same rule [resolveBadge] already follows one step up. */
fun categoryGlyph(badge: String?): TravelCategoryGlyph? = badge?.let { CATEGORY_GLYPHS[it] }

/**
 * A family's ink and its tint. Shared so the rail dot beside an item and the chip on it are the
 * same colour by construction — two lookups would be two chances to disagree.
 *
 * A family that has no colour of its own resolves to the neutral ink, which is also what an
 * item with no category at all takes: the payload can carry a place the classifier could not
 * place, and it still needs a dot, since the dot is what the rail's connector joins.
 */
@Composable
fun categoryColors(family: TravelCategoryFamily?): Pair<Color, Color> {
    val colors = LocalJarvisColors.current
    return when (family) {
        TravelCategoryFamily.FOOD -> colors.travelCategoryFoodFg to colors.travelCategoryFoodSurface
        TravelCategoryFamily.SIGHTS -> colors.travelCategorySightsFg to colors.travelCategorySightsSurface
        TravelCategoryFamily.OUTDOORS -> colors.success to colors.travelCategoryOutdoorsSurface
        TravelCategoryFamily.TRANSIT -> MaterialTheme.colorScheme.primary to colors.travelCategoryTransitSurface
        TravelCategoryFamily.NEUTRAL, null -> colors.iconPrimary to colors.chipBackground
    }
}

private val ICON_CHIP_SIZE = 26.dp
private val ICON_CHIP_RADIUS = 8.dp
private val ICON_SIZE = 15.dp

/**
 * The category badge: a tinted rounded square with the glyph inside, or nothing at all when
 * [resolveBadge] has nothing to say — an absent badge is a layout case, not a missing asset.
 */
@Composable
fun TravelCategoryIcon(itemType: String, category: String?, modifier: Modifier = Modifier) {
    val glyph = categoryGlyph(resolveBadge(itemType, category)) ?: return
    val (foreground, background) = categoryColors(glyph.family)
    Box(
        modifier = modifier
            .size(ICON_CHIP_SIZE)
            .clip(RoundedCornerShape(ICON_CHIP_RADIUS))
            .background(background),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(glyph.icon),
            // Decorative: the item's own title carries the meaning, this is a supporting mark.
            contentDescription = null,
            tint = foreground,
            modifier = Modifier.size(ICON_SIZE),
        )
    }
}
