package com.jarvis.app.ui.apps.collections

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** How far above the floating controls the fade starts, so the list is already thinning by them. */
private val FADE_REACH = 28.dp

/** Slack, in px, between how much of the end is hidden and how much the padding grew. */
private const val GROWTH_TOLERANCE_PX = 4

/**
 * The row of a just-added item, found and brought into view. [rowHeightPx] is the row's own
 * height once it has been laid out, which the scroll needs to leave room below it.
 */
class FlashTarget {
    val requester = BringIntoViewRequester()
    var rowHeightPx = 0
}

/**
 * [content] fills the area and [floating] sits over its bottom edge. **The floating part is
 * measured first and its height is handed to [content] in the same pass**, so what the content
 * reserves under it is exactly what it takes, the frame it takes it: a picker row that appears
 * never leaves the last row a frame short of clearing it, which measuring after the fact and
 * feeding the height back through state would.
 */
@Composable
internal fun FloatingBottom(
    modifier: Modifier = Modifier,
    floating: @Composable () -> Unit,
    content: @Composable (floatingHeight: Dp) -> Unit,
) {
    SubcomposeLayout(modifier = modifier) { constraints ->
        val width = constraints.maxWidth
        val floatingPlaceables = subcompose("floating", floating).map {
            it.measure(constraints.copy(minWidth = width, maxWidth = width, minHeight = 0))
        }
        val floatingHeight = floatingPlaceables.maxOfOrNull { it.height } ?: 0
        val contentPlaceables = subcompose("content") { content(floatingHeight.toDp()) }
            .map { it.measure(constraints) }
        layout(width, constraints.maxHeight) {
            contentPlaceables.forEach { it.place(0, 0) }
            floatingPlaceables.forEach { it.place(0, constraints.maxHeight - it.height) }
        }
    }
}

/**
 * A soft vertical fade from clear to the page colour behind the floating controls, so the list
 * dissolves under them rather than being cut off by their edge. It is only drawn: no pointer
 * handling at all, so a touch on the list above the controls reaches the list.
 */
@Composable
internal fun BoxScope.FloatFade(floatingHeight: Dp) {
    val page = MaterialTheme.colorScheme.background
    Box(
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .height(floatingHeight + FADE_REACH)
            .background(Brush.verticalGradient(listOf(page.copy(alpha = 0f), page))),
    )
}

/**
 * How far to scroll so the end of the list stays clear when the floating controls grow.
 *
 * [hiddenPx] is how much of the last row now sits under them. If that is about what the controls
 * grew by, the reader was at the end of the list, so it is scrolled up by that much; if it is
 * more, they were reading higher up and are left where they are. Nothing to do when none is hidden.
 */
internal fun scrollToClearGrowth(hiddenPx: Int, growthPx: Int): Int =
    if (growthPx > 0 && hiddenPx in 1..(growthPx + GROWTH_TOLERANCE_PX)) hiddenPx else 0

/**
 * Keeps the last row clear when the floating controls grow while the list is at its end. The
 * list's padding grows with them, but its scroll position does not, so without this the last
 * row would end up under the new picker.
 */
@Composable
internal fun KeepEndClear(listState: LazyListState, floatingHeight: Dp) {
    val px = with(LocalDensity.current) { floatingHeight.roundToPx() }
    var previous by remember { mutableIntStateOf(px) }
    LaunchedEffect(px) {
        val growth = px - previous
        previous = px
        if (growth <= 0) return@LaunchedEffect
        // One frame, so the list has been laid out with the larger padding before it is measured.
        withFrameNanos { }
        val info = listState.layoutInfo
        val last = info.visibleItemsInfo.lastOrNull() ?: return@LaunchedEffect
        if (last.index != info.totalItemsCount - 1) return@LaunchedEffect
        val hidden = last.offset + last.size - (info.viewportEndOffset - info.afterContentPadding)
        val delta = scrollToClearGrowth(hidden, growth)
        if (delta > 0) listState.scrollBy(delta.toFloat())
    }
}
