package com.jarvis.app.ui.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute

/** Short enough to feel like a response to the tap rather than a thing to sit through. */
private const val PUSH_MILLIS = 240

/** Quick off the mark, long settle. The design's own curve. */
private val PUSH_EASING = CubicBezierEasing(0.2f, 0.85f, 0.25f, 1f)

/**
 * How far the screen being left over travels, as a fraction of the screen the arriving one
 * crosses. It moves *with* the push rather than sitting still, which is what reads as one screen
 * sliding out from under another instead of a card dropped on top of a frozen page.
 */
private const val PARALLAX_DIVISOR = 4

/**
 * The motion between the chat and an app: **a push, never a cross-fade.**
 *
 * The default was a cross-fade, and why it looked wrong is worth writing down, because a fade is
 * the obvious first choice. Chat and an app screen are both opaque and both wear a bar in the same
 * place, so mid-fade there were two top bars, and two bodies, at half opacity on top of each
 * other. It read as a dissolve rather than as going somewhere. A slide never overlaps
 * translucently: the arriving screen is opaque the whole way and simply covers what it passes.
 *
 * **Scoped to the chat boundary alone, deliberately.** These are set per-destination rather than
 * on the `NavHost`, so everything else keeps the framework default. Onboarding keeps it because a
 * fade suits a sequence of unrelated full-page steps, and because that is the motion it has always
 * had. **Movement *inside* an app keeps it too** — a memory file opening over its listing is the
 * same app going deeper, not a new place, and pushing it makes a file read as far away as a whole
 * app. Crossing between the thread and an app is the only boundary this motion is about.
 *
 * The guards are what hold that line where one destination sits on both sides of it: signing out
 * also leaves the chat, and must not be animated as though it were going a level deeper.
 *
 * `reduced` is the system's "remove animations" setting, and it degrades to no transition at all
 * rather than to a faster one — the accessibility commitment `Motion.kt` already makes for every
 * other entrance in the app.
 */
fun pushEnter(reduced: Boolean): EnterTransition =
    if (reduced) {
        EnterTransition.None
    } else {
        slideInHorizontally(tween(PUSH_MILLIS, easing = PUSH_EASING)) { width -> width }
    }

/** The screen being covered, easing back a fraction of the way. See [pushEnter]. */
fun pushExit(reduced: Boolean): ExitTransition =
    if (reduced) {
        ExitTransition.None
    } else {
        slideOutHorizontally(tween(PUSH_MILLIS, easing = PUSH_EASING)) { width ->
            -width / PARALLAX_DIVISOR
        }
    }

/** Going back: the screen underneath returning from where it was parked. See [pushEnter]. */
fun popPushEnter(reduced: Boolean): EnterTransition =
    if (reduced) {
        EnterTransition.None
    } else {
        slideInHorizontally(tween(PUSH_MILLIS, easing = PUSH_EASING)) { width ->
            -width / PARALLAX_DIVISOR
        }
    }

/** Going back: the screen being left, sliding off the way it came in. See [pushEnter]. */
fun popPushExit(reduced: Boolean): ExitTransition =
    if (reduced) {
        ExitTransition.None
    } else {
        slideOutHorizontally(tween(PUSH_MILLIS, easing = PUSH_EASING)) { width -> width }
    }

/**
 * The two sides of the boundary, tested separately rather than as one set.
 *
 * A single "is it either of them" test would have read more neatly and would have been wrong: both
 * ends of an app-to-app move satisfy it, so a file opening over a listing would push.
 */
fun NavBackStackEntry.isChat(): Boolean = destination.hasRoute<Chat>()

fun NavBackStackEntry.isAppScreen(): Boolean = destination.hasRoute<AppScreen>()

/** Search covers the thread the way an app does, so it takes the same push (see JarvisNavHost). */
fun NavBackStackEntry.isSearch(): Boolean = destination.hasRoute<Search>()

/** Settings covers the thread the way an app does, so it takes the same push (see JarvisNavHost). */
fun NavBackStackEntry.isSettings(): Boolean = destination.hasRoute<Settings>()

/** Live replaces the thread while active. */
fun NavBackStackEntry.isLive(): Boolean = destination.hasRoute<Live>()
