package com.jarvis.app.ui.apps.travel

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.data.apps.TravelPlaceDto
import com.jarvis.app.data.apps.TravelWishlistGroupDto
import com.jarvis.app.data.apps.TravelWishlistItemDto
import com.jarvis.app.ui.components.TabRail
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * A saved place, with the category it was filed under lifted out of its group.
 *
 * The payload groups the wishlist and this screen does not, so the group is flattened away and
 * the category rides along on each entry — which is what lets one list be filtered in place
 * rather than navigated into.
 */
data class TravelWishlistEntry(val item: TravelWishlistItemDto, val category: String)

/** One chip on the filter strip. A null [category] is the `All` chip, which excludes nothing. */
data class TravelWishlistFilter(val category: String?, val label: String, val count: Int)

/**
 * One tab on the city rail, and **three cases rather than a nullable city**.
 *
 * A nullable string cannot tell *everything* from *the ones filed nowhere* — both would be
 * `null`, and the rail needs both at once. Written as a closed set, the third state cannot be
 * confused with the first and no combination of fields can express a tab that is two of them.
 */
sealed interface TravelWishlistBucket {
    val label: String

    /** Every save, the placeless included. Leads the rail, as the strip's own `All` chip does. */
    data object All : TravelWishlistBucket {
        override val label = "All"
    }

    data class City(val city: String) : TravelWishlistBucket {
        override val label get() = city
    }

    /** The saves carrying no city at all — an intention with no place yet, not a gap. */
    data object Placeless : TravelWishlistBucket {
        override val label = "Anywhere"
    }
}

/**
 * The city tabs, or **none at all**.
 *
 * **The rail exists when two of its tabs would narrow to different things, and the test is not
 * "two cities".** `All` narrows nothing by construction, so a trip whose every save is in one
 * city gives `All` and that city the same list — a control that cannot change what you see, which
 * is the dead affordance §7b forbids. But **one city beside some placeless saves is three
 * different lists**, and counting cities alone would hide the rail and leave those saves
 * unreachable on their own. So what is counted is the groups that actually hold something.
 * Most trips have one city and nothing placeless, and draw no rail at all.
 *
 * **`All` leads and `Anywhere` trails, which is not where the mock put the placeless ones.** The
 * mock led with them, so no tab showed the whole list and the least-filed saves outranked a view
 * of everything. Ordered this way the rail reads widest-first, and `Anywhere` appears only when
 * something is actually in it.
 *
 * Cities sit between, in case-insensitive alphabetical order — **alphabetical, not by count**,
 * since a rail that reorders itself as the list changes moves the tab you were about to press.
 *
 * **Cities are compared as sent, never folded.** The value is the owner's grouping override where
 * one exists and Google's locality otherwise, so `Lisbon` and `Lisboa` are two tabs. Deciding they
 * are one would be the client guessing at an equivalence nobody gave it.
 */
fun wishlistBuckets(entries: List<TravelWishlistEntry>): List<TravelWishlistBucket> {
    val cities = entries.mapNotNull { it.item.city }.distinct()
    val hasPlaceless = entries.any { it.item.city == null }
    if (cities.size + (if (hasPlaceless) 1 else 0) < 2) return emptyList()
    return listOf(TravelWishlistBucket.All) +
        cities.sortedBy { it.lowercase() }.map { TravelWishlistBucket.City(it) } +
        (if (hasPlaceless) listOf(TravelWishlistBucket.Placeless) else emptyList())
}

/**
 * The saves one tab holds.
 *
 * A null bucket — no rail drawn at all — and [TravelWishlistBucket.All] share a branch: whether
 * the rail exists changes what is *shown*, never what is *held*.
 */
fun filterByBucket(
    entries: List<TravelWishlistEntry>,
    bucket: TravelWishlistBucket?,
): List<TravelWishlistEntry> = when (bucket) {
    null, TravelWishlistBucket.All -> entries
    TravelWishlistBucket.Placeless -> entries.filter { it.item.city == null }
    is TravelWishlistBucket.City -> entries.filter { it.item.city == bucket.city }
}

/**
 * Where the category filter lands after the city changes: **kept if the new city has it, `All`
 * otherwise**.
 *
 * Dropping it every time would undo a choice the reader did not revisit; keeping it blindly would
 * open a city on a category it holds none of, and since a chip only exists where it has entries,
 * that state cannot be shown honestly — the strip would have no chip matching the list.
 *
 * Returns an index into the new city's own [wishlistFilters], so `0` is its `All`.
 */
fun categoryIndexAfterBucketChange(
    filters: List<TravelWishlistFilter>,
    category: String?,
): Int = filters.indexOfFirst { it.category == category }.takeIf { it >= 0 } ?: 0

/**
 * The order categories appear in, and it is **not alphabetical**: it walks food and drink, then
 * the things you go and see, then the practical ones.
 *
 * **This is the agent's own `CATEGORIES` tuple, in its order** — `tools/travel/places.py`. DG2
 * enumerates the same eleven and took them from there, so this agrees with the taxonomy's source
 * rather than with a design preference. A category the agent adds shows up here as an `other`
 * until this list learns it, which is the honest failure rather than a silent drop.
 */
private val CATEGORY_ORDER = listOf(
    "restaurant", "cafe", "dessert", "bar", "market",
    "sights", "outdoors", "shopping",
    "lodging", "transit", "other",
)

/**
 * What each chip is called. **The agent sends keys, never display strings** — its `CATEGORIES`
 * is a bare tuple, and the only label it does send (`type_label`) is one Google place's own
 * descriptor, not a category name. So the words are the design's, and these are its `CAT` label
 * map verbatim.
 *
 * **Two are not the design's, because it supplies neither** — the same two glyphs DG2 had to
 * decide on its own: `lodging` takes the design's own word for that glyph (`stay`), and `other`
 * takes DG2's own capitalised `Other`, the group `unsorted` folds into.
 */
private val CATEGORY_LABELS = mapOf(
    "restaurant" to "Restaurant",
    "cafe" to "Cafe",
    "dessert" to "Dessert",
    "bar" to "Bar",
    "market" to "Market",
    "sights" to "Sights",
    "outdoors" to "Outdoors",
    "shopping" to "Shopping",
    "lodging" to "Stay",
    "transit" to "Transit",
    "other" to "Other",
)

private const val CATEGORY_OTHER = "other"

/**
 * The synthetic heading the agent may send for a place its classifier could not file.
 * **Folded into `other` here**, because both mean *we do not know* and no reader can tell
 * *looked and gave up* from *never looked* — DG2's own ruling, applied at the boundary so
 * nothing downstream has to know there were ever two words for one thing.
 */
private const val CATEGORY_UNSORTED = "unsorted"

/**
 * The payload's groups as one list, **ordered by title**.
 *
 * Not the payload's own order, and not `priority` — that waits for `P25.17`, since sorting by it
 * is only honest if it encodes the owner's own ranking rather than something inferred. Title
 * needs no such question answered and is explainable on sight.
 *
 * A category the strip does not know is folded to `other` rather than dropped: the place is
 * real and the classifier's opinion of it is not worth losing an entry over.
 */
fun flattenWishlist(groups: List<TravelWishlistGroupDto>): List<TravelWishlistEntry> = groups
    .flatMap { group ->
        val category = normaliseCategory(group.category)
        group.items.map { TravelWishlistEntry(it, category) }
    }
    .sortedBy { it.item.title.lowercase() }

private fun normaliseCategory(category: String): String {
    val lower = category.lowercase()
    return when {
        lower == CATEGORY_UNSORTED -> CATEGORY_OTHER
        lower in CATEGORY_LABELS -> lower
        else -> CATEGORY_OTHER
    }
}

/**
 * `All` plus one chip per category actually present, in [CATEGORY_ORDER], each with its count.
 *
 * **Only categories present get a chip**, which is what makes an active filter always non-empty
 * — so this screen has no "nothing matches" state to draw, and its one empty state is the
 * honest one: nothing saved at all.
 */
fun wishlistFilters(entries: List<TravelWishlistEntry>): List<TravelWishlistFilter> {
    if (entries.isEmpty()) return emptyList()
    val counts = entries.groupingBy { it.category }.eachCount()
    val present = CATEGORY_ORDER.filter { counts.containsKey(it) }.map {
        TravelWishlistFilter(it, CATEGORY_LABELS.getValue(it), counts.getValue(it))
    }
    return listOf(TravelWishlistFilter(null, "All", entries.size)) + present
}

/** The list a chip narrows to. A null [category] is `All`, which narrows nothing. */
fun filterWishlist(
    entries: List<TravelWishlistEntry>,
    category: String?,
): List<TravelWishlistEntry> =
    if (category == null) entries else entries.filter { it.category == category }

private val FILTER_CHIP_HEIGHT = 34.dp

/** CLAUDE.md's floor, named where it is spent rather than left as a bare number. */
private val MIN_TOUCH_TARGET = 48.dp
private val FILTER_ICON_SIZE = 15.dp
private const val INACTIVE_ICON_ALPHA = 0.72f
private const val ACTIVE_BORDER_ALPHA = 0.34f
private const val ACTIVE_COUNT_ALPHA = 0.62f
private val CARD_GAP = 9.dp
private val LIST_PADDING = 14.dp
private val LIST_BOTTOM_SPACE = 24.dp

/**
 * The wishlist tab: one scrolling list of saved places under a strip that narrows it in place.
 *
 * **Filtering happens here, not on another screen** — there is no drill-in, so this tab owns no
 * back control of its own and the system back still leaves the app, exactly as it did before the
 * tab existed.
 *
 * **The cards are [TravelPlaceCard] with no wishlist parameter at all.** The timeline supplies
 * the time column and connector *around* that card rather than inside it, so placing the same
 * card in a flat list needs nothing stripped out — if it had, `M14.3` would have got the seam
 * wrong and this is where that would have shown up.
 */
@Composable
fun TravelWishlist(groups: List<TravelWishlistGroupDto>, modifier: Modifier = Modifier) {
    val entries = remember(groups) { flattenWishlist(groups) }
    val buckets = remember(entries) { wishlistBuckets(entries) }

    var bucketIndex by rememberSaveable(buckets.size) { mutableStateOf(0) }
    val bucket = buckets.getOrNull(bucketIndex)

    // Everything below the rail is the open city's, which is why this is the list the chips are
    // counted over: a count spanning cities you are not looking at describes a list you cannot
    // see.
    val inBucket = remember(entries, bucket) { filterByBucket(entries, bucket) }
    val filters = remember(inBucket) { wishlistFilters(inBucket) }

    var selected by rememberSaveable(entries.size) { mutableStateOf(0) }
    val category = filters.getOrNull(selected)?.category
    val shown = remember(inBucket, category) { filterWishlist(inBucket, category) }

    if (entries.isEmpty()) {
        WishlistEmpty(modifier = modifier.fillMaxSize())
        return
    }

    Column(modifier = modifier.fillMaxSize()) {
        if (buckets.isNotEmpty()) {
            TabRail(
                labels = buckets.map { it.label },
                selectedIndex = bucketIndex,
                onSelect = { index ->
                    // Read the category off the strip being left, then re-find it in the strip
                    // being entered — the index means nothing across two cities with different
                    // chips, and carrying it over would land on whichever category happened to
                    // sit in that slot.
                    val keeping = filters.getOrNull(selected)?.category
                    val next = filterByBucket(entries, buckets[index])
                    selected = categoryIndexAfterBucketChange(wishlistFilters(next), keeping)
                    bucketIndex = index
                },
            )
        }
        TravelChipStrip(
            items = filters,
            selectedIndex = selected,
            gap = 6.dp,
            // No vertical padding here or on the strip: a chip's 48 dp touch box is ~7 dp taller
            // than the pill on each side, so it already draws most of the row's clear space. The
            // two outer values are what remains of the design's 12 dp above and 13 dp below once
            // that slack is counted — spending the original figures on top of it made the row
            // 14 dp taller than drawn. Same rule the untimed pill's own row states.
            contentPadding = PaddingValues(horizontal = LIST_PADDING),
            modifier = Modifier.padding(top = 5.dp, bottom = 6.dp),
        ) { filter, index, isSelected ->
            FilterChip(filter = filter, selected = isSelected, onClick = { selected = index })
        }
        HorizontalDivider(color = LocalJarvisColors.current.borderDivider)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = LIST_PADDING,
                top = LIST_PADDING,
                end = LIST_PADDING,
                bottom = LIST_BOTTOM_SPACE,
            ),
            verticalArrangement = Arrangement.spacedBy(CARD_GAP),
        ) {
            items(shown, key = { it.item.wishlistId }) { entry ->
                TravelPlaceCard(
                    // A saved place is a place. Its category comes from the group and wins over
                    // the item type in [resolveBadge] anyway, so this only decides the fallback.
                    itemType = "place",
                    title = entry.item.title,
                    notes = entry.item.notes,
                    place = TravelPlaceDto(
                        address = entry.item.address,
                        mapsUrl = entry.item.mapsUrl,
                        lat = entry.item.lat,
                        lng = entry.item.lng,
                        category = entry.category,
                        typeLabel = entry.item.typeLabel,
                    ),
                )
            }
        }
    }
}

/**
 * A filter chip: the category's glyph inline with its name and count, on the category's own tint
 * when it is the one selected.
 *
 * **Selection is the category's own colour, not one neutral highlight for all of them** — which
 * is why the day strip's solid dark fill is not reused here. A day chip marks *where you are* and
 * there is only ever one such place; a filter marks *what is showing*, and letting it wear the
 * tint its cards already wear ties the strip to the list below it. Inactive chips dim only the
 * glyph, so the row still reads as a set of categories rather than as a set of buttons.
 */
@Composable
private fun FilterChip(
    filter: TravelWishlistFilter,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalJarvisColors.current
    val glyph = filter.category?.let { categoryGlyph(it) }
    val (foreground, tint) = categoryColors(glyph?.family)
    val isAll = filter.category == null

    val background = when {
        !selected -> MaterialTheme.colorScheme.surface
        isAll -> colors.chipBackground
        else -> tint
    }
    val borderColor = when {
        !selected -> colors.travelChipBorder
        isAll -> colors.travelUndatedBorder
        else -> foreground.copy(alpha = ACTIVE_BORDER_ALPHA)
    }
    val labelColor = when {
        !selected -> colors.iconPrimary
        isAll -> MaterialTheme.colorScheme.onBackground
        else -> foreground
    }
    val countColor = when {
        !selected -> colors.textTertiary
        isAll -> colors.textSecondary
        else -> foreground.copy(alpha = ACTIVE_COUNT_ALPHA)
    }

    val interactions = remember { MutableInteractionSource() }

    // The pill draws 34 dp and the strip is a row, so the shortfall is vertical only: an unpainted
    // box takes the tap and the ripple is put back on the clipped shape. Growing the pill to 48 dp
    // instead would make the filter row heavier than the cards it narrows.
    Box(
        modifier = Modifier
            .clickable(interactionSource = interactions, indication = null, onClick = onClick)
            .heightIn(min = MIN_TOUCH_TARGET)
            .wrapContentHeight(Alignment.CenterVertically),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .heightIn(min = FILTER_CHIP_HEIGHT)
                .clip(RoundedCornerShape(percent = 50))
                .background(background)
                .border(1.dp, borderColor, RoundedCornerShape(percent = 50))
                .indication(interactions, ripple())
                .padding(
                    start = if (glyph != null) 9.dp else 12.dp,
                    end = if (glyph != null) 11.dp else 12.dp,
                ),
        ) {
            if (glyph != null) {
                Icon(
                    painter = painterResource(glyph.icon),
                    // Decorative: the chip's own label already names the category.
                    contentDescription = null,
                    tint = if (selected) foreground else foreground.copy(alpha = INACTIVE_ICON_ALPHA),
                    modifier = Modifier.size(FILTER_ICON_SIZE),
                )
            }
            Text(
                text = filter.label,
                fontSize = 13.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.15).sp,
                color = labelColor,
                maxLines = 1,
            )
            Text(
                text = filter.count.toString(),
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                color = countColor,
                maxLines = 1,
            )
        }
    }
}

/**
 * Nothing saved yet.
 *
 * **Title and subtitle alone, with no control and no dashed panel** — unlike the empty *day*,
 * which needs its dashed border to say *deliberately empty* rather than *failed to load*. Here
 * the tab was reached on purpose and the strip above it is gone, so the absence is already
 * unambiguous and a border would be arguing a point nobody is making.
 *
 * The copy says where saves come from, because on this screen there is nothing to press that
 * would make one — the only way in is chat.
 */
@Composable
private fun WishlistEmpty(modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    Column(
        modifier = modifier.padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "Nothing saved yet",
            fontSize = 15.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-0.2).sp,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
        )
        Text(
            text = "Places you save in chat land here until they have a time.",
            fontSize = 13.5.sp,
            lineHeight = 20.25.sp,
            color = colors.textTertiary,
            textAlign = TextAlign.Center,
            overflow = TextOverflow.Visible,
            modifier = Modifier.fillMaxWidth().padding(top = 5.dp),
        )
    }
}
