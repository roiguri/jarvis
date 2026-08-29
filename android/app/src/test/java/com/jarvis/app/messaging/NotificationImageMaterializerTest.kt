package com.jarvis.app.messaging

import android.content.Context
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.ui.chat.attachments.CoilCacheReader
import com.jarvis.app.ui.chat.attachments.attachmentCacheFile
import com.jarvis.app.ui.chat.attachments.attachmentCacheFolder
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * [NotificationImageMaterializer] — fetch-then-materialise as one unit (`push.md` §15), pinned
 * against fakes for both [ImageFetch] and [CoilCacheReader], never a real Coil pipeline: this
 * suite only has to prove the orchestration (no session skips the fetch; a cached destination
 * skips it too; a fetch that never lands a matching cache entry, whether it threw or simply
 * wrote nothing, falls back to `null` the same way) — [materializeAttachmentImage]'s own
 * copy-or-no-op logic is already [com.jarvis.app.ui.chat.attachments.AttachmentFileCacheTest]'s
 * material, not this file's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NotificationImageMaterializerTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    /** See `AttachmentFileCacheTest.resetFileProviderCache`'s own KDoc — this suite's real
     * `FileProvider` calls share that authority, so it needs the same reset for the same reason. */
    @Before
    fun resetFileProviderCache() {
        val cacheField = FileProvider::class.java.getDeclaredField("sCache")
        cacheField.isAccessible = true
        (cacheField.get(null) as MutableMap<*, *>).clear()
    }

    @After
    fun tearDown() {
        attachmentCacheFolder(context.cacheDir, ATTACHMENT_ID).deleteRecursively()
    }

    private fun materializer(
        baseUrl: String? = "https://hub.example",
        fetch: ImageFetch = ImageFetch {},
        coilCache: CoilCacheReader = FakeCoilCacheReader(),
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) = NotificationImageMaterializer(
        context = context,
        cacheDir = { context.cacheDir },
        baseUrl = { baseUrl },
        fetch = fetch,
        coilCache = coilCache,
        ioDispatcher = ioDispatcher,
    )

    private val attachment = Attachment(id = ATTACHMENT_ID, kind = "image", mimeType = "image/jpeg", size = 4)

    @Test
    fun `no session never attempts a fetch and resolves to nothing`() = runTest {
        val fetch = FakeImageFetch()

        val uri = materializer(baseUrl = null, fetch = fetch).uriFor(attachment)

        assertNull(uri)
        assertEquals(0, fetch.callCount)
    }

    @Test
    fun `a successful fetch is materialised into the attachment cache and resolved to a content uri`() = runTest {
        val bytes = byteArrayOf(1, 2, 3, 4)
        val coilCache = FakeCoilCacheReader()
        // The real ImageLoader.execute() populates Coil's own disk cache as a side effect of a
        // successful fetch — this fake stands in for that side effect by landing the same bytes
        // under the same key materializeAttachmentImage will read back.
        val fetch = FakeImageFetch { url -> coilCache.entries[url] = bytes }

        val uri = materializer(fetch = fetch, coilCache = coilCache).uriFor(attachment)

        assertEquals(1, fetch.callCount)
        assertEquals("content", uri?.scheme)
        assertArrayEquals(bytes, attachmentCacheFile(context.cacheDir, attachment).readBytes())
    }

    @Test
    fun `a temp orphaned by an earlier interrupted attempt never becomes the destination`() = runTest {
        val destination = attachmentCacheFile(context.cacheDir, attachment)
        destination.parentFile?.mkdirs()
        // A truncated leftover — what a process killed mid-copy orphans, since each attempt writes
        // its own temp rather than clearing a shared one. It must never be read, and above all
        // must never be what ends up at the destination.
        val orphan = File(destination.parentFile, "${destination.name}.123456789.tmp")
        orphan.writeBytes(byteArrayOf(0xDE.toByte(), 0xAD.toByte()))
        val freshBytes = byteArrayOf(5, 6, 7, 8)
        val coilCache = FakeCoilCacheReader()
        val fetch = FakeImageFetch { url -> coilCache.entries[url] = freshBytes }

        val uri = materializer(fetch = fetch, coilCache = coilCache).uriFor(attachment)

        assertEquals("content", uri?.scheme)
        assertArrayEquals(freshBytes, destination.readBytes())
        // The fresh attempt's own temp is gone; only the orphan and the destination remain, and
        // the orphan's bytes went nowhere.
        assertArrayEquals(byteArrayOf(0xDE.toByte(), 0xAD.toByte()), orphan.readBytes())
    }

    @Test
    fun `an already-materialised destination is reused without asking the fetch seam at all`() = runTest {
        val destination = attachmentCacheFile(context.cacheDir, attachment)
        destination.parentFile?.mkdirs()
        destination.writeBytes(byteArrayOf(9))
        val fetch = FakeImageFetch()

        val uri = materializer(fetch = fetch).uriFor(attachment)

        assertEquals(0, fetch.callCount)
        assertEquals("content", uri?.scheme)
    }

    @Test
    fun `a fetch that throws resolves to nothing, and writes nothing to disk`() = runTest {
        val fetch = FakeImageFetch { error("hub unreachable") }

        val uri = materializer(fetch = fetch).uriFor(attachment)

        assertNull(uri)
        assertTrue(attachmentCacheFolder(context.cacheDir, ATTACHMENT_ID).listFiles().isNullOrEmpty())
    }

    @Test
    fun `a fetch that lands nothing in the Coil cache resolves to nothing, the same as a thrown fetch`() = runTest {
        // The fetch itself raises no exception — the same shape a fetch that quietly failed to
        // write (an evicted entry, a truncated write Coil itself discarded) would leave behind.
        val fetch = FakeImageFetch()

        val uri = materializer(fetch = fetch, coilCache = FakeCoilCacheReader()).uriFor(attachment)

        assertNull(uri)
        assertTrue(attachmentCacheFolder(context.cacheDir, ATTACHMENT_ID).listFiles().isNullOrEmpty())
    }

    @Test
    fun `a fetch that outlives IMAGE_MATERIALIZE_TIMEOUT_MS is bounded rather than left to hang`() = runTest {
        // Sharing this test's own scheduler, rather than the real Dispatchers.IO default, is what
        // lets a virtual delay past the bound resolve deterministically — see uriFor's own doc for
        // why the timeout has to share a dispatcher with the work it bounds in the first place.
        val dispatcher = StandardTestDispatcher(testScheduler)
        val coilCache = FakeCoilCacheReader()
        // The fetch lands its bytes, but only after outstaying the bound. That is what makes this
        // test discriminating: without a working timeout the delay simply completes, the bytes are
        // there, and uriFor resolves a real content URI. A fetch that never landed anything would
        // answer null either way — through the ordinary empty-cache fallback — and prove nothing
        // about the bound at all.
        val fetch = FakeImageFetch { url ->
            delay(IMAGE_MATERIALIZE_TIMEOUT_MS + 1_000)
            coilCache.entries[url] = byteArrayOf(1, 2, 3, 4)
        }

        val uri = materializer(fetch = fetch, coilCache = coilCache, ioDispatcher = dispatcher).uriFor(attachment)

        assertNull(uri)
        // Nothing reached the cache either — a bounded fetch leaves no half-written state behind.
        assertTrue(attachmentCacheFolder(context.cacheDir, ATTACHMENT_ID).listFiles().isNullOrEmpty())
    }
}

private const val ATTACHMENT_ID = "att_notif_img"

/** [NotificationImageMaterializer]'s own seam over the Coil fetch, faked so a test can force
 * either outcome — a normal return (simulating a successful or silently-failed fetch, depending
 * on whether [onFetch] also lands bytes in a paired [FakeCoilCacheReader]) or a thrown exception
 * (simulating a hard network failure) — without a real network call behind either. */
private class FakeImageFetch(private val onFetch: suspend (String) -> Unit = {}) : ImageFetch {
    var callCount = 0
        private set

    override suspend fun fetch(imageUrl: String) {
        callCount++
        onFetch(imageUrl)
    }
}

/** The same fake shape [com.jarvis.app.ui.chat.attachments.AttachmentFileCacheTest] already uses
 * for [CoilCacheReader] — a mutable map so [FakeImageFetch] can land bytes into it as its own
 * stand-in for Coil's real disk-cache write, never a real [coil3.disk.DiskCache]. */
private class FakeCoilCacheReader : CoilCacheReader {
    val entries = mutableMapOf<String, ByteArray>()

    override fun contains(key: String): Boolean = key in entries

    override fun copyCachedBytes(key: String, destination: File): Boolean {
        val bytes = entries[key] ?: return false
        destination.parentFile?.mkdirs()
        destination.writeBytes(bytes)
        return true
    }
}
