package com.jarvis.app.ui.apps.memory

import com.jarvis.app.data.apps.MemoryEntryDto

/**
 * The files this app surfaces above the listing, and the names it shows them under.
 *
 * **A file is pinned because there is a label for it here** — the agent says what exists,
 * this says how it reads. It is the same split the app catalog draws, one level down.
 *
 * Order is the order they appear in; a `LinkedHashMap` rather than a plain map because
 * that is the whole point of it.
 */
val PINNED_LABELS: Map<String, String> = linkedMapOf(
    "MEMORY.md" to "Knowledge Base",
    "SOUL.md" to "Soul & Identity",
    "HEARTBEAT.md" to "Heartbeat Manifest",
    "heartbeat_state.json" to "Live State",
    "PREFERENCES.md" to "Preferences",
)

/** One card in the pinned row. */
data class PinnedFile(
    val name: String,
    val label: String,
)

/** One row in the listing — a folder to descend into, or a file to open. */
data class MemoryRow(
    val name: String,
    val isDirectory: Boolean,
    val meta: String,
)

/**
 * Splits one directory listing into the pinned row and the rows below it.
 *
 * Two rules the screen depends on:
 * - **A pin is drawn only if the listing really holds that file**, so no card can lead to
 *   a file the agent does not have.
 * - **A pinned file is not repeated in the listing.** It is one file; showing it twice on
 *   one screen makes the pinned row look like decoration rather than a shortcut.
 *
 * Pinning applies at the root only. A file deeper in the tree that happens to share a
 * pinned name is a different file, and hiding it from its own folder would be a lie.
 */
fun pinnedFrom(entries: List<MemoryEntryDto>, atRoot: Boolean): List<PinnedFile> {
    if (!atRoot) return emptyList()
    val present = entries.filterNot { it.isDirectory }.mapTo(mutableSetOf()) { it.name }
    return PINNED_LABELS.mapNotNull { (name, label) ->
        if (name in present) PinnedFile(name = name, label = label) else null
    }
}

/**
 * The listing's own rows: directories first, then files, each alphabetical.
 *
 * **Sorted here rather than trusted from the agent.** The agent already emits this order,
 * but ordering is presentation and presentation is the client's — an app that emitted a
 * different order should not be able to change how this screen reads.
 */
fun rowsFrom(
    entries: List<MemoryEntryDto>,
    pinned: List<PinnedFile>,
    formatMeta: (MemoryEntryDto) -> String,
): List<MemoryRow> {
    val pinnedNames = pinned.mapTo(mutableSetOf()) { it.name }
    return entries
        .filterNot { !it.isDirectory && it.name in pinnedNames }
        .sortedWith(compareByDescending<MemoryEntryDto> { it.isDirectory }.thenBy { it.name.lowercase() })
        .map { entry ->
            MemoryRow(
                name = entry.name,
                isDirectory = entry.isDirectory,
                // A folder says nothing beyond its name: the agent sends no child count,
                // and the row must not imply one it does not have.
                meta = if (entry.isDirectory) "" else formatMeta(entry),
            )
        }
}
