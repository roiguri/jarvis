package com.jarvis.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.theme.LocalJarvisColors

/** Whether the connection to the verified server is currently live. */
enum class ConnectionHealth { Connected, Lost }

/**
 * The "Connected to <host>" pill above the sign-in form. Green dot when live,
 * amber when the connection dropped mid-flow. The dot is paired with a text
 * label — never color alone.
 */
@Composable
fun StatusChip(
    label: String,
    host: String,
    health: ConnectionHealth,
    modifier: Modifier = Modifier,
) {
    val jarvis = LocalJarvisColors.current
    val dot: Color = when (health) {
        ConnectionHealth.Connected -> jarvis.success
        ConnectionHealth.Lost -> jarvis.warning
    }
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(jarvis.chipBackground)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.foundation.Canvas(modifier = Modifier.size(7.dp)) {
            drawCircle(dot)
        }
        Text(text = label, color = jarvis.textSecondary, fontSize = 12.5.sp)
        Text(
            text = host,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f),
            fontSize = 12.5.sp,
            fontFamily = FontFamily.Monospace,
        )
    }
}
