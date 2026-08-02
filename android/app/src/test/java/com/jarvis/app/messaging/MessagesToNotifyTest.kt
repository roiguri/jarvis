package com.jarvis.app.messaging

import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.Role
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [messagesToNotify] — the pure selection [JarvisMessagingService.onMessageReceived] applies
 * to whatever [com.jarvis.app.data.events.EventStream.syncOnce] returns. Extracted from that
 * callback so this selection is pinned without a live FCM callback, a
 * [com.jarvis.app.data.push.NotifiedCursorStore], or a [Notifier] underneath it.
 */
class MessagesToNotifyTest {

    private fun message(id: Int, role: Role) =
        Message(id = id, role = role, createdAt = "2026-07-11T12:00:00Z", text = "m$id")

    @Test
    fun `a user message is never notified`() {
        val merged = listOf(message(1, Role.USER))

        assertEquals(emptyList<Message>(), messagesToNotify(merged, lastNotifiedId = 0))
    }

    @Test
    fun `an assistant message at or below the cursor is excluded, one above it is not`() {
        val merged = listOf(message(5, Role.ASSISTANT), message(6, Role.ASSISTANT), message(7, Role.ASSISTANT))

        assertEquals(listOf(message(7, Role.ASSISTANT)), messagesToNotify(merged, lastNotifiedId = 6))
    }

    @Test
    fun `only assistant messages above the cursor are returned, oldest first`() {
        val merged = listOf(
            message(1, Role.USER),
            message(2, Role.ASSISTANT),
            message(3, Role.USER),
            message(4, Role.ASSISTANT),
        )

        assertEquals(
            listOf(message(2, Role.ASSISTANT), message(4, Role.ASSISTANT)),
            messagesToNotify(merged, lastNotifiedId = 0),
        )
    }
}
