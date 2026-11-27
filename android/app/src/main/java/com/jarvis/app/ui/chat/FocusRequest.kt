package com.jarvis.app.ui.chat

import com.jarvis.app.data.cache.CachedMessage

/**
 * A one-time ask to put the thread on a particular message — a tapped search hit, today.
 *
 * A *request*, not a position: it is raised once, acted on once, and cleared by whoever acted.
 * A standing "the thread is at message N" would re-assert itself on every recomposition and
 * fight the reader's own scrolling from the moment they moved.
 */
sealed interface FocusRequest {
    /**
     * The message is cached and the thread should scroll to its absolute [position] — the
     * number of rows newer than it, which is also its list index.
     *
     * Deliberately not a data class: every tap is its own request, so a repeat tap on the same
     * target is never equal to the one before and always restarts the landing.
     */
    class At(val id: Int, val position: Int) : FocusRequest

    /**
     * The thread cannot land there, and says so rather than moving somewhere arbitrary or
     * doing nothing at all (architecture §7b).
     */
    data class Unavailable(val message: String) : FocusRequest
}

/** The message loaded at [position], or null while the list does not yet cover that position or
 * its page has not loaded — a list shorter than the position is still catching up, never an
 * answer. */
internal fun loadedSlot(slots: List<CachedMessage?>, position: Int): CachedMessage? =
    slots.getOrNull(position)
