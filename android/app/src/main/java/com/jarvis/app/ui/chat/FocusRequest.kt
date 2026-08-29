package com.jarvis.app.ui.chat

/**
 * A one-time ask to put the thread on a particular message — a tapped search hit, today.
 *
 * A *request*, not a position: it is raised once, acted on once, and cleared by whoever acted.
 * A standing "the thread is at message N" would re-assert itself on every recomposition and
 * fight the reader's own scrolling from the moment they moved.
 */
sealed interface FocusRequest {
    /** The message is cached and the thread should scroll to it. */
    data class At(val id: Int) : FocusRequest

    /**
     * The thread cannot land there, and says so rather than moving somewhere arbitrary or
     * doing nothing at all (architecture §7b).
     */
    data class Unavailable(val message: String) : FocusRequest
}
