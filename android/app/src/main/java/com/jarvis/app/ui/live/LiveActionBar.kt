package com.jarvis.app.ui.live

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.data.live.LiveAudioOption
import com.jarvis.app.data.live.LiveAudioRoute
import com.jarvis.app.ui.chat.COMPOSER_HORIZONTAL_INSET
import com.jarvis.app.ui.theme.LocalJarvisColors

/** Which bottom tray is currently expanded beneath [LiveActionBar]. */
internal enum class LiveTray {
    NONE,
    ATTACH,
    AUDIO_ROUTE,
}

/**
 * Floating composer-style Live action strip (`12.dp` horizontal inset, capsule pill, `surface`
 * fill, `1.dp` `borderInput` hairline — mirroring `ChatInputBar`).
 *
 * Every button slot has a fixed size and icon-only content so toggling Mute, switching audio
 * routes, or opening trays never shifts any button by a single pixel.
 */
@Composable
internal fun LiveActionBar(
    audioRoute: LiveAudioRoute,
    muted: Boolean,
    openTray: LiveTray,
    onToggleAttach: () -> Unit,
    onToggleAudioRoute: () -> Unit,
    onToggleMute: () -> Unit,
    onEndCall: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val plusRotation by animateFloatAsState(
        targetValue = if (openTray == LiveTray.ATTACH) 45f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "live-attach-plus",
    )

    // Exact 1:1 geometry with ChatInputBar:
    // outer padding (12dp H, 6dp V) + 24dp rounded surface pill + inner padding (6dp H, 5dp V) + 48dp row
    // => 58dp pill height, 70dp total height, + at 18dp from left, 40dp disc at 18dp+4dp from right.
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = COMPOSER_HORIZONTAL_INSET, vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, colors.borderInput, RoundedCornerShape(24.dp))
                .padding(start = 6.dp, end = 6.dp, top = 5.dp, bottom = 5.dp)
                .height(48.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 1. Far-left: `+` rotating 45° into `×` (exact 48dp slot matching ChatInputBar).
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(
                        role = Role.Button,
                        onClick = onToggleAttach,
                    )
                    .semantics {
                        contentDescription = if (openTray == LiveTray.ATTACH) "Close attachments" else "Attach"
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(
                            if (openTray == LiveTray.ATTACH) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                            else Color.Transparent,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    PlusGlyph(
                        color = if (openTray == LiveTray.ATTACH) MaterialTheme.colorScheme.primary else colors.iconPrimary,
                        modifier = Modifier
                            .size(20.dp)
                            .rotate(plusRotation),
                    )
                }
            }

            // 2. Center-left: Audio output icon + dropdown caret (opens AudioRouteSheet).
            Row(
                modifier = Modifier
                    .size(width = 56.dp, height = 48.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        if (openTray == LiveTray.AUDIO_ROUTE) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                        else Color.Transparent,
                    )
                    .clickable(
                        role = Role.Button,
                        onClick = onToggleAudioRoute,
                    )
                    .semantics { contentDescription = "Audio output" },
                horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val routeTint = if (openTray == LiveTray.AUDIO_ROUTE) {
                    MaterialTheme.colorScheme.primary
                } else {
                    colors.iconPrimary
                }
                AudioRouteGlyph(
                    route = audioRoute,
                    color = routeTint,
                    modifier = Modifier.size(21.dp),
                )
                CaretDownGlyph(
                    color = routeTint,
                    modifier = Modifier.size(8.dp),
                )
            }

            // 3. Center-right: Mute / Unmute mic icon (fixed 40dp highlight circle, zero shift on toggle).
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(
                        role = Role.Button,
                        onClick = onToggleMute,
                    )
                    .semantics { contentDescription = if (muted) "Unmute microphone" else "Mute microphone" },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(
                            if (muted) colors.destructiveSurface else Color.Transparent,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    MicGlyph(
                        muted = muted,
                        color = if (muted) MaterialTheme.colorScheme.error else colors.iconPrimary,
                        modifier = Modifier.size(21.dp),
                    )
                }
            }

            // 4. Far-right: 48dp target + 40dp red hang-up disc (exact pixel match to ChatInputBar's Live/Send disc).
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(
                        role = Role.Button,
                        onClick = onEndCall,
                    )
                    .semantics { contentDescription = "End Live session" },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.error),
                    contentAlignment = Alignment.Center,
                ) {
                    CallEndGlyph(
                        color = MaterialTheme.colorScheme.onError,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

/**
 * Google-Phone-style audio output menu tray rendered in the same bottom slot as `AttachSheet`.
 * Shows actual connected Bluetooth devices by product name (or a disabled Bluetooth row when none
 * are connected), plus Speaker and Phone earpiece, with a checkmark on the active output.
 */
@Composable
internal fun AudioRouteSheet(
    options: List<LiveAudioOption>,
    onSelect: (LiveAudioOption) -> Unit,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onDismissRequest)
    val colors = LocalJarvisColors.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .shadow(elevation = 16.dp, shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
            .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { option ->
            val fg = when {
                !option.enabled -> colors.textQuaternary
                option.selected -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurface
            }
            val iconTint = when {
                !option.enabled -> colors.textQuaternary
                option.selected -> MaterialTheme.colorScheme.primary
                else -> colors.iconPrimary
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (option.selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
                        else Color.Transparent,
                    )
                    .clickable(enabled = option.enabled) {
                        onSelect(option)
                        onDismissRequest()
                    }
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                AudioRouteGlyph(
                    route = option.route,
                    color = iconTint,
                    modifier = Modifier.size(21.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = option.label,
                        fontSize = 15.sp,
                        fontWeight = if (option.selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = fg,
                    )
                    if (!option.enabled && option.route == LiveAudioRoute.BLUETOOTH) {
                        Text(
                            text = "Not connected",
                            fontSize = 11.sp,
                            color = colors.textQuaternary,
                        )
                    }
                }
                if (option.selected) {
                    CheckGlyph(
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PlusGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val sw = size.minDimension * 0.11f
        val pad = size.minDimension * 0.14f
        val mid = size.minDimension * 0.5f
        drawLine(color, Offset(mid, pad), Offset(mid, size.height - pad), sw, StrokeCap.Round)
        drawLine(color, Offset(pad, mid), Offset(size.width - pad, mid), sw, StrokeCap.Round)
    }
}

@Composable
private fun CaretDownGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val path = Path().apply {
            moveTo(size.width * 0.12f, size.height * 0.28f)
            lineTo(size.width * 0.50f, size.height * 0.74f)
            lineTo(size.width * 0.88f, size.height * 0.28f)
            close()
        }
        drawPath(path, color = color)
    }
}

@Composable
private fun CheckGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val path = Path().apply {
            moveTo(size.width * 0.18f, size.height * 0.52f)
            lineTo(size.width * 0.42f, size.height * 0.76f)
            lineTo(size.width * 0.84f, size.height * 0.26f)
        }
        drawPath(
            path,
            color = color,
            style = Stroke(width = size.minDimension * 0.12f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
private fun AudioRouteGlyph(route: LiveAudioRoute, color: Color, modifier: Modifier = Modifier) {
    when (route) {
        LiveAudioRoute.SPEAKER -> SpeakerGlyph(color, modifier)
        LiveAudioRoute.BLUETOOTH -> BluetoothGlyph(color, modifier)
        LiveAudioRoute.EARPIECE -> PhoneHandsetGlyph(color, modifier)
    }
}

@Composable
private fun SpeakerGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val sw = size.minDimension * 0.095f
        val cone = Path().apply {
            moveTo(w * 0.12f, h * 0.37f)
            lineTo(w * 0.32f, h * 0.37f)
            lineTo(w * 0.54f, h * 0.18f)
            lineTo(w * 0.54f, h * 0.82f)
            lineTo(w * 0.32f, h * 0.63f)
            lineTo(w * 0.12f, h * 0.63f)
            close()
        }
        drawPath(cone, color = color, style = Stroke(width = sw, join = StrokeJoin.Round))
        drawArc(
            color = color,
            startAngle = -45f,
            sweepAngle = 90f,
            useCenter = false,
            topLeft = Offset(w * 0.52f, h * 0.30f),
            size = Size(w * 0.22f, h * 0.40f),
            style = Stroke(width = sw, cap = StrokeCap.Round),
        )
        drawArc(
            color = color,
            startAngle = -50f,
            sweepAngle = 100f,
            useCenter = false,
            topLeft = Offset(w * 0.58f, h * 0.18f),
            size = Size(w * 0.32f, h * 0.64f),
            style = Stroke(width = sw, cap = StrokeCap.Round),
        )
    }
}

@Composable
private fun BluetoothGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val sw = size.minDimension * 0.095f
        val path = Path().apply {
            moveTo(w * 0.28f, h * 0.30f)
            lineTo(w * 0.72f, h * 0.68f)
            lineTo(w * 0.48f, h * 0.88f)
            lineTo(w * 0.48f, h * 0.12f)
            lineTo(w * 0.72f, h * 0.32f)
            lineTo(w * 0.28f, h * 0.70f)
        }
        drawPath(
            path,
            color = color,
            style = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
private fun PhoneHandsetGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val sw = size.minDimension * 0.095f
        val path = Path().apply {
            moveTo(w * 0.24f, h * 0.16f)
            lineTo(w * 0.38f, h * 0.16f)
            lineTo(w * 0.44f, h * 0.34f)
            lineTo(w * 0.34f, h * 0.42f)
            quadraticTo(w * 0.42f, h * 0.58f, w * 0.58f, h * 0.66f)
            lineTo(w * 0.66f, h * 0.56f)
            lineTo(w * 0.84f, h * 0.62f)
            lineTo(w * 0.84f, h * 0.76f)
            quadraticTo(w * 0.84f, h * 0.86f, w * 0.72f, h * 0.84f)
            quadraticTo(w * 0.26f, h * 0.74f, w * 0.16f, h * 0.28f)
            quadraticTo(w * 0.14f, h * 0.16f, w * 0.24f, h * 0.16f)
            close()
        }
        drawPath(path, color = color, style = Stroke(width = sw, join = StrokeJoin.Round))
    }
}

@Composable
private fun MicGlyph(muted: Boolean, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val sw = size.minDimension * 0.095f
        // Capsule body
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.36f, h * 0.14f),
            size = Size(w * 0.28f, h * 0.42f),
            cornerRadius = CornerRadius(w * 0.14f, w * 0.14f),
            style = Stroke(width = sw),
        )
        // U-cradle
        drawArc(
            color = color,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(w * 0.24f, h * 0.34f),
            size = Size(w * 0.52f, h * 0.36f),
            style = Stroke(width = sw, cap = StrokeCap.Round),
        )
        // Stem + base
        drawLine(color, Offset(w * 0.50f, h * 0.70f), Offset(w * 0.50f, h * 0.86f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.36f, h * 0.86f), Offset(w * 0.64f, h * 0.86f), sw, StrokeCap.Round)
        if (muted) {
            drawLine(color, Offset(w * 0.16f, h * 0.16f), Offset(w * 0.84f, h * 0.84f), sw * 1.15f, StrokeCap.Round)
        }
    }
}

@Composable
private fun CallEndGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            // Classic curved downward phone handset, vertically centered around y = 0.50
            moveTo(w * 0.10f, h * 0.54f)
            quadraticTo(w * 0.50f, h * 0.24f, w * 0.90f, h * 0.54f)
            quadraticTo(w * 0.94f, h * 0.60f, w * 0.88f, h * 0.66f)
            lineTo(w * 0.74f, h * 0.66f)
            quadraticTo(w * 0.68f, h * 0.64f, w * 0.66f, h * 0.55f)
            quadraticTo(w * 0.50f, h * 0.46f, w * 0.34f, h * 0.55f)
            quadraticTo(w * 0.32f, h * 0.64f, w * 0.26f, h * 0.66f)
            lineTo(w * 0.12f, h * 0.66f)
            quadraticTo(w * 0.06f, h * 0.60f, w * 0.10f, h * 0.54f)
            close()
        }
        drawPath(path, color = color)
    }
}
