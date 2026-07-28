package com.jarvis.app.data.attachments

import com.jarvis.app.data.model.Attachment
import com.jarvis.app.ui.chat.attachments.CoilCacheReader
import com.jarvis.app.ui.chat.attachments.attachmentCacheFile
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [AttachmentSaver.saveAttachment]'s own ordering: the on-disk attachment cache first, then — for
 * an image only — a same-device copy out of Coil's own cache, and only once both have missed does
 * [download] — a plain function, never the concrete `AttachmentFileDownloader` — ever get called.
 * Each earlier source is strictly cheaper than the next (no I/O, then local disk I/O, then a
 * network round trip), so reordering — or skipping a check — would mean paying for a fetch over the
 * network on every save, even for bytes already sitting on this same device twice over. Also pins
 * [saveDestinationFor] — the kind→collection routing every non-image kind added here relies on —
 * and the `null` [AttachmentSaver.saveAttachment] `url` a bulk save can pass when no session is
 * active. No Robolectric here: nothing in [AttachmentSaver] itself touches a real
 * [android.content.ContentResolver] — [FakeMediaStoreWriter] stands in for it, the same reasoning
 * [FakeCoilCacheReader] already gives for a real `coil3.disk.DiskCache` in `AttachmentFileCacheTest`.
 */
class AttachmentSaverTest {

    private val cacheDir = File(System.getProperty("java.io.tmpdir"), "attachment-saver-test-${System.nanoTime()}")

    @After
    fun cleanUp() {
        cacheDir.deleteRecursively()
    }

    private fun attachment(id: String, filename: String? = "photo.jpg", kind: String = "image", mimeType: String = "image/jpeg") =
        Attachment(id = id, kind = kind, mimeType = mimeType, size = 4, filename = filename)

    private fun saver(mediaStoreWriter: MediaStoreWriter) =
        AttachmentSaver(cacheDir = { cacheDir }, mediaStoreWriter = mediaStoreWriter)

    /** Fails the test the instant it's invoked — every case that must never reach the network
     * passes this rather than a lambda that silently succeeds, so a regression that DOES fetch
     * shows up as a thrown assertion, not a passing test that never checked. */
    private val neverCalledDownload: suspend (String, File, (Float) -> Unit) -> Boolean =
        { _, _, _ -> throw AssertionError("download must not be called") }

    // ---------------------------------------------------------------- promote-else-fetch order

    @Test
    fun `an already-cached attachment is saved without ever fetching or touching Coil's cache`() = runTest {
        val att = attachment("att_1")
        val local = attachmentCacheFile(cacheDir, att).apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(1, 2, 3)) }
        val writer = FakeMediaStoreWriter()
        val coilCache = FakeCoilCacheReader()

        val outcome = saver(writer).saveAttachment(
            attachment = att,
            url = "https://hub.example/v1/attachments/att_1",
            coilCache = coilCache,
            download = neverCalledDownload,
            onProgress = { throw AssertionError("no progress callback for a cache hit") },
        )

        assertEquals(AttachmentSaveOutcome.Saved, outcome)
        assertEquals(0, coilCache.copyCalls)
        assertEquals(local.name, writer.lastDisplayName)
        assertEquals("image/jpeg", writer.lastMimeType)
        assertEquals(SaveDestination.IMAGES, writer.lastDestination)
    }

    @Test
    fun `a Coil-cache hit materializes the bytes and never reaches the network`() = runTest {
        val att = attachment("att_2")
        val url = "https://hub.example/v1/attachments/att_2"
        val coilCache = FakeCoilCacheReader(mapOf(url to byteArrayOf(9, 9, 9)))
        val writer = FakeMediaStoreWriter()

        val outcome = saver(writer).saveAttachment(
            attachment = att,
            url = url,
            coilCache = coilCache,
            download = neverCalledDownload,
            onProgress = { throw AssertionError("no progress callback for a Coil-cache hit") },
        )

        assertEquals(AttachmentSaveOutcome.Saved, outcome)
        assertEquals(listOf<Byte>(9, 9, 9), attachmentCacheFile(cacheDir, att).readBytes().toList())
    }

    @Test
    fun `a full cache miss reaches the network, and the fetched bytes are what gets saved`() = runTest {
        val att = attachment("att_3")
        val url = "https://hub.example/v1/attachments/att_3"
        val writer = FakeMediaStoreWriter()
        var downloadCalled = false
        val progressValues = mutableListOf<Float?>()

        val outcome = saver(writer).saveAttachment(
            attachment = att,
            url = url,
            coilCache = FakeCoilCacheReader(),
            download = { fetchUrl, destination, onProgress ->
                downloadCalled = true
                assertEquals(url, fetchUrl)
                destination.parentFile?.mkdirs()
                destination.writeBytes(byteArrayOf(4, 5, 6))
                onProgress(1f)
                true
            },
            onProgress = { progressValues.add(it) },
        )

        assertEquals(AttachmentSaveOutcome.Saved, outcome)
        assertTrue(downloadCalled)
        // `null` first — the visible progress state a fetch must show the instant it starts,
        // before anything is known about its length (§7b) — then the real fraction `download`
        // reported, forwarded exactly as given.
        assertEquals(listOf(null, 1f), progressValues)
        assertEquals(listOf<Byte>(4, 5, 6), attachmentCacheFile(cacheDir, att).readBytes().toList())
    }

    // ---------------------------------------------------------------- honest failure, by reason

    @Test
    fun `a failed fetch reports FetchFailed and never reaches MediaStore`() = runTest {
        val att = attachment("att_4")
        val writer = FakeMediaStoreWriter()

        val outcome = saver(writer).saveAttachment(
            attachment = att,
            url = "https://hub.example/v1/attachments/att_4",
            coilCache = FakeCoilCacheReader(),
            download = { _, _, _ -> false },
            onProgress = {},
        )

        assertEquals(AttachmentSaveOutcome.FetchFailed, outcome)
        assertEquals(0, writer.insertCalls)
    }

    @Test
    fun `bytes on hand but MediaStore refusing the write reports WriteFailed`() = runTest {
        val att = attachment("att_5")
        attachmentCacheFile(cacheDir, att).apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(1)) }
        val writer = FakeMediaStoreWriter(insertResult = false)

        val outcome = saver(writer).saveAttachment(
            attachment = att,
            url = "https://hub.example/v1/attachments/att_5",
            coilCache = FakeCoilCacheReader(),
            download = neverCalledDownload,
            onProgress = {},
        )

        assertEquals(AttachmentSaveOutcome.WriteFailed, outcome)
    }

    // ---------------------------------------------------------------- the MediaStore entry's name

    @Test
    fun `a missing filename still saves, named after the attachment id like the cache file is`() = runTest {
        val att = attachment("att_6", filename = null)
        attachmentCacheFile(cacheDir, att).apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(1)) }
        val writer = FakeMediaStoreWriter()

        saver(writer).saveAttachment(
            attachment = att,
            url = "https://hub.example/v1/attachments/att_6",
            coilCache = FakeCoilCacheReader(),
            download = neverCalledDownload,
            onProgress = {},
        )

        assertEquals("att_6", writer.lastDisplayName)
    }

    // ---------------------------------------------------------------- non-image kinds skip Coil entirely

    @Test
    fun `an audio attachment never touches Coil's cache, even when the on-disk cache misses`() = runTest {
        val att = attachment("att_voice", filename = "note.ogg", kind = "audio", mimeType = "audio/ogg")
        val writer = FakeMediaStoreWriter()
        val coilCache = FakeCoilCacheReader(mapOf("irrelevant" to byteArrayOf(1)))

        val outcome = saver(writer).saveAttachment(
            attachment = att,
            url = "https://hub.example/v1/attachments/att_voice",
            coilCache = coilCache,
            download = { _, destination, _ -> destination.parentFile?.mkdirs(); destination.writeBytes(byteArrayOf(7)); true },
            onProgress = {},
        )

        assertEquals(AttachmentSaveOutcome.Saved, outcome)
        assertEquals("an audio kind must never consult Coil's image cache", 0, coilCache.copyCalls)
        assertEquals(SaveDestination.DOWNLOADS, writer.lastDestination)
    }

    @Test
    fun `a null url with nothing cached settles on FetchFailed without ever calling download`() = runTest {
        val att = attachment("att_no_session")
        val writer = FakeMediaStoreWriter()

        val outcome = saver(writer).saveAttachment(
            attachment = att,
            url = null,
            coilCache = FakeCoilCacheReader(),
            download = neverCalledDownload,
            onProgress = {},
        )

        assertEquals(AttachmentSaveOutcome.FetchFailed, outcome)
        assertEquals(0, writer.insertCalls)
    }

    @Test
    fun `a null url still saves an attachment already on disk`() = runTest {
        val att = attachment("att_already_local")
        attachmentCacheFile(cacheDir, att).apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(1)) }
        val writer = FakeMediaStoreWriter()

        val outcome = saver(writer).saveAttachment(
            attachment = att,
            url = null,
            coilCache = FakeCoilCacheReader(),
            download = neverCalledDownload,
            onProgress = {},
        )

        assertEquals(AttachmentSaveOutcome.Saved, outcome)
    }

    // ---------------------------------------------------------------- saveDestinationFor

    @Test
    fun `saveDestinationFor routes image, video, and everything else by mime`() {
        assertEquals(SaveDestination.IMAGES, saveDestinationFor("image/png"))
        assertEquals(SaveDestination.VIDEO, saveDestinationFor("video/mp4"))
        assertEquals(SaveDestination.DOWNLOADS, saveDestinationFor("audio/ogg"))
        assertEquals(SaveDestination.DOWNLOADS, saveDestinationFor("application/pdf"))
    }

    @Test
    fun `a video attachment (the 'file' cell kind) still routes to the video collection`() = runTest {
        val att = attachment("att_clip", filename = "clip.mp4", kind = "file", mimeType = "video/mp4")
        val writer = FakeMediaStoreWriter()
        attachmentCacheFile(cacheDir, att).apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(1)) }

        saver(writer).saveAttachment(
            attachment = att,
            url = "https://hub.example/v1/attachments/att_clip",
            coilCache = FakeCoilCacheReader(),
            download = neverCalledDownload,
            onProgress = {},
        )

        assertEquals(SaveDestination.VIDEO, writer.lastDestination)
    }
}

/**
 * A controllable [MediaStoreWriter] — no real [android.content.ContentResolver] behind it, so
 * this suite pins [AttachmentSaver]'s own orchestration (what gets called, in what order, with
 * what outcome) without needing a working `MediaProvider`. [insertResult] is the one thing a test
 * varies; [insertCalls]/[lastDisplayName]/[lastMimeType]/[lastDestination] are what a test reads
 * back to confirm what — and where — anything was ever handed to it.
 */
private class FakeMediaStoreWriter(private val insertResult: Boolean = true) : MediaStoreWriter {
    var insertCalls = 0
        private set
    var lastDisplayName: String? = null
        private set
    var lastMimeType: String? = null
        private set
    var lastDestination: SaveDestination? = null
        private set

    override fun insert(source: File, displayName: String, mimeType: String, destination: SaveDestination): Boolean {
        insertCalls++
        lastDisplayName = displayName
        lastMimeType = mimeType
        lastDestination = destination
        return insertResult
    }
}

/**
 * A controllable [CoilCacheReader] — no real Coil-managed disk directory or LRU eviction policy
 * behind it, the same reasoning `AttachmentFileCacheTest`'s own fake gives
 * (`ui/chat/attachments/AttachmentFileCacheTest.kt`), which this suite cannot reuse directly
 * (different package, `private` there). [copyCalls] lets a cache-hit test assert the Coil copy
 * step is skipped entirely, not just that it happens to leave the same bytes behind either way.
 */
private class FakeCoilCacheReader(private val entries: Map<String, ByteArray> = emptyMap()) : CoilCacheReader {
    var copyCalls = 0
        private set

    override fun contains(key: String): Boolean = key in entries

    override fun copyCachedBytes(key: String, destination: File): Boolean {
        copyCalls++
        val bytes = entries[key] ?: return false
        destination.parentFile?.mkdirs()
        destination.writeBytes(bytes)
        return true
    }
}
