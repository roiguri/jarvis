package com.jarvis.app.ui.chat

import com.jarvis.app.data.cache.CachedMessage
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [joinForExport]'s two jobs: sanitizing each message's markdown to plain text, and ordering the
 * thread's own way — never selection order.
 */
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
    fun `a plain-text message with no markdown is unchanged by sanitizing`() {
        val plain = "Just a plain message, no markdown here."
        assertEquals(plain, joinForExport(listOf(message(plain))))
    }

    /**
     * One message covering every rule at once: a heading loses its `#`, bold loses its `**`, the
     * link keeps both its label and its destination (`label (url)`), inline code keeps its
     * content verbatim with the backticks gone, and the list becomes one bulleted line per item.
     * Block separation survives as blank lines between the heading/paragraph/list, and the two
     * list items join tight on a single newline — the same structure `plainTextOfBlocks` already
     * gives a notification body, just with a link rendered for an export instead.
     */
    @Test
    fun `sanitizes a heading, bold, a link, inline code, and a list to plain text`() {
        val markdown = """
            # Heading

            **bold** and a [link](https://example.com) and `code`

            - item one
            - item two
        """.trimIndent()

        val expected = "Heading\n\nbold and a link (https://example.com) and code\n\n• item one\n• item two"

        assertEquals(expected, joinForExport(listOf(message(markdown))))
    }

    @Test
    fun `multiple markdown messages are each sanitized, then joined thread-ordered`() {
        val first = message("**Hello** [there](https://example.com)", localId = 1, serverId = 10)
        val second = message("# Second\n\nplain line", localId = 2, serverId = 20)

        // Passed in reverse of thread order — the join must still read oldest to newest.
        val expected = "Hello there (https://example.com)\n\nSecond\n\nplain line"
        assertEquals(expected, joinForExport(listOf(second, first)))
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
