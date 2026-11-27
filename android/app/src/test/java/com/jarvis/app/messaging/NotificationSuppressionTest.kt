package com.jarvis.app.messaging

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [shouldPostNotification] — the post-vs-suppress call, by foreground state alone. */
class NotificationSuppressionTest {

    @Test
    fun `posts when the chat is not foreground`() {
        assertTrue(shouldPostNotification(chatForeground = false))
    }

    @Test
    fun `suppresses when the chat is foreground`() {
        assertFalse(shouldPostNotification(chatForeground = true))
    }
}
