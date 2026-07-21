package com.jarvis.app.ui.chat

/**
 * The active message selection, over [CachedMessage][com.jarvis.app.data.cache.CachedMessage]'s
 * own `localId`. A plain state holder, not a `@Composable` — the same split as `SlashMenuState`:
 * this class owns the set, and a caller composing against it mirrors [selectedIds] into its own
 * `mutableStateOf` after each call, which is what makes a mutation trigger recomposition.
 *
 * Only `enter`/`clear` exist: nothing here calls a set-extending `toggle`, so this holds at most
 * one id at a time — a single-id `Set` is the correct shape for that, not a stand-in for a richer
 * one.
 */
internal class MessageSelection {

    var selectedIds: Set<Long> = emptySet()
        private set

    val isActive: Boolean get() = selectedIds.isNotEmpty()
    val count: Int get() = selectedIds.size

    /** A long-press entry point: selection becomes exactly `{id}`, replacing anything selected before. */
    fun enter(id: Long) {
        selectedIds = setOf(id)
    }

    /** Exit selection mode entirely — the bar's ✕ and the system back gesture both call this. */
    fun clear() {
        selectedIds = emptySet()
    }
}
