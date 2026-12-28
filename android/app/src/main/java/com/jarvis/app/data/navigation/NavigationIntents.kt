package com.jarvis.app.data.navigation

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate

/**
 * Where the app should go next, for something that happened once and is now over — an EVENT,
 * never a standing fact about the app's state. `navigation.md` has the fuller distinction and
 * why it matters here specifically: a share waiting to be composed is the standing fact this
 * type must never carry, because consuming it as an event would throw away that it is still
 * waiting.
 */
sealed interface NavigationIntent {

    /** A pairing link, parsed off the Intent that carried it — see MainActivity's own doc for
     * why it is consumed there rather than left for onCreate to re-read after a rotation.
     * Always routes to a confirmation; see ConnectConfirmScreen for why never straight to
     * verify. */
    data class Pairing(val baseUrl: String) : NavigationIntent

    /** A tap on a message notification, read off the Intent MainActivity's own reader consumes.
     * Carries no message id — the tap means "show me the thread", not "show me message N", which
     * stays `D8`. Routes to Chat and forces its landing at the normal open position (§6c) even
     * when a scrolled-up reader's position would otherwise be kept — see
     * [NavigationIntents.consumeNotificationTap] for why that override is claimed separately from
     * the routing collector's own consume-once. */
    data object NotificationTap : NavigationIntent

    /**
     * A tapped search result. Carries the id because that is the whole of what the tap meant —
     * unlike [NotificationTap], which means "show me the thread" and deliberately carries none.
     *
     * An event and not a standing fact: the thread lands on the message once, and from then on
     * the reader owns the scroll position. Left as state it would re-land on every
     * recomposition and fight whatever the reader did next.
     */
    data class ShowMessage(val id: Int) : NavigationIntent

    /** A tap on the Live call notification, or on the one left after an idle hang-up: open the
     * Live screen, which resumes the call on screen or starts a new one. */
    data object OpenLive : NavigationIntent

    /** Opens Chat and begins a hands-free voice message recording (`jarvis://voice`). Claimed
     * by Chat via [NavigationIntents.consumeStartVoiceMessage] so routing and recording never race. */
    data object StartVoiceMessage : NavigationIntent

    /** Opens a catalogued mini-app, optionally jumping straight to [path] (`jarvis://app/...`). */
    data class OpenApp(val ns: String, val path: String = "") : NavigationIntent

    /** Debug-only route jump from `scripts/app_verify.py nav <route>`; ignored in release builds. */
    data class DebugDestination(val route: String) : NavigationIntent
}

/**
 * The one holder every navigation-triggering EVENT feeds — a pairing link and a tapped
 * notification today. `JarvisNavHost` reads it through its own effect, separate from whatever
 * routes off a standing fact instead (see [NavigationIntent]'s own doc).
 *
 * A later submission takes the slot from an unclaimed earlier one. In practice a collision is
 * not reachable: the holder lives on the container, so [pending] is observed by a live Compose
 * collector almost as soon as it changes, and each intent is acted on — and consumed — within
 * that same recomposition.
 *
 * Consuming clears the slot for good; nothing here re-arms it. That is what stops a
 * configuration change from replaying a route the first pass already took: the value survives
 * the rotation (the holder is container-scoped, not activity-scoped), but nothing resubmits to
 * it on recreate the way an Activity re-reading a still-live Intent would.
 */
class NavigationIntents {
    private val pendingFlow = MutableStateFlow<NavigationIntent?>(null)

    /** The intent waiting to be acted on, if any. Read it to know *why* the collector woke;
     * claim it through [consume] (or, for a tap, [consumeNotificationTap]), never by reacting to
     * this value directly. */
    val pending: StateFlow<NavigationIntent?> = pendingFlow.asStateFlow()

    fun submit(intent: NavigationIntent) {
        pendingFlow.value = intent
    }

    /** The pending intent, if there is one — and it is gone from here by the time this returns. */
    fun consume(): NavigationIntent? = pendingFlow.getAndUpdate { null }

    /**
     * [NavigationIntent.NotificationTap]'s own claim, separate from [consume] because it has a
     * second reader with a stricter timing need. The routing collector (`JarvisNavHost`) only
     * needs to navigate to Chat off the live [pending] value — safe to leave unclaimed, since
     * `launchSingleTop` makes a repeat navigate there a no-op — but Chat's own foreground-return
     * effect needs to know, synchronously and exactly once, whether THIS return was the tap, to
     * decide whether to override where the reader left off (§6c). Racing that against the routing
     * collector's own [consume] — both claiming the same slot from two different effects — would
     * let whichever wins first leave the other reading an already-empty one; a caller peeking
     * [pending] instead has no way to un-see a tap it already forced the landing for, replaying
     * the override on a later, unrelated return. This claims only a pending
     * [NavigationIntent.NotificationTap], leaving anything else in the slot — a
     * [NavigationIntent.Pairing] that happens to be waiting too — for [consume] to claim on its
     * own.
     */
    fun consumeNotificationTap(): Boolean =
        pendingFlow.getAndUpdate { current ->
            if (current is NavigationIntent.NotificationTap) null else current
        } is NavigationIntent.NotificationTap

    /** Claims a pending [NavigationIntent.StartVoiceMessage] atomically without disturbing any
     * other queued intent, matching [consumeNotificationTap]. */
    fun consumeStartVoiceMessage(): Boolean =
        pendingFlow.getAndUpdate { current ->
            if (current is NavigationIntent.StartVoiceMessage) null else current
        } is NavigationIntent.StartVoiceMessage
}
