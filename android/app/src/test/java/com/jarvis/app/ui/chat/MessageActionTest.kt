package com.jarvis.app.ui.chat

import com.jarvis.app.data.cache.CachedMessage
import org.junit.Assert.assertEquals
import org.junit.Test

/** [joinForExport]'s single-message path: a lone message must come back verbatim. */
class MessageActionTest {

    private fun message(text: String, createdAt: String = "2026-01-01T00:00:00Z", localId: Long = 1) =
        CachedMessage(
            localId = localId,
            serverId = null,
            clientMsgId = null,
            role = "user",
            text = text,
            createdAt = createdAt,
            sendState = "SENT",
        )

    @Test
    fun `one message exports its raw text verbatim, no separator or label`() {
        val markdown = "**bold** and a [link](https://example.com)\n\n- one\n- two"
        assertEquals(markdown, joinForExport(listOf(message(markdown))))
    }
}
