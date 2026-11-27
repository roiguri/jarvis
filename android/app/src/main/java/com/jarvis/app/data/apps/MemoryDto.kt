package com.jarvis.app.data.apps

import kotlinx.serialization.Serializable

/**
 * What the memory app answers with. **These shapes belong to the agent, not the hub.**
 *
 * The hub relays an app's payload without looking inside it, so nothing server-side will
 * ever reject a drift here — a change on the agent's side shows up as a screen that fails
 * to render, not as an error. That is why the same shapes are written down in this repo's
 * plan as well as the agent's: two copies of a contract nobody enforces.
 *
 * `size` and `modified` are **absent** on a directory rather than null, so a reader
 * branches on [kind] rather than on nullability.
 */
@Serializable
data class MemoryEntryDto(
    val name: String,
    val kind: String,
    val size: Long? = null,
    val modified: String? = null,
) {
    val isDirectory: Boolean get() = kind == KIND_DIR

    companion object {
        const val KIND_DIR = "dir"
    }
}

/** One directory's contents. The root echoes back as `""`, never `"/"` or `"."`. */
@Serializable
data class MemoryListingDto(
    val path: String = "",
    val entries: List<MemoryEntryDto> = emptyList(),
)

/** One file's text. */
@Serializable
data class MemoryFileDto(
    val path: String,
    val content: String,
    val modified: String? = null,
)
