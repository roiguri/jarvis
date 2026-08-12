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
}

/**
 * The one holder every navigation-triggering EVENT feeds — a pairing link today, a tapped
 * notification in a later slice. `JarvisNavHost` reads it through its own effect, separate from
 * whatever routes off a standing fact instead (see [NavigationIntent]'s own doc).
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
     * claim it through [consume], never by reacting to this value directly. */
    val pending: StateFlow<NavigationIntent?> = pendingFlow.asStateFlow()

    fun submit(intent: NavigationIntent) {
        pendingFlow.value = intent
    }

    /** The pending intent, if there is one — and it is gone from here by the time this returns. */
    fun consume(): NavigationIntent? = pendingFlow.getAndUpdate { null }
}
