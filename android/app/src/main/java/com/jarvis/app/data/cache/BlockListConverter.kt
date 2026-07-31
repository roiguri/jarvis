package com.jarvis.app.data.cache

import androidx.room.TypeConverter
import com.jarvis.app.data.model.Block
import com.jarvis.app.data.model.BlockSerializer
import com.jarvis.app.data.model.protocolJson
import kotlinx.serialization.builtins.ListSerializer

/**
 * Room has no column type for a list, so [CachedMessage.blocks] rides as a JSON blob — through
 * the same [protocolJson] the wire itself decodes, not a second ad-hoc encoder. A [Block] this
 * app cannot render is already opaque by the time it reaches here ([BlockSerializer] decided
 * that on the way in from the wire); this converter only round-trips it unchanged.
 */
class BlockListConverter {
    @TypeConverter
    fun fromJson(value: String): List<Block> =
        if (value.isEmpty()) {
            emptyList()
        } else {
            protocolJson.decodeFromString(ListSerializer(BlockSerializer), value)
        }

    @TypeConverter
    fun toJson(value: List<Block>): String =
        protocolJson.encodeToString(ListSerializer(BlockSerializer), value)
}
