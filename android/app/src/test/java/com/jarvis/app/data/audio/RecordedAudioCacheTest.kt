package com.jarvis.app.data.audio

import com.jarvis.app.data.model.Attachment
import com.jarvis.app.ui.chat.attachments.attachmentCacheFile
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [RecordedAudioCache.promote] — a plain [File] move, so it needs neither Robolectric nor a real
 * [android.content.Context]. What matters: the temp file's bytes land at the exact path
 * [attachmentCacheFile] already keys a downloaded attachment by, the original is gone once it
 * does, and every way this can go wrong (no file at [uri], a non-`file://` [uri]) is swallowed
 * rather than thrown — [com.jarvis.app.data.outbox.MessageSender]'s own tests cover that this
 * never reaches as far as failing a send.
 */
class RecordedAudioCacheTest {

    private val cacheRoot = File(System.getProperty("java.io.tmpdir"), "recorded-audio-cache-test-${System.nanoTime()}")
    private val cache = RecordedAudioCache(cacheDir = { cacheRoot })

    @After
    fun tearDown() {
        cacheRoot.deleteRecursively()
    }

    private fun attachment(id: String) = Attachment(id = id, kind = "audio", mimeType = "audio/ogg", size = 3)

    @Test
    fun `promote moves the temp file's bytes to the attachment cache path`() {
        val source = File(cacheRoot, "voice_notes/take.ogg").apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(9, 8, 7)) }
        val attachment = attachment("att_1")

        cache.promote("file://${source.absolutePath}", attachment)

        val destination = attachmentCacheFile(cacheRoot, attachment)
        assertTrue("the bytes must now be at the cache's own path", destination.exists())
        assertArrayEquals(byteArrayOf(9, 8, 7), destination.readBytes())
    }

    @Test
    fun `promote is a move, not a copy — the temp file is gone afterward`() {
        val source = File(cacheRoot, "voice_notes/take.ogg").apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(1)) }

        cache.promote("file://${source.absolutePath}", attachment("att_1"))

        assertFalse(source.exists())
    }

    @Test
    fun `promote on a uri with no file behind it is swallowed, not thrown`() {
        val missing = File(cacheRoot, "voice_notes/gone.ogg")

        cache.promote("file://${missing.absolutePath}", attachment("att_1"))

        // Reaching this line at all is the assertion — a throw would have failed the test.
        assertFalse(attachmentCacheFile(cacheRoot, attachment("att_1")).exists())
    }

    @Test
    fun `promote on a non-file uri is a no-op, never reached as a rename`() {
        cache.promote("content://picked/some-doc", attachment("att_1"))

        assertFalse(attachmentCacheFile(cacheRoot, attachment("att_1")).exists())
    }
}
