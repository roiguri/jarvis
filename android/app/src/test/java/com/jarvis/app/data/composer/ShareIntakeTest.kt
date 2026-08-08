package com.jarvis.app.data.composer

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShareIntakeTest {

    @Test
    fun `a plain text share becomes a request`() {
        val request = ShareIntake.textRequest(
            action = Intent.ACTION_SEND,
            type = "text/plain",
            text = "https://example.com",
        )
        assertEquals("https://example.com", request?.text)
    }

    @Test
    fun `shared text is trimmed on the way in`() {
        val request = ShareIntake.textRequest(
            action = Intent.ACTION_SEND,
            type = "text/plain",
            text = "  a note\n",
        )
        assertEquals("a note", request?.text)
    }

    @Test
    fun `another action is not a share`() {
        assertNull(
            ShareIntake.textRequest(
                action = Intent.ACTION_VIEW,
                type = "text/plain",
                text = "https://example.com",
            ),
        )
    }

    @Test
    fun `a non-text type is not a text share`() {
        assertNull(
            ShareIntake.textRequest(
                action = Intent.ACTION_SEND,
                type = "image/jpeg",
                text = "a caption",
            ),
        )
    }

    @Test
    fun `a missing type is not a text share`() {
        assertNull(ShareIntake.textRequest(action = Intent.ACTION_SEND, type = null, text = "hello"))
    }

    @Test
    fun `blank shared text is nothing to compose`() {
        assertNull(
            ShareIntake.textRequest(action = Intent.ACTION_SEND, type = "text/plain", text = "   "),
        )
    }

    @Test
    fun `an absent extra is nothing to compose`() {
        assertNull(
            ShareIntake.textRequest(action = Intent.ACTION_SEND, type = "text/plain", text = null),
        )
    }
}
