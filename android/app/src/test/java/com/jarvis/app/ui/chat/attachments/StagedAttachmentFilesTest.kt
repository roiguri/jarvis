package com.jarvis.app.ui.chat.attachments

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/**
 * The one line every producer of inbound bytes had its own copy of. Pure JVM — `cacheDir` is the
 * single Android touchpoint and it is passed in, so this needs no Robolectric.
 */
class StagedAttachmentFilesTest {

    private val cacheDir = Files.createTempDirectory("staged").toFile()

    @Test
    fun `the parent directory is created on first touch`() {
        val file = stagedAttachmentFile(cacheDir, "voice_notes", "take.ogg")

        assertTrue("the directory a producer writes into must exist before it writes", file.parentFile!!.isDirectory)
    }

    @Test
    fun `the file lands under the bucket its producer named`() {
        val file = stagedAttachmentFile(cacheDir, "camera_captures", "shot.jpg")

        assertEquals("camera_captures", file.parentFile?.name)
        assertEquals("shot.jpg", file.name)
    }

    @Test
    fun `producers keep separate buckets rather than sharing one`() {
        val take = stagedAttachmentFile(cacheDir, "voice_notes", "a.ogg")
        val capture = stagedAttachmentFile(cacheDir, "camera_captures", "a.jpg")

        assertNotEquals(take.parentFile, capture.parentFile)
    }

    @Test
    fun `two files in one bucket do not collide`() {
        val first = stagedAttachmentFile(cacheDir, "voice_notes", "one.ogg")
        val second = stagedAttachmentFile(cacheDir, "voice_notes", "two.ogg")

        assertNotEquals(first, second)
        assertEquals(first.parentFile, second.parentFile)
    }

    @Test
    fun `an existing bucket is reused rather than failing the second time`() {
        stagedAttachmentFile(cacheDir, "voice_notes", "one.ogg")

        val second = stagedAttachmentFile(cacheDir, "voice_notes", "two.ogg")

        assertTrue(second.parentFile!!.isDirectory)
    }
}
