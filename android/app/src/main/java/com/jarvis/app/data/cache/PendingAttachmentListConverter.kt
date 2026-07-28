package com.jarvis.app.data.cache

import androidx.room.TypeConverter
import com.jarvis.app.data.model.PendingAttachment
import com.jarvis.app.data.model.protocolJson
import kotlinx.serialization.builtins.ListSerializer

/**
 * Mirrors [AttachmentListConverter] — Room has no column type for a list, so
 * [CachedMessage.pendingAttachments] rides as a JSON blob through the same [protocolJson] too.
 */
class PendingAttachmentListConverter {
    @TypeConverter
    fun fromJson(value: String): List<PendingAttachment> =
        if (value.isEmpty()) {
            emptyList()
        } else {
            protocolJson.decodeFromString(ListSerializer(PendingAttachment.serializer()), value)
        }

    @TypeConverter
    fun toJson(value: List<PendingAttachment>): String =
        protocolJson.encodeToString(ListSerializer(PendingAttachment.serializer()), value)
}
