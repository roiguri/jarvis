package com.jarvis.app.ui.chat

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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.jarvis.app.ui.components.MARK_CANVAS
import com.jarvis.app.ui.components.TOP_BAR_START_PADDING
import com.jarvis.app.ui.components.topBarSurface

/**
 * The tallest thing any bar's content lays out today: [ChatTopBar]'s own launcher mark
 * ([MARK_CANVAS]) — its icon button and [SelectionBar]'s own icon buttons and count text are
 * all shorter. Pinning every bar's content region to this floor (see [ChatBar] below) is what
 * makes the height shared *by construction* rather than by each bar's content happening to
 * measure the same: a bar with shorter content — [SelectionBar] today — grows up to meet it
 * instead of leaving its own bar shorter than one whose content is naturally taller.
 */
private val CHAT_BAR_CONTENT_HEIGHT = MARK_CANVAS

/**
 * The housing every bar docked at the top of the chat screen shares: height, window-inset
 * handling, and horizontal padding. What differs per bar — its content, its background tint,
 * a bottom hairline or none — are the three things exposed below.
 *
 * The inset padding is `safeDrawing`, TOP and HORIZONTAL only, never `statusBars`: the app
 * draws edge-to-edge, and in LANDSCAPE the status bar and the selfie-camera cutout move to
 * the side, where a top-only inset leaves content running underneath them.
 *
 * The vertical padding (not exposed) plus [CHAT_BAR_CONTENT_HEIGHT] is what fixes the bar's
 * height: every bar reproduces the same content-to-edge distance AND the same content-region
 * floor, so swapping one bar for another never shifts the chat below it. `heightIn(min = ...)`,
 * never a hard `height(...)`, and applied to the content region only (inside the padding, so the
 * padding is never counted twice) — content taller than the floor (none exists today) still
 * cannot be clipped down to fit it.
 *
 * [topBarSurface] is applied before the inset and padding, at the bar's full un-padded bounds, so
 * the fill and hairline span the screen edge to edge regardless of how far the content inside is
 * inset. [hairline] is the one part of it a bar chooses — see that modifier for when to drop it.
 */
@Composable
fun ChatBar(
    backgroundColor: Color,
    modifier: Modifier = Modifier,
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
            .padding(start = TOP_BAR_START_PADDING, end = 10.dp, top = 6.dp, bottom = 6.dp)
            .heightIn(min = CHAT_BAR_CONTENT_HEIGHT),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        content = content,
    )
}
