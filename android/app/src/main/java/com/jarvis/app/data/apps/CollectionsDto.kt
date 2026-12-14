package com.jarvis.app.data.apps

import com.jarvis.app.data.model.Attachment
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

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

/**
 * What `collection` answers with: one collection's header and schema, and its items **in
 * display order** — by section (unsectioned last), then position. The client groups that order
 * and never re-sorts it.
 */
@Serializable
data class CollectionDetailDto(
    val collection: CollectionHeaderDto,
    val items: List<CollectionItemDto> = emptyList(),
)

/**
 * The summary again, plus the schema. [openCount] follows the same rule as
 * [CollectionSummaryDto.openCount]: null exactly when there is no status.
 */
@Serializable
data class CollectionHeaderDto(
    val name: String = "",
    val archived: Boolean = false,
    @SerialName("open_count") val openCount: Int? = null,
    @SerialName("item_count") val itemCount: Int = 0,
    @SerialName("updated_at") val updatedAt: String? = null,
    val schema: CollectionSchemaDto = CollectionSchemaDto(),
)

/**
 * What a collection's rows are made of. [status] is null when there is none, and then every
 * item's status and closed flag are null too. [sections] says whether items are grouped.
 */
@Serializable
data class CollectionSchemaDto(
    val fields: List<SchemaFieldDto> = emptyList(),
    val status: SchemaStatusDto? = null,
    val sections: Boolean = false,
)

/**
 * One declared field. [type] is an open string — `text`, `url`, `number`, `money`, `date`,
 * `rating`, `choice`, `tags` today — so a type this build has never heard of decodes fine and
 * is simply not drawn.
 */
@Serializable
data class SchemaFieldDto(
    val name: String,
    val type: String,
)

/**
 * The states an item can be in, in the order the agent declares them, and which of them count
 * as closed. [closed] may be empty — a collection that tracks a state without ever finishing.
 */
@Serializable
data class SchemaStatusDto(
    val states: List<String> = emptyList(),
    val closed: List<String> = emptyList(),
)

/**
 * One row. **[closed] is the agent's own precomputed answer and is never derived** from
 * [status] here; it is null exactly when the collection has no status.
 *
 * [fields] holds only fields that have a value, each as the raw JSON the agent sent. Decoding a
 * value needs the schema's declared type for its key, which an item does not carry, so it is
 * done per field by `decodeFieldValue` — and a value that does not fit its type costs the row
 * that one chip, never the whole answer.
 */
@Serializable
data class CollectionItemDto(
    @SerialName("item_id") val itemId: Int,
    val title: String = "",
    val notes: String? = null,
    val section: String? = null,
    val status: String? = null,
    val closed: Boolean? = null,
    val fields: Map<String, JsonElement> = emptyMap(),
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
)

/**
 * What `update_item` and `quick_add` answer with: the item as it now stands. Its [item]'s status
 * is what the agent says the item is, which is what a confirmation names — never what was asked
 * for — and its id is how a new item is found in the re-read list.
 */
@Serializable
data class ItemResponseDto(val item: CollectionItemDto)

/** What `delete_item` answers with: the id of the item that is gone. */
@Serializable
data class ItemDeletedDto(val deleted: Int)

/**
 * What `collections/file` answers with: a hub attachment id and display metadata for one stored
 * file on the agent, ready to fetch via `/v1/attachments/{attachmentId}` and hand to the existing
 * attachment viewers.
 */
@Serializable
data class ResolvedFileDto(
    @SerialName("attachment_id") val attachmentId: String,
    val kind: String = "file",
    @SerialName("mime_type") val mimeType: String = "application/octet-stream",
    val filename: String? = null,
    val size: Int = 0,
    val width: Int? = null,
    val height: Int? = null,
    @SerialName("blur_preview") val blurPreview: String? = null,
    @SerialName("duration_ms") val durationMs: Int? = null,
) {
    fun toAttachment(): Attachment = Attachment(
        id = attachmentId,
        kind = kind,
        mimeType = mimeType,
        size = size,
        width = width,
        height = height,
        blurPreview = blurPreview,
        filename = filename,
        durationMs = durationMs,
    )
}
