package com.jarvis.app.data.composer

import org.junit.Assert.assertEquals
import org.junit.Test

class DraftAppendTest {

    @Test
    fun `an empty draft becomes the addition`() {
        assertEquals("look at this", appendedDraft(current = "", addition = "look at this"))
    }

    @Test
    fun `an existing draft is kept and separated by a space`() {
        assertEquals(
            "remind me about https://example.com",
            appendedDraft(current = "remind me about", addition = "https://example.com"),
        )
    }

    @Test
    fun `a draft already ending in whitespace is not given a second space`() {
        assertEquals(
            "remind me about https://example.com",
            appendedDraft(current = "remind me about ", addition = "https://example.com"),
        )
    }

    @Test
    fun `shared text is trimmed, so the caret does not land below the words`() {
        assertEquals("a note", appendedDraft(current = "", addition = "\n  a note  \n\n"))
    }

    @Test
    fun `a blank addition leaves the draft exactly as it was`() {
        assertEquals("half a thought", appendedDraft(current = "half a thought", addition = "   "))
    }

    @Test
    fun `a whitespace-only draft is replaced rather than padded`() {
        assertEquals("a note", appendedDraft(current = "   ", addition = "a note"))
    }

    @Test
    fun `the addition keeps its own internal newlines`() {
        assertEquals(
            "one two\nthree",
            appendedDraft(current = "one", addition = "two\nthree"),
        )
    }
}
