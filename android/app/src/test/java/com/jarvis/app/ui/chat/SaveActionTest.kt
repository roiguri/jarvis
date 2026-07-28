package com.jarvis.app.ui.chat

import com.jarvis.app.data.attachments.AttachmentSaveOutcome
import com.jarvis.app.data.attachments.AttachmentSaver
import com.jarvis.app.data.attachments.MediaStoreWriter
import com.jarvis.app.data.attachments.SaveDestination
import com.jarvis.app.data.cache.CachedMessage
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.ui.chat.attachments.CoilCacheReader
import com.jarvis.app.ui.chat.attachments.attachmentCacheFile
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [SaveAction]'s own orchestration across a whole selection: every attachment saves, one at a
 * time, in [selectionAttachments]'s own thread order — never selection order — through
 * [AttachmentSaver.saveAttachment] widened for every kind, with MediaStore itself faked out
 * ([FakeMediaStoreWriter]) so nothing here needs a real `ContentResolver`. [SaveAction] never
 * fetches — there is no `download` constructor parameter to inject one through at all — so this
 * suite never needs to prove a network call didn't happen; every "uncached" case here resolves to
 * [AttachmentSaveOutcome.FetchFailed] because there is nothing else it could reach. Also pins
 * [selectionHasAttachments] (Save's own mirror of [MessageActionTest]'s `selectionCarriesText`)
 * and [saveSummaryMessage] (the honest reduction of a batch's outcomes into the one line a Toast
 * can show — §7b: never a flat success or failure over a mixed batch).
 */
class SaveActionTest {

    private val cacheDir = File(System.getProperty("java.io.tmpdir"), "save-action-test-${System.nanoTime()}")
    private val baseUrl = "https://hub.example"

    @After
    fun cleanUp() {
        cacheDir.deleteRecursively()
    }

    private fun message(attachments: List<Attachment>, localId: Long = 1, serverId: Int? = 10, text: String = "") = CachedMessage(
        localId = localId,
        serverId = serverId,
        clientMsgId = null,
        role = "user",
        text = text,
        createdAt = "2026-01-01T00:00:00Z",
        sendState = "SENT",
        attachments = attachments,
    )

    private fun attachment(id: String, kind: String = "image", mimeType: String = "image/jpeg") =
        Attachment(id = id, kind = kind, mimeType = mimeType, size = 4, filename = "$id.jpg")

    /** Seeds [att]'s own cache file so [AttachmentSaver.saveAttachment] finds it already local,
     * never touching Coil's cache or the network for it. */
    private fun cached(att: Attachment): Attachment {
        attachmentCacheFile(cacheDir, att).apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(1)) }
        return att
    }

    // ---------------------------------------------------------------- SaveAction.perform

    @Test
    fun `every attachment in the selection saves, in thread order — never selection order`() = runTest {
        val first = cached(attachment("att_a"))
        val second = cached(attachment("att_b"))
        val writer = FakeMediaStoreWriter()
        var result: List<AttachmentSaveOutcome>? = null

        val action = SaveAction(
            attachmentSaver = AttachmentSaver(cacheDir = { cacheDir }, mediaStoreWriter = writer),
            baseUrl = { baseUrl },
            coilCache = NoopCoilCacheReader,
            onResult = { result = it },
        )
        // Selected newest-first, the tap order — the batch must still save oldest to newest.
        val messages = listOf(
            message(listOf(second), localId = 2, serverId = 20),
            message(listOf(first), localId = 1, serverId = 10),
        )

        action.perform(messages)

        assertEquals(listOf(AttachmentSaveOutcome.Saved, AttachmentSaveOutcome.Saved), result)
        assertEquals(
            "must insert oldest-to-newest, not the order the messages were selected in",
            listOf("att_a.jpg", "att_b.jpg"),
            writer.insertedDisplayNames,
        )
    }

    /**
     * The structural guarantee this class's own doc describes: there is no fetcher to inject into
     * [SaveAction] at all, so an attachment that is neither in the on-disk attachment cache nor
     * (being an image) in Coil's own — the state `ChatScreen`'s own enablement is meant to keep
     * Save from ever being tapped against — still resolves honestly to
     * [AttachmentSaveOutcome.FetchFailed] rather than silently reaching a network this class was
     * never given a way to reach.
     */
    @Test
    fun `an attachment neither locally cached nor in Coil's cache always fails — there is no fetcher to reach`() = runTest {
        val neverCached = attachment("att_never_cached")
        var result: List<AttachmentSaveOutcome>? = null

        val action = SaveAction(
            attachmentSaver = AttachmentSaver(cacheDir = { cacheDir }, mediaStoreWriter = FakeMediaStoreWriter()),
            baseUrl = { baseUrl },
            coilCache = NoopCoilCacheReader,
            onResult = { result = it },
        )

        action.perform(listOf(message(listOf(neverCached))))

        assertEquals(listOf(AttachmentSaveOutcome.FetchFailed), result)
    }

    @Test
    fun `a mix of outcomes reports every one honestly — never collapsed to one flat result`() = runTest {
        val saved = cached(attachment("att_saved"))
        val writeFailed = cached(attachment("att_write_failed"))
        val fetchFailed = attachment("att_fetch_failed") // never cached, and no session to fetch it from
        var result: List<AttachmentSaveOutcome>? = null

        val action = SaveAction(
            attachmentSaver = AttachmentSaver(
                cacheDir = { cacheDir },
                mediaStoreWriter = FakeMediaStoreWriter(refuseDisplayNames = setOf("att_write_failed.jpg")),
            ),
            baseUrl = { baseUrl },
            coilCache = NoopCoilCacheReader,
            onResult = { result = it },
        )

        action.perform(listOf(message(listOf(saved, writeFailed, fetchFailed))))

        assertEquals(
            listOf(AttachmentSaveOutcome.Saved, AttachmentSaveOutcome.WriteFailed, AttachmentSaveOutcome.FetchFailed),
            result,
        )
    }

    @Test
    fun `no active session still saves whatever is already cached, and fails only what needed a fetch`() = runTest {
        val local = cached(attachment("att_local"))
        val remote = attachment("att_remote") // never cached, and there is no session to fetch it from
        var result: List<AttachmentSaveOutcome>? = null

        val action = SaveAction(
            attachmentSaver = AttachmentSaver(cacheDir = { cacheDir }, mediaStoreWriter = FakeMediaStoreWriter()),
            baseUrl = { null },
            coilCache = NoopCoilCacheReader,
            onResult = { result = it },
        )

        action.perform(listOf(message(listOf(local, remote))))

        assertEquals(listOf(AttachmentSaveOutcome.Saved, AttachmentSaveOutcome.FetchFailed), result)
    }

    /**
     * The denominator must be the ATTACHMENT count, never the MESSAGE count — reachable even
     * though [selectionHasAttachments] now refuses any selection containing a text-only message
     * (a mixed selection never reaches [SaveAction] at all): one message can still carry several
     * attachments on its own, so two messages — one with two photos, one with one — are 3
     * attachments, and both the outcome list and [saveSummaryMessage]'s own count must land on 3,
     * never on the 2 messages that carried them.
     */
    @Test
    fun `the denominator is the attachment count, not the message count`() = runTest {
        val first = cached(attachment("att_a"))
        val second = cached(attachment("att_b"))
        val third = cached(attachment("att_c"))
        var result: List<AttachmentSaveOutcome>? = null

        val action = SaveAction(
            attachmentSaver = AttachmentSaver(cacheDir = { cacheDir }, mediaStoreWriter = FakeMediaStoreWriter()),
            baseUrl = { baseUrl },
            coilCache = NoopCoilCacheReader,
            onResult = { result = it },
        )

        action.perform(
            listOf(
                message(listOf(first, second), localId = 1, serverId = 10),
                message(listOf(third), localId = 2, serverId = 20),
            ),
        )

        assertEquals("3 attachments across 2 messages must report 3, not 2", 3, result?.size)
        assertEquals("Saved 3 items", saveSummaryMessage(result!!))
    }

    /**
     * Share has a live, documented defect where a mixed-kind selection (image + voice note +
     * document) delivers only the text to some receivers — a restriction born of negotiating ONE
     * MIME type with ONE receiving app. Save has no receiver and no negotiation: each attachment
     * is its own independent MediaStore write, so a mixed-kind selection is the ordinary case, not
     * a restricted one — this pins that a selection spanning all three kinds saves every one of
     * them, never refusing or collapsing to fewer than were selected the way Share's own coherence
     * rule ([selectionIsShareCoherent]) does for itself.
     */
    @Test
    fun `a mixed-kind selection saves every attachment — Save has no coherence restriction to import from Share`() = runTest {
        val photo = cached(attachment("att_photo", mimeType = "image/jpeg"))
        val voiceNote = cached(attachment("att_voice", kind = "audio", mimeType = "audio/ogg"))
        val document = cached(attachment("att_doc", kind = "file", mimeType = "application/pdf"))
        val writer = FakeMediaStoreWriter()
        var result: List<AttachmentSaveOutcome>? = null

        val action = SaveAction(
            attachmentSaver = AttachmentSaver(cacheDir = { cacheDir }, mediaStoreWriter = writer),
            baseUrl = { baseUrl },
            coilCache = NoopCoilCacheReader,
            onResult = { result = it },
        )

        action.perform(listOf(message(listOf(photo, voiceNote, document))))

        assertEquals(List(3) { AttachmentSaveOutcome.Saved }, result)
        assertEquals("Saved 3 items", saveSummaryMessage(result!!))
    }

    // ---------------------------------------------------------------- selectionHasAttachments

    @Test
    fun `a text-only selection has nothing for Save to act on`() {
        assertFalse(selectionHasAttachments(listOf(message(emptyList()))))
    }

    @Test
    fun `a message with an attachment has something for Save to act on`() {
        assertTrue(selectionHasAttachments(listOf(message(listOf(attachment("att_a"))))))
    }

    @Test
    fun `every selected message carrying an attachment enables Save, across multiple messages too`() {
        val first = message(listOf(attachment("att_a")), localId = 1, serverId = 10)
        val second = message(listOf(attachment("att_b")), localId = 2, serverId = 20)

        assertTrue(selectionHasAttachments(listOf(first, second)))
    }

    /**
     * The sharpened ruling: an ANY read of this rule (used to enable Save here) is a text-only
     * message riding along in the selection and being silently dropped from what actually gets
     * saved — the same class of loss [MessageActionTest]'s own `a text message plus an
     * UNCAPTIONED photo carries no text` removed from Copy. One message with nothing to save
     * disables Save for the WHOLE selection, exactly the way one message with nothing to export
     * disables Copy.
     */
    @Test
    fun `one message with an attachment is NOT enough when another in the selection is text-only`() {
        val textOnly = message(emptyList(), localId = 1, serverId = 10)
        val withAttachment = message(listOf(attachment("att_a")), localId = 2, serverId = 20)

        assertFalse(selectionHasAttachments(listOf(textOnly, withAttachment)))
    }

    /**
     * The other edge the sharpened ruling draws deliberately: a caption is still dropped (Save has
     * nowhere to put it), but the message it rides on still counts as savable, because the message
     * itself is still represented in what lands on disk — the photo. Disabling Save for any
     * message that happens to carry a caption would turn the action off for its own ordinary case.
     */
    @Test
    fun `a captioned photo still counts as savable — only a wholly text-only message disables Save`() {
        val captioned = message(listOf(attachment("att_a")), text = "on the summit!")

        assertTrue(selectionHasAttachments(listOf(captioned)))
    }

    @Test
    fun `an empty selection has nothing for Save to act on`() {
        assertFalse(selectionHasAttachments(emptyList()))
    }

    /**
     * [selectionHasAttachments] answers one narrow question — does every message carry an
     * attachment — and stays agnostic to whether those attachments are actually on the device;
     * it takes no cache or network dependency at all, so it structurally cannot check download
     * state. That used to be the whole story (an earlier design had Save fetch missing bytes
     * itself), but Save now reads the attachment cache exactly like Share and never fills it, so
     * OVERALL Save enablement does care about download state — just not inside this function.
     * `ChatScreen`'s own `saveEnabled` ANDs this together with the identical presence check
     * `shareEnabled` already makes ([selectionAttachmentsPresent]), one shared disk read rather
     * than a second one. This pins only this function's own narrow scope.
     */
    @Test
    fun `selectionHasAttachments alone is agnostic to download state — presence is a separate, shared check`() {
        val neverFetched = attachment("att_never_fetched") // never written to attachmentCacheFile
        assertTrue(selectionHasAttachments(listOf(message(listOf(neverFetched)))))
    }

    // ---------------------------------------------------------------- saveSummaryMessage

    @Test
    fun `every attachment saved reports one honest success line`() {
        assertEquals("Saved 3 items", saveSummaryMessage(List(3) { AttachmentSaveOutcome.Saved }))
    }

    @Test
    fun `a single saved attachment reports the singular`() {
        assertEquals("Saved 1 item", saveSummaryMessage(listOf(AttachmentSaveOutcome.Saved)))
    }

    @Test
    fun `a partial save names both how many landed and how many didn't`() {
        val outcomes = listOf(AttachmentSaveOutcome.Saved, AttachmentSaveOutcome.Saved, AttachmentSaveOutcome.FetchFailed)
        assertEquals("Saved 2 of 3 — 1 item couldn't download", saveSummaryMessage(outcomes))
    }

    @Test
    fun `every failure being a fetch failure names the actionable reason`() {
        val outcomes = listOf(AttachmentSaveOutcome.FetchFailed, AttachmentSaveOutcome.FetchFailed)
        assertEquals("Couldn't save 2 items — couldn't download", saveSummaryMessage(outcomes))
    }

    @Test
    fun `even one write failure among the failures falls back to the generic reason`() {
        val outcomes = listOf(AttachmentSaveOutcome.Saved, AttachmentSaveOutcome.FetchFailed, AttachmentSaveOutcome.WriteFailed)
        assertEquals("Saved 1 of 3 — 2 items couldn't be saved", saveSummaryMessage(outcomes))
    }

    // ---------------------------------------------------------------- allAttachmentsSaved

    /**
     * The post-save disable's own gate: only a batch where EVERY attachment landed may disable
     * Save again — a partial failure must leave it live, or the failures it left behind have no
     * way back in (§7b).
     */
    @Test
    fun `a full success is a full success`() {
        assertTrue(allAttachmentsSaved(List(3) { AttachmentSaveOutcome.Saved }))
    }

    @Test
    fun `even one failure among the rest is NOT a full success`() {
        val outcomes = listOf(AttachmentSaveOutcome.Saved, AttachmentSaveOutcome.Saved, AttachmentSaveOutcome.FetchFailed)
        assertFalse(allAttachmentsSaved(outcomes))
    }

    @Test
    fun `a total failure is NOT a full success`() {
        assertFalse(allAttachmentsSaved(listOf(AttachmentSaveOutcome.WriteFailed)))
    }

    /** `List.all` is vacuously `true` over nothing — this pins that an empty batch (nothing was
     * ever attempted) is never read as a full success, which would otherwise disable Save over a
     * save that never actually ran. */
    @Test
    fun `an empty batch is NOT a full success`() {
        assertFalse(allAttachmentsSaved(emptyList()))
    }
}

private object NoopCoilCacheReader : CoilCacheReader {
    override fun contains(key: String): Boolean = false
    override fun copyCachedBytes(key: String, destination: File): Boolean = false
}

/**
 * A controllable [MediaStoreWriter] — no real [android.content.ContentResolver] behind it, the
 * same reasoning `AttachmentSaverTest`'s own fake gives. [insertedDisplayNames] records every
 * call, in order, so a test can pin [SaveAction]'s own save-one-at-a-time-in-thread-order
 * guarantee directly rather than only its aggregate result.
 */
private class FakeMediaStoreWriter(private val refuseDisplayNames: Set<String> = emptySet()) : MediaStoreWriter {
    val insertedDisplayNames = mutableListOf<String>()

    override fun insert(source: File, displayName: String, mimeType: String, destination: SaveDestination): Boolean {
        insertedDisplayNames += displayName
        return displayName !in refuseDisplayNames
    }
}
