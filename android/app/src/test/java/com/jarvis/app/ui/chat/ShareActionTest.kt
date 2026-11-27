package com.jarvis.app.ui.chat

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.jarvis.app.data.cache.CachedMessage
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.ui.chat.attachments.CoilCacheReader
import com.jarvis.app.ui.chat.attachments.attachmentCacheFile
import com.jarvis.app.ui.chat.attachments.attachmentDiskCacheKey
import com.jarvis.app.ui.chat.attachments.attachmentUrl
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * The bug this slice fixes: a media-only selection used to reduce to [joinForExport]'s empty
 * string for both Copy and Share, so Copy silently wrote nothing to the clipboard and Share sent
 * an empty message. [shareIntent] pins the kind-aware branching that replaces it;
 * [selectionAttachmentsPresent] pins the "never fetch, only ever read what's already local (or
 * copy it out of Coil's own image cache)" rule (decided with the user) that gates Share the same
 * way [selectionCarriesText] gates Copy; [resolveLocalAttachment] pins turning a present
 * attachment into something shareable; [ShareAction] pins the whole thing wired together,
 * including refusing a partial share. [FakeCoilCacheReader] stands in for Coil's own
 * [coil3.disk.DiskCache] throughout — no real Coil-managed disk directory needed to pin any of
 * this, the same reasoning `AttachmentFileCacheTest` gives for [materializeAttachmentImage]
 * (`ui/chat/attachments/AttachmentFileCache.kt`) directly.
 *
 * Robolectric throughout — real `Intent`/`Uri`/`FileProvider`, the same reasoning
 * `AttachmentFileCacheTest` already gives for this area. Cache checks resolve against the real
 * [Context.getCacheDir] — the app's `file_paths.xml` only ever declares `attachment_files/` under
 * the real cache dir as a `FileProvider` root, the same reason `AttachmentFileCacheTest` never
 * uses a made-up directory either. `ShareAction.perform` needs an actual [Activity] context, not
 * a bare Application one: Android refuses `startActivity` from a non-Activity context without
 * `FLAG_ACTIVITY_NEW_TASK` — a restriction this test exists to route around, not one
 * [ShareAction] itself should ever add a flag to satisfy, since the real caller
 * (`ChatScreen`'s `LocalContext.current`) is always an Activity context already.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ShareActionTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val activity = Robolectric.buildActivity(Activity::class.java).create().get()

    /** A hub every test shares — real enough to build an [attachmentUrl] from, never actually
     * dialled: [FakeCoilCacheReader] is the only thing that ever reads a key built from it. */
    private val baseUrl = "https://hub.example"

    /** Empty unless a test says otherwise — every existing attachment in this suite is either
     * already in [attachmentCacheFile] or genuinely uncached anywhere, so an empty Coil cache
     * reproduces this suite's pre-existing behaviour exactly. */
    private val noCoilCache = FakeCoilCacheReader()

    private val attachmentFilesDir = File(context.cacheDir, "attachment_files")

    /** See `AttachmentFileCacheTest`/`CameraCaptureTest`'s own KDoc — every real-`FileProvider`
     * suite shares one authority and needs this reset for the same reason. */
    @Before
    fun resetFileProviderCache() {
        val cacheField = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache")
        cacheField.isAccessible = true
        (cacheField.get(null) as MutableMap<*, *>).clear()
    }

    @After
    fun cleanUpCachedFiles() {
        attachmentFilesDir.deleteRecursively()
    }

    private fun message(
        text: String,
        localId: Long = 1,
        serverId: Int? = 10,
        attachments: List<Attachment> = emptyList(),
    ) = CachedMessage(
        localId = localId,
        serverId = serverId,
        clientMsgId = null,
        role = "user",
        text = text,
        createdAt = "2026-01-01T00:00:00Z",
        sendState = "SENT",
        attachments = attachments,
    )

    private fun attachment(id: String, mimeType: String = "image/jpeg") =
        Attachment(id = id, kind = "image", mimeType = mimeType, size = 1024)

    private fun shareable(id: String, mimeType: String = "image/jpeg") =
        ShareableAttachment(uri = Uri.parse("content://com.jarvis.app.fileprovider/attachment_files/$id"), mimeType = mimeType)

    // ---------------------------------------------------------------- shareIntent

    @Test
    fun `no attachments builds plain ACTION_SEND text-plain, unchanged from before`() {
        val intent = shareIntent(emptyList(), "hello there")

        assertEquals(Intent.ACTION_SEND, intent.action)
        assertEquals("text/plain", intent.type)
        assertEquals("hello there", intent.getStringExtra(Intent.EXTRA_TEXT))
        assertNull(intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
    }

    @Test
    fun `one attachment and no text uses plain ACTION_SEND, not the _MULTIPLE form`() {
        val photo = shareable("att_1", "image/png")

        val intent = shareIntent(listOf(photo), text = "")

        assertEquals(Intent.ACTION_SEND, intent.action)
        assertEquals("image/png", intent.type)
        assertEquals(photo.uri, intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        assertNull("a blank export must never ride as EXTRA_TEXT", intent.getStringExtra(Intent.EXTRA_TEXT))
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }

    /**
     * Device-found: `FLAG_GRANT_READ_URI_PERMISSION` grants against the intent's `data`/
     * `ClipData`, never against its extras — a stream sitting only in `EXTRA_STREAM` reaches the
     * receiver with no permission to open it. The single-attachment branch happened to survive
     * without this (the framework migrates a lone `EXTRA_STREAM` into `ClipData` on its own), but
     * it is pinned explicitly here too rather than left to that migration.
     */
    @Test
    fun `the single-attachment intent carries its own ClipData too, not just EXTRA_STREAM`() {
        val photo = shareable("att_1", "image/png")

        val intent = shareIntent(listOf(photo), text = "")

        val clipData = intent.clipData
        assertEquals("must carry exactly one ClipData item, matching the one stream", 1, clipData?.itemCount)
        assertEquals(photo.uri, clipData?.getItemAt(0)?.uri)
    }

    @Test
    fun `one attachment WITH text uses the _MULTIPLE form, not plain SEND`() {
        val photo = shareable("att_1")

        val intent = shareIntent(listOf(photo), text = "look at this")

        assertEquals(Intent.ACTION_SEND_MULTIPLE, intent.action)
        assertEquals(listOf(photo.uri), intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java))
        assertEquals("look at this", intent.getStringExtra(Intent.EXTRA_TEXT))
    }

    @Test
    fun `several attachments and no text build _MULTIPLE with every stream, no EXTRA_TEXT`() {
        val a = shareable("att_1")
        val b = shareable("att_2")

        val intent = shareIntent(listOf(a, b), text = "")

        assertEquals(Intent.ACTION_SEND_MULTIPLE, intent.action)
        assertEquals(listOf(a.uri, b.uri), intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java))
        assertNull(intent.getStringExtra(Intent.EXTRA_TEXT))
    }

    /**
     * The bug itself, reproduced at the `shareIntent` level: a 3-attachment `/attach` bundle
     * (image + voice note + PDF, the real device case) whose URIs sat only in `EXTRA_STREAM`
     * arrived at the receiver ungrantable, which read as "only the text came through" even
     * though the chooser correctly listed all three. Every attachment must land as its own
     * [android.content.ClipData.Item], in the same order `EXTRA_STREAM` carries them, alongside
     * the grant flag — `ClipData` is what the flag actually grants against.
     */
    @Test
    fun `a multi-attachment intent carries ClipData with one item per attachment and the grant flag`() {
        val image = shareable("att_image", "image/jpeg")
        val voiceNote = shareable("att_voice", "audio/ogg")
        val pdf = shareable("att_pdf", "application/pdf")

        val intent = shareIntent(listOf(image, voiceNote, pdf), text = "")

        val clipData = intent.clipData
        assertEquals(3, clipData?.itemCount)
        assertEquals(
            listOf(image.uri, voiceNote.uri, pdf.uri),
            (0 until (clipData?.itemCount ?: 0)).map { clipData?.getItemAt(it)?.uri },
        )
        assertTrue(
            "ClipData without the grant flag still leaves the receiver unable to open the URIs",
            intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0,
        )
    }

    @Test
    fun `a mixed text-plus-photo selection carries both streams and text`() {
        val photo = shareable("att_1")

        val intent = shareIntent(listOf(photo), text = "from the trip")

        assertEquals(Intent.ACTION_SEND_MULTIPLE, intent.action)
        assertEquals(listOf(photo.uri), intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java))
        assertEquals("from the trip", intent.getStringExtra(Intent.EXTRA_TEXT))
    }

    @Test
    fun `same-mime attachments advertise that exact type`() {
        val intent = shareIntent(listOf(shareable("a", "image/png"), shareable("b", "image/png")), text = "")
        assertEquals("image/png", intent.type)
    }

    @Test
    fun `same-top-level, different-subtype attachments advertise the top-level wildcard`() {
        val intent = shareIntent(listOf(shareable("a", "image/png"), shareable("b", "image/jpeg")), text = "")
        assertEquals("image/*", intent.type)
    }

    @Test
    fun `fully mixed kinds fall back to the fully-generic wildcard`() {
        val intent = shareIntent(listOf(shareable("a", "image/png"), shareable("b", "audio/ogg")), text = "")
        assertEquals("*/*", intent.type)
    }

    // ---------------------------------------------------------------- selectionAttachmentsPresent

    @Test
    fun `a text-only selection is present — nothing to check`() = runTest {
        assertTrue(selectionAttachmentsPresent({ context.cacheDir }, baseUrl, noCoilCache, listOf(message("hello"))))
    }

    @Test
    fun `a downloaded attachment counts as present`() = runTest {
        val att = attachment("att_downloaded")
        attachmentCacheFile(context.cacheDir, att).apply { parentFile?.mkdirs(); writeBytes(ByteArray(4)) }

        assertTrue(
            selectionAttachmentsPresent({ context.cacheDir }, baseUrl, noCoilCache, listOf(message("", attachments = listOf(att)))),
        )
    }

    @Test
    fun `an attachment in neither the attachment cache nor Coil's is not present`() {
        // Never written to `attachmentCacheFile`, and no entry in the fake Coil cache either —
        // the state every attachment starts in until something renders or downloads it.
        runTest {
            val att = attachment("att_never_fetched")
            assertFalse(
                selectionAttachmentsPresent(
                    { context.cacheDir },
                    baseUrl,
                    noCoilCache,
                    listOf(message("", attachments = listOf(att))),
                ),
            )
        }
    }

    @Test
    fun `one present and one absent attachment makes the whole selection NOT present`() = runTest {
        val present = attachment("att_present")
        val absent = attachment("att_absent")
        attachmentCacheFile(context.cacheDir, present).apply { parentFile?.mkdirs(); writeBytes(ByteArray(4)) }

        val selected = listOf(message("", attachments = listOf(present, absent)))

        assertFalse(selectionAttachmentsPresent({ context.cacheDir }, baseUrl, noCoilCache, selected))
    }

    @Test
    fun `an image rendered but never downloaded is present when it is resolvable from Coil's cache`() = runTest {
        val att = attachment("att_coil_only")
        val coilCache = FakeCoilCacheReader(mapOf(attachmentDiskCacheKey(attachmentUrl(baseUrl, att.id)) to byteArrayOf(1, 2, 3)))

        assertTrue(
            selectionAttachmentsPresent({ context.cacheDir }, baseUrl, coilCache, listOf(message("", attachments = listOf(att)))),
        )
    }

    /**
     * The distinction the review caught: an enablement check on an image that lives only in
     * Coil's cache must report `true` WITHOUT copying it into `attachment_files/` —
     * `attachment_files/` has no size cap or eviction, so a check that copies would permanently
     * duplicate every rendered photo in a selection, whether or not Share is ever tapped, and
     * would re-copy on every `messages` identity change Paging produces while the selection is
     * held. [FakeCoilCacheReader.copyCalls] pins that [selectionAttachmentsPresent] never even
     * calls the copying half of [CoilCacheReader]; [ShareActionTest]'s own
     * `an image resolvable only via Coil's cache is materialized and shared` pins the copy
     * happening at [ShareAction.perform] instead.
     */
    @Test
    fun `enablement on a Coil-only image never copies it into attachment_files`() = runTest {
        val att = attachment("att_coil_only")
        val coilCache = FakeCoilCacheReader(mapOf(attachmentDiskCacheKey(attachmentUrl(baseUrl, att.id)) to byteArrayOf(1, 2, 3)))

        val present = selectionAttachmentsPresent({ context.cacheDir }, baseUrl, coilCache, listOf(message("", attachments = listOf(att))))

        assertTrue("must still report present — Coil's own cache is where the bytes actually are", present)
        assertEquals("the enablement check must never invoke the copying half of CoilCacheReader", 0, coilCache.copyCalls)
        assertFalse(
            "must not have written attachment_files/ just to answer whether Share COULD run",
            attachmentCacheFile(context.cacheDir, att).exists(),
        )
    }

    // ---------------------------------------------------------------- shareEnabled: coherence AND resolvability
    //
    // `ChatScreen` computes `shareEnabled` as `selectionIsShareCoherent(selected) &&
    // selectionAttachmentsPresent(...)` — the two rules are independent, and neither is allowed
    // to paper over the other. These pin the composition itself, not just each rule alone.

    @Test
    fun `a coherent, fully-downloaded media selection is shareable`() = runTest {
        val photo = downloaded("att_1")
        val selected = listOf(message("", attachments = listOf(photo)))

        val shareEnabled = selectionIsShareCoherent(selected) &&
            selectionAttachmentsPresent({ context.cacheDir }, baseUrl, noCoilCache, selected)

        assertTrue(shareEnabled)
    }

    @Test
    fun `a coherent media selection with an undownloaded attachment stays disabled — resolvability still applies`() = runTest {
        val neverFetched = attachment("att_never_fetched") // coherent (all-media), but not resolvable anywhere
        val selected = listOf(message("", attachments = listOf(neverFetched)))

        val shareEnabled = selectionIsShareCoherent(selected) &&
            selectionAttachmentsPresent({ context.cacheDir }, baseUrl, noCoilCache, selected)

        assertFalse(
            "coherence passing must never substitute for the local-resolvability check",
            shareEnabled,
        )
    }

    @Test
    fun `a fully-downloaded but incoherent selection stays disabled — coherence still applies`() = runTest {
        val photo = downloaded("att_1")
        val mediaMessage = message("", localId = 1, serverId = 10, attachments = listOf(photo))
        val standaloneText = message("also, we're heading down soon", localId = 2, serverId = 20)
        val selected = listOf(mediaMessage, standaloneText)

        val shareEnabled = selectionIsShareCoherent(selected) &&
            selectionAttachmentsPresent({ context.cacheDir }, baseUrl, noCoilCache, selected)

        assertFalse(
            "resolvability passing must never substitute for the coherence check",
            shareEnabled,
        )
    }

    @Test
    fun `an image absent from Coil's cache too, with no active session, is not present`() = runTest {
        val att = attachment("att_nowhere")

        assertFalse(
            selectionAttachmentsPresent({ context.cacheDir }, baseUrl = null, noCoilCache, listOf(message("", attachments = listOf(att)))),
        )
    }

    // ---------------------------------------------------------------- resolveLocalAttachment

    @Test
    fun `a present file resolves to a content URI carrying the real MIME`() {
        val att = attachment("att_1", "application/pdf")
        val destination = attachmentCacheFile(context.cacheDir, att)
        destination.parentFile?.mkdirs()
        destination.writeBytes(ByteArray(4))

        val result = resolveLocalAttachment(context, destination, att)

        assertEquals("content", result?.uri?.scheme)
        assertEquals("application/pdf", result?.mimeType)
    }

    @Test
    fun `a missing file resolves to null rather than a URI over nothing`() {
        val att = attachment("att_missing")
        val destination = attachmentCacheFile(context.cacheDir, att)

        assertNull(resolveLocalAttachment(context, destination, att))
    }

    // ---------------------------------------------------------------- ShareAction.perform

    private fun startedIntent(): Intent? {
        val chooser = shadowOf(activity).nextStartedActivity ?: return null
        return chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
    }

    private fun downloaded(id: String, mimeType: String = "image/jpeg"): Attachment {
        val att = attachment(id, mimeType)
        attachmentCacheFile(context.cacheDir, att).apply { parentFile?.mkdirs(); writeBytes(ByteArray(4)) }
        return att
    }

    @Test
    fun `a text-only selection shares without touching the cache at all`() = runTest {
        val action = ShareAction(
            activity,
            cacheDir = { context.cacheDir },
            baseUrl = { baseUrl },
            coilCache = noCoilCache,
            onUnavailable = { assertTrue(false) },
        )

        action.perform(listOf(message("hello there")))

        val sent = startedIntent()
        assertEquals(Intent.ACTION_SEND, sent?.action)
        assertEquals("hello there", sent?.getStringExtra(Intent.EXTRA_TEXT))
    }

    @Test
    fun `a media-only selection with a downloaded attachment shares the single-item form`() = runTest {
        val photo = downloaded("att_1", "image/png")
        val action = ShareAction(
            activity,
            cacheDir = { context.cacheDir },
            baseUrl = { baseUrl },
            coilCache = noCoilCache,
            onUnavailable = { assertTrue("must not report unavailable when the attachment is present", false) },
        )

        action.perform(listOf(message("", attachments = listOf(photo))))

        val sent = startedIntent()
        assertEquals(Intent.ACTION_SEND, sent?.action)
        assertEquals("image/png", sent?.type)
        assertNull(sent?.getStringExtra(Intent.EXTRA_TEXT))
    }

    @Test
    fun `a mixed selection shares both the downloaded stream and the text`() = runTest {
        val photo = downloaded("att_1")
        val action = ShareAction(activity, cacheDir = { context.cacheDir }, baseUrl = { baseUrl }, coilCache = noCoilCache, onUnavailable = {})

        val mediaMessage = message("", localId = 1, serverId = 10, attachments = listOf(photo))
        val textMessage = message("caption text", localId = 2, serverId = 20)
        action.perform(listOf(mediaMessage, textMessage))

        val sent = startedIntent()
        assertEquals(Intent.ACTION_SEND_MULTIPLE, sent?.action)
        // joinForExport drops the media message's own blank text entirely rather than joining
        // an empty entry — no leading blank line ahead of the one real caption.
        assertEquals("caption text", sent?.getStringExtra(Intent.EXTRA_TEXT))
    }

    @Test
    fun `a not-yet-downloaded attachment aborts the whole share rather than sending a partial selection`() = runTest {
        var unavailableCalled = false
        val downloadedOne = downloaded("att_1")
        val neverFetched = attachment("att_2") // neither in attachmentCacheFile nor Coil's own cache
        val action = ShareAction(
            activity,
            cacheDir = { context.cacheDir },
            baseUrl = { baseUrl },
            coilCache = noCoilCache,
            onUnavailable = { unavailableCalled = true },
        )

        action.perform(listOf(message("", attachments = listOf(downloadedOne, neverFetched))))

        assertTrue(unavailableCalled)
        assertNull("nothing must be shared when even one attachment isn't local", startedIntent())
    }

    @Test
    fun `an image resolvable only via Coil's cache is materialized and shared`() = runTest {
        val att = attachment("att_coil_only", "image/png")
        val coilCache = FakeCoilCacheReader(mapOf(attachmentDiskCacheKey(attachmentUrl(baseUrl, att.id)) to byteArrayOf(5, 6, 7)))
        val action = ShareAction(
            activity,
            cacheDir = { context.cacheDir },
            baseUrl = { baseUrl },
            coilCache = coilCache,
            onUnavailable = { assertTrue("must not report unavailable — the image is resolvable via Coil's cache", false) },
        )

        action.perform(listOf(message("", attachments = listOf(att))))

        val sent = startedIntent()
        assertEquals(Intent.ACTION_SEND, sent?.action)
        assertEquals("image/png", sent?.type)
        assertEquals(
            "materializing must actually copy the bytes into the attachment cache, not just report success",
            listOf<Byte>(5, 6, 7),
            attachmentCacheFile(context.cacheDir, att).readBytes().toList(),
        )
    }
}

/**
 * A controllable [CoilCacheReader] — no real Coil-managed disk directory or LRU eviction policy
 * behind it, the same reasoning `AttachmentFileCacheTest`'s own fake gives
 * (`ui/chat/attachments/AttachmentFileCacheTest.kt`), which this suite cannot reuse directly
 * (different package, `private` there). [contains] and [copyCachedBytes] are the only
 * capabilities it exposes — there is no network-shaped seam anywhere in its signature, so nothing
 * built on it can reach one. [copyCalls] lets a test assert the enablement check never copies,
 * not just that it happens to leave `attachment_files/` empty.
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
