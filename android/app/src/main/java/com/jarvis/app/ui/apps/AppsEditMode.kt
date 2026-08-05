package com.jarvis.app.ui.apps

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue

/** How far a tile rocks in edit mode. Small: enough to read as loose, not as broken. */
private const val WIGGLE_DEGREES = 1.8f

/** One rock, in millis. Slow enough not to buzz, quick enough to look impatient. */
private const val WIGGLE_PERIOD = 170

/**
 * The rocking angle for the tile at [index].
 *
 * Neighbours rock in opposite directions and on slightly different periods. Driven from a
 * single clock they move as one block, which reads as the whole grid sliding rather than
 * as each icon being individually loose — the thing the animation exists to say.
 */
@Composable
fun wiggleAngle(index: Int, active: Boolean): Float {
    if (!active) return 0f
    val transition = rememberInfiniteTransition(label = "wiggle")
    val sign = if (index % 2 == 0) 1f else -1f
    val angle by transition.animateFloat(
        initialValue = -WIGGLE_DEGREES * sign,
        targetValue = WIGGLE_DEGREES * sign,
        animationSpec = infiniteRepeatable(
            animation = tween(WIGGLE_PERIOD + (index % 3) * 18),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "wiggleAngle",
    )
    return angle
}
