package com.jarvis.app.messaging

import org.junit.Assert.assertEquals
import org.junit.Test

/** [groupSummary] — the `InboxStyle` card's own title + lines, from however many bodies are
 * currently posted. */
class NotificationGroupSummaryTest {

    @Test
    fun `one body counts as one, and is its own line`() {
        val summary = groupSummary(listOf("hello"))
        assertEquals("1 new messages", summary.title)
        assertEquals(listOf("hello"), summary.lines)
    }

    @Test
    fun `five bodies count all five in the title but show only the two most recent`() {
        val summary = groupSummary(listOf("newest", "second", "third", "fourth", "oldest"))
        assertEquals("5 new messages", summary.title)
        assertEquals(listOf("newest", "second"), summary.lines)
    }

    @Test
    fun `no bodies counts as zero`() {
        val summary = groupSummary(emptyList())
        assertEquals("0 new messages", summary.title)
        assertEquals(emptyList<String>(), summary.lines)
    }
}
