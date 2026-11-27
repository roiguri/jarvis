package com.jarvis.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The floor on every docked bar's content region — **the app's 48dp touch-target minimum**, which
 * is also the tallest control any bar lays out (a back button, a menu button, the launcher mark).
 * A bar whose content is shorter grows up to meet it rather than sitting lower than its neighbour.
 */
val TOP_BAR_CONTENT_HEIGHT = 48.dp

/** Above and below the content region. Symmetric, so the content sits on the bar's centre line. */
private val TOP_BAR_VERTICAL_PADDING = 6.dp

val TOP_BAR_START_PADDING = 10.dp
private val TOP_BAR_END_PADDING = 10.dp

/**
 * The canvas the launcher mark is drawn on in the chat's bar.
 *
 * Sized to sit inside [TOP_BAR_CONTENT_HEIGHT] rather than to set it — it used to be the other way
 * round, which is how the chat's bar ended up 13dp taller than every app's. The drawable is
 * opaque, its ground matching the window paper, and the figure is inset within the canvas (the
 * adaptive-icon safe zone), so roughly a third of this canvas is plain paper margin and the
 * face reads smaller than the number.
 */
val MARK_CANVAS = 46.dp

val TOP_BAR_TITLE_SIZE = 21.sp

/**
 * The housing every bar docked at the top of a screen shares: height, window-inset handling, and
 * horizontal padding. What differs per bar — its content, its background tint, whether it draws a
 * hairline — are the three things exposed here.
 *
 * **Height is shared by construction, not by each bar's content happening to measure the same.**
 * That distinction is the entire reason this exists: [TOP_BAR_CONTENT_HEIGHT] plus the vertical
 * padding fixes every bar at one height, so swapping one for another — or pushing a screen that
 * wears a different one — never shifts the content beneath it. `heightIn`, never a hard `height`,
 * so content taller than the floor still cannot be clipped down to fit.
 *
 * *This is what a bar drifting looks like:* the app header once laid itself out independently and
 * came to 59dp against the chat bar's 72dp, so every push into an app jumped the page 13dp and
 * slid the leading control 6dp sideways. Nothing was wrong with either bar on its own.
 *
 * The inset padding is `safeDrawing`, TOP and HORIZONTAL only, never `statusBars`: the app draws
 * edge-to-edge, and in LANDSCAPE the status bar and the selfie-camera cutout move to the side,
 * where a top-only inset leaves content running underneath them.
 *
 * [topBarSurface] is applied before the inset and padding, at the bar's full un-padded bounds, so
 * the fill and hairline span the screen edge to edge regardless of how far the content is inset.
 */
@Composable
fun TopBar(
    modifier: Modifier = Modifier,
    backgroundColor: Color = MaterialTheme.colorScheme.background,
    hairline: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .topBarSurface(color = backgroundColor, hairline = hairline)
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            )
            .padding(
                start = TOP_BAR_START_PADDING,
                end = TOP_BAR_END_PADDING,
                top = TOP_BAR_VERTICAL_PADDING,
                bottom = TOP_BAR_VERTICAL_PADDING,
            )
            .heightIn(min = TOP_BAR_CONTENT_HEIGHT),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        content = content,
    )
}
