package com.jarvis.app.data.cache

import androidx.room.TypeConverter
import com.jarvis.app.data.model.ReplyQuote
import com.jarvis.app.data.model.protocolJson

/** [CachedMessage.replyTo] rides as a JSON blob through [protocolJson], like the lists beside it. */
class ReplyQuoteConverter {
    @TypeConverter
    fun fromJson(value: String?): ReplyQuote? =
        value?.takeIf { it.isNotEmpty() }?.let { protocolJson.decodeFromString(ReplyQuote.serializer(), it) }

    @TypeConverter
    fun toJson(value: ReplyQuote?): String? =
        value?.let { protocolJson.encodeToString(ReplyQuote.serializer(), it) }
}
