package com.jarvis.app.data.composer

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test
    fun `one file under SEND is a stream share`() {
        assertTrue(ShareIntake.isStreamShare(Intent.ACTION_SEND, "application/pdf"))
    }

    @Test
    fun `several files under SEND_MULTIPLE are a stream share`() {
        assertTrue(ShareIntake.isStreamShare(Intent.ACTION_SEND_MULTIPLE, "video/mp4"))
    }

    @Test
    fun `prose is not a stream share, so it is never copied to disk`() {
        assertFalse(ShareIntake.isStreamShare(Intent.ACTION_SEND, "text/plain"))
    }

    @Test
    fun `a share with no declared type is not treated as files`() {
        assertFalse(ShareIntake.isStreamShare(Intent.ACTION_SEND, null))
    }

    @Test
    fun `another action is not a stream share`() {
        assertFalse(ShareIntake.isStreamShare(Intent.ACTION_VIEW, "application/pdf"))
    }
}
