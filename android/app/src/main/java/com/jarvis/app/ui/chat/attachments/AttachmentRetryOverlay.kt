package com.jarvis.app.ui.chat.attachments

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jarvis.app.ui.components.RetryGlyph
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * The uncached+offline treatment (architecture — bytes-handling decisions): a scrim over
 * whatever the cell already shows, a retry glyph while idle, an in-place spinner the moment a
 * retry is actually in flight ([spinning]) — never a bare "broken" box. Shared by
 * [ImageAttachmentCell] and [FileAttachmentCell] rather than one cell owning a copy the other
 * quietly drifts from.
 */
@Composable
internal fun AttachmentRetryOverlay(spinning: Boolean, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.chipBackground.copy(alpha = 0.9f)),
        contentAlignment = Alignment.Center,
    ) {
        if (spinning) {
            CircularProgressIndicator(color = colors.textSecondary, strokeWidth = 2.dp)
        } else {
            RetryGlyph(tint = colors.textSecondary)
        }
    }
}
