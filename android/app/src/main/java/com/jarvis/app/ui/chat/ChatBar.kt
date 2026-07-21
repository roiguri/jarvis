package com.jarvis.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import com.jarvis.app.ui.components.TOP_BAR_START_PADDING

/**
 * The housing every bar docked at the top of the chat screen shares: height, window-inset
 * handling, and horizontal padding. What differs per bar — its content, its background tint,
 * a bottom hairline or none — are the three things exposed below.
 *
 * The inset padding is `safeDrawing`, TOP and HORIZONTAL only, never `statusBars`: the app
 * draws edge-to-edge, and in LANDSCAPE the status bar and the selfie-camera cutout move to
 * the side, where a top-only inset leaves content running underneath them.
 *
 * The vertical padding (not exposed) is what fixes the bar's height: every bar reproduces the
 * same content-to-edge distance, so swapping one bar for another never shifts the chat below it.
 *
 * [decoration] draws BEFORE the inset and padding are applied, at the bar's full,
 * un-padded bounds — so a hairline drawn at its bottom edge spans the whole bar, edge to edge,
 * regardless of how much the content inside is inset.
 */
@Composable
fun ChatBar(
    backgroundColor: Color,
    modifier: Modifier = Modifier,
    decoration: DrawScope.() -> Unit = {},
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(backgroundColor)
            .drawBehind(decoration)
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            )
            .padding(start = TOP_BAR_START_PADDING, end = 10.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        content = content,
    )
}
