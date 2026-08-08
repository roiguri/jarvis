package com.jarvis.app.ui.apps.travel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jarvis.app.ui.theme.LocalJarvisColors

private val DEFAULT_GAP = 9.dp
private val DEFAULT_CONTENT_PADDING = PaddingValues(horizontal = 14.dp, vertical = 6.dp)

/** Short of the chips' own height, so the rule separates them without boxing them in. */
private val DIVIDER_HEIGHT = 28.dp

/**
 * A horizontal, single-select strip that scrolls its selection into view — the day strip's
 * mechanics today, the wishlist's filter strip's later, sharing this scaffold rather than each
 * reimplementing scroll-to-selection. What differs between the two — a day chip marks *where
 * you are*, a filter chip marks *what you're excluding* — is entirely [chip]'s to draw; this
 * file never looks at what it is rendering.
 *
 * [leading] is pinned at the head and **does not scroll with the items**, which is the whole point
 * of it: a control that answers a question you have *while* sliding through the strip cannot be
 * somewhere off the left edge when you have it. It costs its own width permanently, and the strip
 * still knows nothing about what it draws.
 */
@Composable
fun <T> TravelChipStrip(
    items: List<T>,
    selectedIndex: Int,
    modifier: Modifier = Modifier,
    gap: Dp = DEFAULT_GAP,
    contentPadding: PaddingValues = DEFAULT_CONTENT_PADDING,
    leading: (@Composable () -> Unit)? = null,
    chip: @Composable (item: T, index: Int, selected: Boolean) -> Unit,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(selectedIndex, items) {
        if (selectedIndex in items.indices) listState.animateScrollToItem(selectedIndex)
    }

    if (leading == null) {
        Strip(listState, items, selectedIndex, modifier, gap, contentPadding, chip)
        return
    }

    val direction = LocalLayoutDirection.current
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.padding(start = contentPadding.calculateStartPadding(direction))) {
            leading()
        }
        VerticalDivider(
            color = LocalJarvisColors.current.borderDivider,
            modifier = Modifier.padding(horizontal = gap).height(DIVIDER_HEIGHT),
        )
        Strip(
            listState = listState,
            items = items,
            selectedIndex = selectedIndex,
            modifier = Modifier.weight(1f),
            gap = gap,
            // The head padding is already spent on the pinned control and the rule beside it;
            // spending it again here would open a gap the eye reads as a missing first chip.
            contentPadding = PaddingValues(end = contentPadding.calculateEndPadding(direction)),
            chip = chip,
        )
    }
}

@Composable
private fun <T> Strip(
    listState: LazyListState,
    items: List<T>,
    selectedIndex: Int,
    modifier: Modifier,
    gap: Dp,
    contentPadding: PaddingValues,
    chip: @Composable (item: T, index: Int, selected: Boolean) -> Unit,
) {
    LazyRow(
        state = listState,
        modifier = modifier,
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(gap),
    ) {
        itemsIndexed(items) { index, item ->
            chip(item, index, index == selectedIndex)
        }
    }
}
