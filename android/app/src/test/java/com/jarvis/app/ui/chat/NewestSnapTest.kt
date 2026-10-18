package com.jarvis.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NewestSnapTest {
    @Test
    fun `a near start animates the whole way`() {
        assertNull(newestSnapIndex(0))
        assertNull(newestSnapIndex(30))
    }

    @Test
    fun `a far start snaps near the newest first, however deep`() {
        assertEquals(12, newestSnapIndex(31))
        assertEquals(12, newestSnapIndex(8_000))
    }
}
