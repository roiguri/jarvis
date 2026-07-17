package com.jarvis.app.data.events

import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.chat.MessageDto
import com.jarvis.app.data.chat.toMessage
import com.jarvis.app.data.model.protocolJson

/**
 * Applies a persistent SSE event to the cache. Split from the connection ([EventStream]) so
 * the decode-and-apply — the half that has to be right — is tested without a socket.
 *
 * Only the two **persistent** events are handled: `message_created` inserts (or reconciles
 * the app's own echo onto the row it already holds, via the cache's adopt), and
 * `message_updated` updates the row it names — the delivered ✓✓. The ephemeral events (tool
 * chips, deltas) carry no `id:` and are ignored here; they arrive with streaming, later.
 *
 * A `data:` that will not decode is dropped, not thrown: one malformed frame must not tear
 * down the stream.
 */
class ChatEventHandler(private val cache: MessageCache) {

    suspend fun handle(eventName: String, data: String) {
        val message = runCatching {
            protocolJson.decodeFromString(MessageDto.serializer(), data).toMessage()
        }.getOrNull() ?: return

        when (eventName) {
            EVENT_MESSAGE_CREATED -> cache.adopt(message)
            EVENT_MESSAGE_UPDATED -> cache.applyUpdate(message)
            else -> Unit
        }
    }

    companion object {
        const val EVENT_MESSAGE_CREATED = "message_created"
        const val EVENT_MESSAGE_UPDATED = "message_updated"
    }
}
