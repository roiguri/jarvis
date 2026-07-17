package com.jarvis.app.ui.components

import android.provider.Settings
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** The design's entrance: an unhurried fade with a small upward drift. No overshoot. */
private const val ENTRANCE_MILLIS = 750
private val ENTRANCE_RISE = 16.dp

/**
 * True when the user has asked the system to remove animations. Honouring this is
 * an accessibility commitment, so every entrance here degrades to "just appear"
 * rather than being merely faster.
 */
@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
    }
}

/**
 * Fades content in with a slight rise the first time it composes.
 *
 * Used to soften the arrival of the Welcome text: the Jarvis mark must NOT animate
 * (it continues the splash icon and has to stay exactly where the splash left it),
 * so instead the text and button settle in around it. [delayMillis] staggers them.
 */
fun Modifier.entranceFadeUp(delayMillis: Int = 0): Modifier = composed {
    val reduced = rememberReducedMotion()
    var appeared by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { appeared = true }

    val duration = if (reduced) 0 else ENTRANCE_MILLIS
    val delay = if (reduced) 0 else delayMillis

    val alpha by animateFloatAsState(
        targetValue = if (appeared) 1f else 0f,
        animationSpec = tween(duration, delay, LinearOutSlowInEasing),
        label = "entranceAlpha",
    )
    val rise by animateDpAsState(
        targetValue = if (appeared) 0.dp else ENTRANCE_RISE,
        animationSpec = tween(duration, delay, LinearOutSlowInEasing),
        label = "entranceRise",
    )

    this
        .offset(y = rise)
        .alpha(alpha)
}
