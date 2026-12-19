package com.jarvis.app.ui.live

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.data.live.LiveState
import com.jarvis.app.data.live.LiveUiState
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * Slim (~36dp) "Return to Live" bar pinned below the status bar at [com.jarvis.app.ui.navigation.JarvisNavHost]
 * root whenever a Live voice session is active while the user is browsing Chat, Search, Settings,
 * or Apps. (Upgraded to a draggable Mini Jarvis Visor PiP in Post-MVP Slice 7.)
 */
@Composable
fun ReturnToLiveBar(
    ui: LiveUiState,
    onReturnToLive: () -> Unit,
    onEndLive: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val view = LocalView.current
    val dotColor = when {
        ui.muted || ui.onHold -> colors.warning
        ui.state == LiveState.SPEAKING -> colors.warning
        ui.state == LiveState.THINKING -> MaterialTheme.colorScheme.primary
        else -> colors.success
    }
    val statusText = when {
        ui.idleSecondsLeft != null -> "Ending in ${ui.idleSecondsLeft} s"
        ui.onHold -> "On hold"
        ui.muted -> "Muted"
        ui.state == LiveState.SPEAKING -> "Speaking"
        ui.state == LiveState.THINKING -> "Thinking…"
        ui.state == LiveState.RECONNECTING -> "Reconnecting…"
        else -> "Listening"
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.inverseSurface)
            .windowInsetsPadding(WindowInsets.statusBars)
            .height(36.dp)
            .clickable(onClick = onReturnToLive)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Text(
                text = "Return to Live · $statusText",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.inverseOnSurface,
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(MaterialTheme.colorScheme.error)
                .clickable {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onEndLive()
                }
                .padding(horizontal = 10.dp, vertical = 3.dp),
        ) {
            Text(
                text = "End",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onError,
            )
        }
    }
}
