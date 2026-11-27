package com.jarvis.app.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.InfiniteRepeatableSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jarvis.app.ui.theme.JarvisTheme
import com.jarvis.app.ui.theme.LocalJarvisColors
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The Orbit Core — five concentric layers in a square box: a pulsing halo, a still rim, four
 * orbiting dots that pulse in their own stagger, two counter-orbiting dots, and a breathing
 * centre. [hue] tints every layer; [speed] multiplies every duration here, the pulse stagger
 * included, so the whole glyph runs off one clock rather than its parts drifting against it.
 * [diameter] scales the whole drawing, defaulting to the [ORBIT_CORE_DIAMETER] it was drawn at.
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

    // Every layer below is placed by an absolute dp constant, not a fraction of the box, so
    // a bigger box alone would leave the same small glyph adrift in it — only the halo, which
    // is drawn off the radius, would grow. Scaling the constants is what makes [diameter] mean
    // a bigger glyph rather than more space around one.
    val scale = diameter / ORBIT_CORE_DIAMETER

    Canvas(modifier = modifier.size(diameter)) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val boxRadius = size.minDimension / 2f

        // Halo — a soft ring expanding outward from the centre and fading as it grows.
        drawCircle(
            color = hue.copy(alpha = frame.haloAlpha),
            radius = boxRadius * frame.haloScale,
            center = center,
        )

        // Rim — the one still layer, inset from the box edge.
        drawCircle(
            color = hue.copy(alpha = RIM_ALPHA),
            radius = boxRadius - RIM_INSET_DP.dp.toPx() * scale,
            center = center,
            style = Stroke(width = RIM_STROKE_DP.dp.toPx() * scale),
        )

        // Orbit ring — four dots seated on the ring, the ring itself turning; each dot pulses
        // on its own stagger rather than all four brightening together.
        val orbitRadiusPx = ORBIT_RADIUS_DP.dp.toPx() * scale
        val orbitDotBaseRadiusPx = (ORBIT_DOT_DIAMETER_DP / 2f).dp.toPx() * scale
        ORBIT_SEATS_DEG.forEachIndexed { k, seatDeg ->
            val angleRad = Math.toRadians((seatDeg + frame.orbitRingAngle).toDouble())
            val dotCenter = Offset(
                x = center.x + orbitRadiusPx * cos(angleRad).toFloat(),
                y = center.y + orbitRadiusPx * sin(angleRad).toFloat(),
            )
            drawCircle(
                color = hue.copy(alpha = frame.orbitDotAlpha[k]),
                radius = orbitDotBaseRadiusPx * frame.orbitDotScale[k],
                center = dotCenter,
            )
        }

        // Counter ring — two dots turning the opposite way at a different period, so the two
        // rings beat against each other rather than reading as one spinner. Flat opacity: these
        // dots never pulse.
        val counterRadiusPx = COUNTER_RADIUS_DP.dp.toPx() * scale
        val counterDotRadiusPx = (COUNTER_DOT_DIAMETER_DP / 2f).dp.toPx() * scale
        COUNTER_SEATS_DEG.forEach { seatDeg ->
            val angleRad = Math.toRadians((seatDeg + frame.counterRingAngle).toDouble())
            val dotCenter = Offset(
                x = center.x + counterRadiusPx * cos(angleRad).toFloat(),
                y = center.y + counterRadiusPx * sin(angleRad).toFloat(),
            )
            drawCircle(
                color = hue.copy(alpha = COUNTER_DOT_ALPHA),
                radius = counterDotRadiusPx,
                center = dotCenter,
            )
        }

        // Heart — the breathing centre. A radial-gradient glow stands in for a literal blur:
        // Modifier.blur no-ops below API 31, and this glyph has to look right on every
        // supported device (minSdk 29), not just the newest ones.
        val heartRadiusPx = (HEART_DIAMETER_DP / 2f).dp.toPx() * scale * frame.heartScale
        val glowRadiusPx = HEART_GLOW_DP.dp.toPx() * scale + heartRadiusPx
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    hue.copy(alpha = HEART_GLOW_ALPHA * frame.heartAlpha),
                    hue.copy(alpha = 0f),
                ),
                center = center,
                radius = glowRadiusPx,
            ),
            radius = glowRadiusPx,
            center = center,
        )
        drawCircle(
            color = hue.copy(alpha = frame.heartAlpha),
            radius = heartRadiusPx,
            center = center,
        )
    }
}

/** The box every layer is centred in, and the size every constant below is drawn for. */
val ORBIT_CORE_DIAMETER = 22.dp

private const val HALO_DURATION_MS = 2400
private const val HALO_SCALE_FROM = 0.45f
private const val HALO_SCALE_TO = 1.6f
private const val HALO_ALPHA_FROM = 0.5f
private const val HALO_ALPHA_TO = 0f

private const val RIM_INSET_DP = 1.5f
private const val RIM_STROKE_DP = 1f
private const val RIM_ALPHA = 0.18f

private const val ORBIT_DOT_DIAMETER_DP = 4f
private const val ORBIT_RADIUS_DP = 8.5f
private const val ORBIT_ROTATE_MS = 2600
private const val ORBIT_DOT_PULSE_MS = 1500
private const val ORBIT_DOT_STAGGER_MS = 180
private const val ORBIT_DOT_PEAK_FRACTION = 0.42f
private const val ORBIT_DOT_SCALE_FROM = 0.42f
private const val ORBIT_DOT_ALPHA_FROM = 0.28f
private val ORBIT_SEATS_DEG = listOf(0f, 90f, 180f, 270f)

private const val COUNTER_RADIUS_DP = 5f
private const val COUNTER_DOT_DIAMETER_DP = 3f
private const val COUNTER_ROTATE_MS = 1900
private const val COUNTER_DOT_ALPHA = 0.55f
private val COUNTER_SEATS_DEG = listOf(0f, 180f)

private const val HEART_DIAMETER_DP = 7f
private const val HEART_GLOW_DP = 6f
private const val HEART_GLOW_ALPHA = 0.6f
private const val HEART_DURATION_MS = 1700
private const val HEART_SCALE_FROM = 0.58f
private const val HEART_ALPHA_FROM = 0.7f

/**
 * Every value [OrbitCore]'s Canvas needs for one frame, whichever source produced them —
 * the live animation, or the frozen [ORBIT_CORE_STATIC_FRAME]. Keeping the two behind one
 * shape is what lets the draw code stay oblivious to which is running.
 */
internal data class OrbitCoreFrame(
    val haloScale: Float,
    val haloAlpha: Float,
    val orbitRingAngle: Float,
    val orbitDotScale: List<Float>,
    val orbitDotAlpha: List<Float>,
    val counterRingAngle: Float,
    val heartScale: Float,
    val heartAlpha: Float,
)

/**
 * Reduce-motion's frame. Chosen to still read as the glyph rather than a blank box: the rings
 * hold at their start angle, every dot sits at its pulse's peak (fully opaque, full size) rather
 * than mid-pulse, and the heart holds at its fullest beat. The halo is the one layer with no
 * "settled" state to hold on — it is a transient ring that is either mid-expansion or invisible —
 * so it holds its start-of-cycle value, the softest and least arbitrary-looking of the two.
 */
internal val ORBIT_CORE_STATIC_FRAME = OrbitCoreFrame(
    haloScale = HALO_SCALE_FROM,
    haloAlpha = HALO_ALPHA_FROM,
    orbitRingAngle = 0f,
    orbitDotScale = List(ORBIT_SEATS_DEG.size) { 1f },
    orbitDotAlpha = List(ORBIT_SEATS_DEG.size) { 1f },
    counterRingAngle = 0f,
    heartScale = 1f,
    heartAlpha = 1f,
)

/**
 * [speed] scales every duration in this glyph, the pulse stagger included — one clock for the
 * whole thing, so a tier does not just spin faster while its stagger drifts out of step with the
 * ring it belongs to. Guards against a non-positive [speed] a future caller might pass; every
 * caller today passes a value at or above the slowest tier's own rate.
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
    val orbitDotScale = ORBIT_SEATS_DEG.indices.map { k ->
        val value by transition.animateFloat(
            ORBIT_DOT_SCALE_FROM, ORBIT_DOT_SCALE_FROM,
            orbitDotPulseSpec(speed, k, peakValue = 1f, restValue = ORBIT_DOT_SCALE_FROM),
            label = "orbitDotScale$k",
        )
        value
    }
    val orbitDotAlpha = ORBIT_SEATS_DEG.indices.map { k ->
        val value by transition.animateFloat(
            ORBIT_DOT_ALPHA_FROM, ORBIT_DOT_ALPHA_FROM,
            orbitDotPulseSpec(speed, k, peakValue = 1f, restValue = ORBIT_DOT_ALPHA_FROM),
            label = "orbitDotAlpha$k",
        )
        value
    }

    val counterRingAngle by transition.animateFloat(
        0f, -360f,
        infiniteRepeatable<Float>(
            tween(scaledMillis(COUNTER_ROTATE_MS, speed), easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "counterRingAngle",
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
        orbitDotScale = orbitDotScale,
        orbitDotAlpha = orbitDotAlpha,
        counterRingAngle = counterRingAngle,
        heartScale = heartScale,
        heartAlpha = heartAlpha,
    )
}

/**
 * One orbit dot's pulse: it rests at [restValue], rises to [peakValue] by
 * [ORBIT_DOT_PEAK_FRACTION] of the cycle, then eases back to [restValue] by the cycle's end —
 * a beat that snaps taut early and releases slowly, rather than a symmetric swell. [k] staggers
 * each dot [ORBIT_DOT_STAGGER_MS] behind the last, so the four light up in a chase rather than
 * as one pulse.
 */
private fun orbitDotPulseSpec(
    speed: Float,
    k: Int,
    peakValue: Float,
    restValue: Float,
): InfiniteRepeatableSpec<Float> {
    val durationMs = scaledMillis(ORBIT_DOT_PULSE_MS, speed)
    val peakAtMs = (durationMs * ORBIT_DOT_PEAK_FRACTION).roundToInt()
    return infiniteRepeatable(
        animation = keyframes<Float> {
            durationMillis = durationMs
            restValue at 0 using FastOutSlowInEasing
            peakValue at peakAtMs using FastOutSlowInEasing
            restValue at durationMs
        },
        repeatMode = RepeatMode.Restart,
        initialStartOffset = StartOffset(scaledMillis(ORBIT_DOT_STAGGER_MS, speed) * k),
    )
}

/**
 * Two instances taking only a hue and a rate — the second on the action accent rather than any
 * thinking colour, which is the point: nothing in here is owned by the indicator that happens to
 * be its first caller.
 */
@Preview(showBackground = true)
@Composable
private fun OrbitCorePreview() {
    JarvisTheme(darkTheme = false, dynamicColor = false) {
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            OrbitCore(hue = LocalJarvisColors.current.thinkingPlain, speed = 1f)
            OrbitCore(hue = MaterialTheme.colorScheme.primary, speed = 0.72f)
        }
    }
}
