package com.jarvis.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * A small monospace chip carrying a technical detail — the URL under verify, or
 * a "<url> · connection refused" diagnostic on a failure screen. Monospace on
 * purpose: it reads as machine detail, distinct from the body copy.
 */
@Composable
fun MonoDetailChip(
    text: String,
    modifier: Modifier = Modifier,
) {
    val jarvis = LocalJarvisColors.current
    Text(
        text = text,
        color = jarvis.textSecondary,
        fontFamily = FontFamily.Monospace,
        fontSize = 12.5.sp,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(jarvis.chipBackground)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    )
}
