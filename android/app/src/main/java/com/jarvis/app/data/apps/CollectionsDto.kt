package com.jarvis.app.data.apps

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What the collections app's `home` answers with. **These shapes belong to the agent, not the
 * hub** — see [MemoryEntryDto]'s own note; the same relay carries every app.
 *
 * The payload arrives **sorted by name and with archived collections included**; the client
 * keeps that order and decides what to hide, so neither is done here.
 */
@Serializable
data class CollectionsHomeDto(
    val collections: List<CollectionSummaryDto> = emptyList(),
)

/**
 * One collection as the home list sees it.
 *
 * **[openCount] is null exactly when the collection has no status** — it has no notion of
 * open, and reporting zero would claim everything in it is done. The count it does have is
 * [itemCount]. The payload's `has_status` is deliberately not carried: [openCount] being null
 * already says the same thing, so a second flag could only disagree with it.
 *
 * [updatedAt] is UTC ISO 8601 with a `Z`.
 */
@Serializable
data class CollectionSummaryDto(
    @SerialName("collection_id") val collectionId: Int,
    val name: String = "",
    val archived: Boolean = false,
    @SerialName("open_count") val openCount: Int? = null,
    @SerialName("item_count") val itemCount: Int = 0,
    @SerialName("updated_at") val updatedAt: String? = null,
)
