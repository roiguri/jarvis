package com.jarvis.app.ui.chat

/**
 * The active message selection, over [CachedMessage][com.jarvis.app.data.cache.CachedMessage]'s
 * own `localId`. A plain state holder, not a `@Composable` — the same split as `SlashMenuState`:
 * this class owns the set, and a caller composing against it mirrors [selectedIds] into its own
 * `mutableStateOf` after each call, which is what makes a mutation trigger recomposition.
 *
 * `enter` replaces the whole set with one id (the long-press entry point); `toggle` adds or
 * removes a single id from whatever is already selected (the tap-to-extend gesture) without
 * touching the rest; `clear` empties it. The set holds any combination of ids, contiguous or
 * not — nothing here assumes adjacency, because adjacency is a rendering question (which rows
 * draw as one merged band) that this class has no way to answer and no business answering.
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

    /** A tap while selection is active: adds [id] if absent, removes it if present. */
    fun toggle(id: Long) {
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }

    /** Exit selection mode entirely — the bar's ✕ and the system back gesture both call this. */
    fun clear() {
        selectedIds = emptySet()
    }
}
