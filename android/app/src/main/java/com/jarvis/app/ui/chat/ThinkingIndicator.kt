package com.jarvis.app.ui.chat

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jarvis.app.ui.components.OrbitCore
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * The row shown in place of a reply while a turn is running: [OrbitCore] at the resting hue and
 * rate. The elapsed-time tiers this glyph is built to take have no clock feeding them yet, so
 * every turn draws at the same hue and speed regardless of how long it runs.
 */
@Composable
fun ThinkingIndicator(modifier: Modifier = Modifier) {
    OrbitCore(
        hue = LocalJarvisColors.current.thinkingPlain,
        speed = 1f,
        modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}
