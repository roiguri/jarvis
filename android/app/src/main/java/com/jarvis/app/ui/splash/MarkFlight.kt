package com.jarvis.app.ui.splash

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.util.lerp
import com.jarvis.app.R
import com.jarvis.app.ui.components.entranceFadeUp
import kotlinx.coroutines.delay

/**
 * The splash mark's flight into the chat's top bar.
 *
 * ## What is actually animating
 *
 * Not the system splash. That icon lives in a window that is not ours, and cannot be
 * animated into our layout. What happens instead is a hand-off the app already performs
 * for Welcome: the system splash is removed the instant it is allowed to be, and our
 * FIRST Compose frame draws *our own copy* of the same drawable at exactly the position
 * and size the splash was using. The seam is invisible — see [SPLASH_MARK_CANVAS]
 * (`SplashMark.kt`), and `WelcomeScreen`, which has relied on this since onboarding.
 *
 * From there it is a plain scale-and-translate on one [Image], because the splash mark
 * and the top bar's mark are *the same drawable* (`ic_launcher_foreground`) at two sizes.
 * There is no shared-element machinery here and none is needed.
 *
 * ## It must never gate anything
 *
 * The flight is decoration drawn ON TOP of a chat screen that is already composed, already
 * loading, and already interactive — the overlay consumes no touches, so the composer can
 * be tapped mid-flight. It adds **zero** milliseconds to startup, and that is the whole
 * point: if something is ever made to wait for the mark to land, this stops being a free
 * animation and becomes a half-second tax on every cold start, forever. Don't.
 *
 * ## When it runs
 *
 * Only on a genuine cold start that lands on Chat. Not on a rotation (`MainActivity` guards
 * on `savedInstanceState`, or the mark would fly across the screen every time you turn the
 * phone), not when signed out (Welcome needs the mark to stay exactly where the splash left
 * it), and not when the user has asked the system for reduced motion.
 */

/** Long enough to read as a journey, short enough not to be one. */
private const val FLIGHT_MS = 520

/**
 * The design's own curve (`cubic-bezier(.2,.85,.25,1)`, already the menu's push): quick off
 * the mark, soft on arrival. It does not overshoot — the design forbids it, and the landing
 * has to settle, not bounce.
 *
 * ONE curve drives position and scale together, so the mark shrinks *as* it travels and the
 * whole thing is a single gesture. The first cut gave each axis its own easing to bend the
 * path into an arc; on device that read as an L — the mark rose and shrank near the centre,
 * then slid sideways into the bar, and the corner was the first thing your eye went to. A
 * straight line to the slot is quieter and, it turns out, the thing that actually looks
 * deliberate. If an arc is ever wanted back, curve the PATH; don't desynchronise the axes.
 */
private val FlightCurve = CubicBezierEasing(0.2f, 0.85f, 0.25f, 1f)

/**
 * Shared state for one flight: the top bar reports where the mark is going, the overlay
 * flies there, and both sides read [landed] to know who owns the pixels.
 *
 * Provided through [LocalMarkFlight] only when a flight should actually happen — a null
 * there means "no flight", which is the common case (rotation, warm start, reduced motion,
 * every screen that isn't Chat).
 */
class MarkFlightState {
    /** The top bar's mark, in root coordinates. Null until the bar has been laid out. */
    var target by mutableStateOf<Rect?>(null)
        private set

    /** True once the overlay is done and the real mark in the bar owns its own pixels. */
    var landed by mutableStateOf(false)
        private set

    fun reportTarget(rect: Rect) {
        // First report wins. The bar re-lays-out during the flight (its title fades in
        // beside the mark), and re-aiming at a moving target mid-flight makes the arc
        // stutter. The mark's own position doesn't change, so later reports are noise.
        if (target == null) target = rect
    }

    fun onLanded() {
        landed = true
    }
}

val LocalMarkFlight = staticCompositionLocalOf<MarkFlightState?> { null }

/**
 * The flying copy. Host it ABOVE the NavHost, in a full-screen Box anchored at the root
 * origin — the translations below are absolute root coordinates, so an overlay that is
 * inset or offset lands the mark in the wrong place.
 */
@Composable
fun MarkFlightOverlay(state: MarkFlightState) {
    if (state.landed) return

    // If the bar never reports — it is not on screen, something changed, the layout moved —
    // do not strand a 240dp mark in the middle of the user's chat. Give up and hand the
    // pixels back. A missing animation is a non-event; a stuck one is a bug report.
    LaunchedEffect(Unit) {
        delay(1_000)
        if (state.target == null) state.onLanded()
    }

    val target = state.target

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val startCanvasPx = with(LocalDensity.current) { SPLASH_MARK_CANVAS.toPx() }
        val startLeft = (constraints.maxWidth - startCanvasPx) / 2f
        val startTop = (constraints.maxHeight - startCanvasPx) / 2f

        // One eased clock for everything below: x, y and scale all read the same value, so
        // they cannot drift apart into a corner.
        val progress = remember { Animatable(0f) }
        LaunchedEffect(target) {
            if (target == null) return@LaunchedEffect
            progress.animateTo(1f, tween(FLIGHT_MS, easing = FlightCurve))
            state.onLanded()
        }

        Image(
            painter = painterResource(R.mipmap.ic_launcher_foreground),
            // The bar's mark carries the description. Two would be one too many, and this
            // one is a transient that a screen reader should never meet.
            contentDescription = null,
            modifier = Modifier
                .size(SPLASH_MARK_CANVAS)
                .graphicsLayer {
                    // Scale about the top-left so the translations stay plain rect maths:
                    // with the default centre origin, a scaled layer's position no longer
                    // means what the rects say it means.
                    transformOrigin = TransformOrigin(0f, 0f)

                    // Until the bar reports, sit still on the splash's frame. This is the
                    // seam: the system splash is already gone, so SOMETHING has to be here
                    // on frame one, or the mark blinks out of existence for a frame.
                    val end = target
                    if (end == null) {
                        translationX = startLeft
                        translationY = startTop
                        return@graphicsLayer
                    }

                    val p = progress.value
                    val scale = lerp(1f, end.width / startCanvasPx, p)
                    scaleX = scale
                    scaleY = scale
                    translationX = lerp(startLeft, end.left, p)
                    translationY = lerp(startTop, end.top, p)
                },
        )
    }
}

/**
 * Marks the real thing the overlay is flying towards. Put this on the top bar's mark: it
 * reports where it is, and hides itself until the copy has arrived on top of it.
 *
 * No crossfade at the landing, deliberately — the two images are pixel-identical by then,
 * so the hand-back is invisible for free.
 */
fun Modifier.markFlightTarget(): Modifier = composed {
    val flight = LocalMarkFlight.current ?: return@composed this
    this
        .onGloballyPositioned { flight.reportTarget(it.boundsInRoot()) }
        .alpha(if (flight.landed) 1f else 0f)
}

/**
 * The chat settling in around the mark once it lands — the same sentence Welcome speaks in
 * reverse (there the mark holds still and the text arrives around it; here the mark travels
 * and the screen arrives around it). Same anchor, one motion language.
 *
 * A no-op when there is no flight, which is what stops the whole chat screen fading in
 * every time you back out of the menu.
 */
fun Modifier.markFlightEntrance(delayMillis: Int): Modifier = composed {
    val flight = LocalMarkFlight.current
    // Latched at first composition. Reading `landed` live would yank the modifier out from
    // under a fade that is still running.
    val animate = remember { flight != null && !flight.landed }
    if (animate) this.entranceFadeUp(delayMillis) else this
}
