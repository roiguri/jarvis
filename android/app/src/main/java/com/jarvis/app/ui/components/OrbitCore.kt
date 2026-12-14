package com.jarvis.app.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jarvis.app.ui.theme.JarvisTheme
import com.jarvis.app.ui.theme.LocalJarvisColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The Orbit Core — four hand-drawn editorial layers in a square box mirroring Jarvis's chest
 * emblem: an expanding drawn pulse ring, a subtle hand-drawn guide rim, two opposite tapered
 * nib-stroke arcs with ink-rimmed bead tips, and a breathing drawn center core. [hue] tints the
 * active strokes and core while neutral theme ink draws the crisp editorial outlines; [speed]
 * multiplies every duration here so the whole glyph runs off one clock rather than its parts
 * drifting against it. [diameter] scales the whole drawing, defaulting to [ORBIT_CORE_DIAMETER].
 *
 * Knows nothing of turns, spells, or chat — a caller supplies a colour and a rate, nothing else.
 *
 * Honours the system's reduce-motion setting: the glyph freezes on [ORBIT_CORE_STATIC_FRAME]
 * rather than merely slowing down, because this is the one thing in the app that never stops on
 * its own, and slowing it down would keep exactly the perpetual motion the setting asks to remove.
 */
@Composable
fun OrbitCore(
    hue: Color,
    speed: Float,
    modifier: Modifier = Modifier,
    diameter: Dp = ORBIT_CORE_DIAMETER,
) {
    val frame = if (rememberReducedMotion()) {
        ORBIT_CORE_STATIC_FRAME
    } else {
        animatedOrbitCoreFrame(speed)
    }

    val ink = MaterialTheme.colorScheme.onBackground

    // Every layer below is placed by an absolute dp constant, not a fraction of the box, so
    // scaling the constants is what makes [diameter] mean a bigger glyph rather than more empty
    // space around one.
    val scale = diameter / ORBIT_CORE_DIAMETER
    val path = remember { Path() }

    Canvas(modifier = modifier.size(diameter)) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val boxRadius = size.minDimension / 2f

        // 1. Expanding drawn pulse ring.
        val haloRadius = (boxRadius * frame.haloScale).coerceAtMost(boxRadius * HALO_MAX_RADIUS_FRAC)
        buildOrganicCircle(path, center, haloRadius, wobble = 0.03f, phase = 0.2f)
        drawPath(
            path = path,
            color = hue.copy(alpha = frame.haloAlpha),
            style = Stroke(width = HALO_STROKE_DP.dp.toPx() * scale),
        )

        // 2. Subtle hand-drawn guide rim.
        val orbitRadiusPx = ORBIT_RADIUS_DP.dp.toPx() * scale
        buildOrganicCircle(path, center, orbitRadiusPx, wobble = 0.025f, phase = 0.5f)
        drawPath(
            path = path,
            color = ink.copy(alpha = RIM_ALPHA),
            style = Stroke(width = RIM_STROKE_DP.dp.toPx() * scale),
        )

        // 3. Two opposite outer tapered pen-stroke arcs with ink-rimmed bead tips.
        val arcMaxWidthPx = ARC_MAX_WIDTH_DP.dp.toPx() * scale
        val tipRadiusPx = TIP_RADIUS_DP.dp.toPx() * scale
        val tipStrokePx = TIP_STROKE_DP.dp.toPx() * scale
        val arcTopLeft = Offset(center.x - orbitRadiusPx, center.y - orbitRadiusPx)
        val arcSize = Size(orbitRadiusPx * 2f, orbitRadiusPx * 2f)

        ORBIT_SEATS_DEG.forEach { seatDeg ->
            val startDeg = frame.orbitRingAngle + seatDeg
            drawTaperedArc(
                topLeft = arcTopLeft,
                arcSize = arcSize,
                startDeg = startDeg,
                sweepDeg = ARC_SWEEP_DEG,
                maxWidthPx = arcMaxWidthPx,
                color = hue,
            )
            val tipRad = Math.toRadians((startDeg + ARC_SWEEP_DEG).toDouble())
            val tipCenter = Offset(
                x = center.x + orbitRadiusPx * cos(tipRad).toFloat(),
                y = center.y + orbitRadiusPx * sin(tipRad).toFloat(),
            )
            drawCircle(color = hue, radius = tipRadiusPx, center = tipCenter)
            drawCircle(
                color = ink.copy(alpha = TIP_INK_ALPHA),
                radius = tipRadiusPx,
                center = tipCenter,
                style = Stroke(width = tipStrokePx),
            )
        }

        // 4. Breathing drawn center core.
        val heartRadiusPx = HEART_RADIUS_DP.dp.toPx() * scale * frame.heartScale
        buildOrganicCircle(path, center, heartRadiusPx, wobble = 0.03f, phase = 1.1f)
        drawPath(path = path, color = hue.copy(alpha = frame.heartAlpha))
        drawPath(
            path = path,
            color = ink.copy(alpha = HEART_INK_ALPHA),
            style = Stroke(width = HEART_STROKE_DP.dp.toPx() * scale),
        )
    }
}

private fun buildOrganicCircle(
    path: Path,
    center: Offset,
    radius: Float,
    wobble: Float,
    phase: Float,
) {
    path.reset()
    val steps = ORGANIC_CIRCLE_STEPS
    val twoPi = (2.0 * PI).toFloat()
    for (i in 0..steps) {
        val a = (i.toFloat() / steps) * twoPi
        val w = 1f + wobble * (sin(a * 3f + phase) * 0.6f + cos(a * 5f - phase * 0.7f) * 0.4f)
        val x = center.x + cos(a) * radius * w
        val y = center.y + sin(a) * radius * w
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
}

private fun DrawScope.drawTaperedArc(
    topLeft: Offset,
    arcSize: Size,
    startDeg: Float,
    sweepDeg: Float,
    maxWidthPx: Float,
    color: Color,
) {
    val segs = ARC_SEGMENTS
    val stepDeg = sweepDeg / segs
    for (i in 0 until segs) {
        val frac = (i + 1).toFloat() / segs
        val alpha = ARC_MIN_ALPHA + (1f - ARC_MIN_ALPHA) * frac
        val width = maxWidthPx * (ARC_MIN_WIDTH_FRAC + (1f - ARC_MIN_WIDTH_FRAC) * frac)
        drawArc(
            color = color.copy(alpha = alpha),
            startAngle = startDeg + stepDeg * i,
            sweepAngle = stepDeg + ARC_SEGMENT_OVERLAP_DEG,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = width, cap = StrokeCap.Round),
        )
    }
}

/** The box every layer is centred in, and the size every constant below is drawn for. */
val ORBIT_CORE_DIAMETER = 22.dp

private const val ORGANIC_CIRCLE_STEPS = 40

private const val HALO_DURATION_MS = 2400
private const val HALO_SCALE_FROM = 0.45f
private const val HALO_SCALE_TO = 1.50f
private const val HALO_MAX_RADIUS_FRAC = 0.96f
private const val HALO_ALPHA_FROM = 0.36f
private const val HALO_ALPHA_TO = 0f
private const val HALO_STROKE_DP = 1.0f

private const val RIM_STROKE_DP = 0.9f
private const val RIM_ALPHA = 0.16f

private const val ORBIT_RADIUS_DP = 8.4f
private const val ORBIT_ROTATE_MS = 2400
private const val ARC_SWEEP_DEG = 77.35f
private const val ARC_SEGMENTS = 18
private const val ARC_SEGMENT_OVERLAP_DEG = 0.6f
private const val ARC_MAX_WIDTH_DP = 2.0f
private const val ARC_MIN_WIDTH_FRAC = 0.18f
private const val ARC_MIN_ALPHA = 0.20f
private const val TIP_RADIUS_DP = 1.65f
private const val TIP_STROKE_DP = 0.8f
private const val TIP_INK_ALPHA = 0.78f
private val ORBIT_SEATS_DEG = listOf(0f, 180f)

private const val HEART_RADIUS_DP = 3.25f
private const val HEART_STROKE_DP = 0.95f
private const val HEART_INK_ALPHA = 0.82f
private const val HEART_DURATION_MS = 1650
private const val HEART_SCALE_FROM = 0.64f
private const val HEART_ALPHA_FROM = 0.85f

/**
 * Every value [OrbitCore]'s Canvas needs for one frame, whichever source produced them —
 * the live animation, or the frozen [ORBIT_CORE_STATIC_FRAME]. Keeping the two behind one
 * shape is what lets the draw code stay oblivious to which is running.
 */
internal data class OrbitCoreFrame(
    val haloScale: Float,
    val haloAlpha: Float,
    val orbitRingAngle: Float,
    val heartScale: Float,
    val heartAlpha: Float,
)

/**
 * Reduce-motion's frame. Chosen to still read as the glyph rather than a blank box: the outer
 * nib-strokes hold at their start angle (`0°` / `180°`), the heart holds at its fullest beat, and
 * the expanding halo holds its soft start-of-cycle ring rather than vanishing.
 */
internal val ORBIT_CORE_STATIC_FRAME = OrbitCoreFrame(
    haloScale = HALO_SCALE_FROM,
    haloAlpha = HALO_ALPHA_FROM,
    orbitRingAngle = 0f,
    heartScale = 1f,
    heartAlpha = 1f,
)

/**
 * [speed] scales every duration in this glyph — one clock for the whole thing, so a tier does not
 * spin one layer at a different pace from the rest. Values below `1f` run faster; values above
 * `1f` run slower. Guards against a non-positive [speed] a future caller might pass.
 */
internal fun scaledMillis(baseMillis: Int, speed: Float): Int =
    (baseMillis * speed).roundToInt().coerceAtLeast(1)

@Composable
private fun animatedOrbitCoreFrame(speed: Float): OrbitCoreFrame {
    val transition = rememberInfiniteTransition(label = "orbitCore")

    val haloScale by transition.animateFloat(
        HALO_SCALE_FROM, HALO_SCALE_TO,
        infiniteRepeatable<Float>(
            tween(scaledMillis(HALO_DURATION_MS, speed), easing = LinearOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "haloScale",
    )
    val haloAlpha by transition.animateFloat(
        HALO_ALPHA_FROM, HALO_ALPHA_TO,
        infiniteRepeatable<Float>(
            tween(scaledMillis(HALO_DURATION_MS, speed), easing = LinearOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "haloAlpha",
    )

    val orbitRingAngle by transition.animateFloat(
        0f, 360f,
        infiniteRepeatable<Float>(
            tween(scaledMillis(ORBIT_ROTATE_MS, speed), easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "orbitRingAngle",
    )

    val heartScale by transition.animateFloat(
        HEART_SCALE_FROM, 1f,
        infiniteRepeatable<Float>(
            tween(scaledMillis(HEART_DURATION_MS, speed), easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "heartScale",
    )
    val heartAlpha by transition.animateFloat(
        HEART_ALPHA_FROM, 1f,
        infiniteRepeatable<Float>(
            tween(scaledMillis(HEART_DURATION_MS, speed), easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "heartAlpha",
    )

    return OrbitCoreFrame(
        haloScale = haloScale,
        haloAlpha = haloAlpha,
        orbitRingAngle = orbitRingAngle,
        heartScale = heartScale,
        heartAlpha = heartAlpha,
    )
}

@Preview(showBackground = true)
@Composable
private fun OrbitCorePreview() {
    JarvisTheme(darkTheme = false, dynamicColor = false) {
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            OrbitCore(hue = LocalJarvisColors.current.thinkingPlain, speed = 1f)
            OrbitCore(hue = LocalJarvisColors.current.thinkingWorking, speed = 0.83f)
            OrbitCore(hue = LocalJarvisColors.current.thinkingStuck, speed = 1.43f)
        }
    }
}
