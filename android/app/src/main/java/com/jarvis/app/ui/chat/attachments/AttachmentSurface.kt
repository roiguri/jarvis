package com.jarvis.app.ui.chat.attachments

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * The one fill every message-level attachment surface picks between: received gets
 * [MaterialTheme.colorScheme.surface] (white in light), sent gets [LocalJarvisColors.userBubble] (beige in light) —
 * the same role signal a sent text bubble already carries
 * ([com.jarvis.app.ui.chat.ChatComponents.MessageRow]). Centralised because each cell reaching
 * for its own role check (or its own unrelated token — `chipBackground`, a transparent fill) is
 * how a file chip, an image cell, an image grid tile, and a voice note ended up on three
 * different backgrounds despite meaning the same thing.
 */
@Composable
internal fun attachmentSurfaceFor(isOutbound: Boolean): Color =
    if (isOutbound) LocalJarvisColors.current.userBubble else MaterialTheme.colorScheme.surface
