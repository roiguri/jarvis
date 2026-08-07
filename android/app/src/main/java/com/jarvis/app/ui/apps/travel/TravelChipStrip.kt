package com.jarvis.app.ui.apps.travel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val DEFAULT_GAP = 9.dp
private val DEFAULT_CONTENT_PADDING = PaddingValues(horizontal = 14.dp, vertical = 6.dp)

/**
 * A horizontal, single-select strip that scrolls its selection into view — the day strip's
 * mechanics today, the wishlist's filter strip's later, sharing this scaffold rather than each
 * reimplementing scroll-to-selection. What differs between the two — a day chip marks *where
 * you are*, a filter chip marks *what you're excluding* — is entirely [chip]'s to draw; this
 * file never looks at what it is rendering.
 */
@Composable
fun <T> TravelChipStrip(
    items: List<T>,
    selectedIndex: Int,
    modifier: Modifier = Modifier,
    gap: Dp = DEFAULT_GAP,
    contentPadding: PaddingValues = DEFAULT_CONTENT_PADDING,
    chip: @Composable (item: T, index: Int, selected: Boolean) -> Unit,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(selectedIndex, items) {
        if (selectedIndex in items.indices) listState.animateScrollToItem(selectedIndex)
    }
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
