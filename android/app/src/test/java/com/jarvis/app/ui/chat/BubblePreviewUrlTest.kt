package com.jarvis.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** [bubblePreviewUrl]: which message gets a card, and for which link. */
class BubblePreviewUrlTest {

    @Test
    fun `Jarvis's messages never get a card, so their links are never fetched`() {
        // "user" and "assistant" are the only roles a message carries.
        assertNull(bubblePreviewUrl("assistant", "details at https://trailguide.co/parking"))
    }

    @Test
    fun `your own message previews its first https link`() {
        assertEquals("https://a.example.com", bubblePreviewUrl("user", "see https://a.example.com and https://b.example.com"))
    }

    @Test
    fun `your own message with no https link has no card`() {
        assertNull(bubblePreviewUrl("user", "no link here"))
        assertNull(bubblePreviewUrl("user", "plain http://cleartext.example.com"))
        assertNull(bubblePreviewUrl("user", "`https://in.code.com`"))
    }
}
