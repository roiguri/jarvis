package com.jarvis.app.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.data.live.LiveState
import com.jarvis.app.data.live.LiveUiState
import com.jarvis.app.ui.components.TouchTargetBox
import com.jarvis.app.ui.theme.LocalJarvisColors
import kotlinx.coroutines.delay

/** Header-only projection of [LiveUiState] so root navigation never recomposes on mic/caption ticks. */
data class LiveCallChipModel(
    val isActive: Boolean,
    val state: LiveState,
    val callStartedAtMillis: Long,
    val idleSecondsLeft: Int?,
    val onHold: Boolean,
    val muted: Boolean,
) {
    companion object {
        fun from(ui: LiveUiState): LiveCallChipModel = LiveCallChipModel(
            isActive = ui.isActive,
            state = ui.state,
            callStartedAtMillis = ui.callStartedAtMillis,
            idleSecondsLeft = ui.idleSecondsLeft,
            onHold = ui.onHold,
            muted = ui.muted,
        )
    }
}

/** The active Live call as the headers see it, and how to get back to it. */
data class LiveCallChipState(val ui: LiveCallChipModel, val onOpenLive: () -> Unit)

/**
 * Provided once at the nav root, so a header can show the chip without reaching into the
 * container. `null` (or an inactive call) draws nothing.
 */
val LocalLiveCall = compositionLocalOf<LiveCallChipState?> { null }

/**
 * Compact "● Live · 2:14" pill a header wears while a Live call runs; a tap opens the Live
 * screen. It carries no hang-up: ending a call from a header was one mis-tap away from
 * returning to it, and the Live screen and the call notification both hang up already.
 */
@Composable
fun LiveCallChip(modifier: Modifier = Modifier) {
    val call = LocalLiveCall.current ?: return
    val ui = call.ui
    if (!ui.isActive) return
    val colors = LocalJarvisColors.current

    val showElapsed = ui.callStartedAtMillis > 0 &&
        ui.idleSecondsLeft == null &&
        !ui.onHold &&
        !ui.muted
    val elapsed by produceState(initialValue = "", ui.callStartedAtMillis, showElapsed) {
        if (!showElapsed) {
            value = ""
            return@produceState
        }
        while (true) {
            value = formatElapsed(System.currentTimeMillis() - ui.callStartedAtMillis)
            delay(1_000)
        }
    }
    val dotColor = when {
        ui.idleSecondsLeft != null || ui.muted || ui.onHold -> colors.warning
        ui.state == LiveState.THINKING -> MaterialTheme.colorScheme.primary
        ui.state == LiveState.RECONNECTING || ui.state == LiveState.CONNECTING -> colors.textTertiary
        else -> colors.success
    }
    val label = when {
        ui.idleSecondsLeft != null -> "Live · ending in ${ui.idleSecondsLeft} s"
        ui.onHold -> "Live · on hold"
        ui.muted -> "Live · muted"
        elapsed.isNotEmpty() -> "Live · $elapsed"
        else -> "Live"
    }

    TouchTargetBox(
        onClick = call.onOpenLive,
        modifier = modifier.semantics { contentDescription = "Return to Live call, $label" },
    ) { ripple ->
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .then(ripple)
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, colors.borderCard, RoundedCornerShape(999.dp))
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
        }
    }
}

internal fun formatElapsed(millis: Long): String {
    val total = (millis.coerceAtLeast(0) / 1000).toInt()
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
