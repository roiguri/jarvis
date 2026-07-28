package com.jarvis.app.data.cache

import androidx.room.TypeConverter
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.model.protocolJson
import kotlinx.serialization.builtins.ListSerializer

/**
 * Room has no column type for a list, so [CachedMessage.attachments] rides as a JSON blob —
 * through the same [protocolJson] the wire itself decodes, not a second ad-hoc encoder.
 */
class AttachmentListConverter {
    @TypeConverter
    fun fromJson(value: String): List<Attachment> =
        if (value.isEmpty()) {
            emptyList()
        } else {
            protocolJson.decodeFromString(ListSerializer(Attachment.serializer()), value)
        }

    @TypeConverter
    fun toJson(value: List<Attachment>): String =
        protocolJson.encodeToString(ListSerializer(Attachment.serializer()), value)
}
