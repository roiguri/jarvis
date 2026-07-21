package com.jarvis.app.ui.chat

import com.jarvis.app.data.cache.CachedMessage
import org.junit.Assert.assertEquals
import org.junit.Test

/** [joinForExport]'s ordering: the thread's own order, never selection order. */
class MessageActionTest {

    private fun message(
        text: String,
        createdAt: String = "2026-01-01T00:00:00Z",
        localId: Long = 1,
        serverId: Int? = null,
    ) = CachedMessage(
        localId = localId,
        serverId = serverId,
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

    /**
     * All three share one `createdAt` — this app's own seed data's actual granularity, and
     * exactly the case that let a `createdAt`-keyed sort silently tie and fall back to whatever
     * order the caller passed the messages in. Selected in a scrambled order (newest tapped
     * first, then oldest, then middle) to prove the join reads the THREAD's order, not that one.
     */
    @Test
    fun `messages tied on createdAt join in serverId order, not selection order`() {
        val oldest = message("one", localId = 1, serverId = 10)
        val middle = message("two", localId = 2, serverId = 20)
        val newest = message("three", localId = 3, serverId = 30)

        val selectedInScrambledOrder = listOf(newest, oldest, middle)

        assertEquals("one\n\ntwo\n\nthree", joinForExport(selectedInScrambledOrder))
    }

    @Test
    fun `an unsent message with no serverId sorts after every synced one`() {
        val synced = message("synced", localId = 1, serverId = 10)
        val unsent = message("unsent", localId = 2, serverId = null)

        assertEquals("synced\n\nunsent", joinForExport(listOf(unsent, synced)))
    }
}
