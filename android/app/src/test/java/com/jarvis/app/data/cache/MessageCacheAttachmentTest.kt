package com.jarvis.app.data.cache

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.PendingAttachment
import com.jarvis.app.data.model.Role
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The attachment additions to [MessageCache]: the pending-picks column a still-queued send
 * carries, and how it is read, updated and retired around a real send. [MessageCacheTest] covers
 * everything about the cache that predates them; this file is only the new surface.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MessageCacheAttachmentTest {

    private lateinit var db: ChatDatabase
    private lateinit var cache: MessageCache

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            ChatDatabase::class.java,
        ).allowMainThreadQueries().build()
        cache = RoomMessageCache(db, cacheDir = { error("no discard in this file's fixtures") })
    }

    @After
    fun tearDown() = db.close()

    private fun pick(localId: String, uploadedId: String? = null) = PendingAttachment(
        localId = localId,
        uri = "content://picked/$localId",
        mimeType = "image/jpeg",
        kind = "image",
        uploadedId = uploadedId,
    )

    @Test
    fun `a staged send's pending attachments round-trip through the row`() = runTest {
        cache.stageOutgoing("req-1", "look at this", listOf(pick("a"), pick("b")))

        val row = cache.outgoingRow("req-1")

        assertEquals(listOf(pick("a"), pick("b")), row?.pendingAttachments)
    }

    @Test
    fun `outgoingRow is null for a clientMsgId that was never staged`() = runTest {
        assertNull(cache.outgoingRow("no-such-id"))
    }

    @Test
    fun `recording an upload updates only the matching part`() = runTest {
        cache.stageOutgoing("req-1", "", listOf(pick("a"), pick("b")))

        cache.recordAttachmentUploaded("req-1", "a", "att_a")

        val row = cache.outgoingRow("req-1")!!
        assertEquals("att_a", row.pendingAttachments.single { it.localId == "a" }.uploadedId)
        assertNull("the untouched part must not gain an id too", row.pendingAttachments.single { it.localId == "b" }.uploadedId)
    }

    @Test
    fun `recording an upload for a row that no longer exists is a no-op, not a crash`() = runTest {
        // Reachable if a straggling upload attempt finishes after the send already reconciled
        // the row out from under it — see `adopt` clearing `pendingAttachments` below.
        cache.recordAttachmentUploaded("no-such-id", "a", "att_a")
    }

    @Test
    fun `progress updates only the matching part, and never sets an id`() = runTest {
        cache.stageOutgoing("req-1", "", listOf(pick("a"), pick("b")))

        cache.updateAttachmentProgress("req-1", "a", 0.4f)

        val row = cache.outgoingRow("req-1")!!
        assertEquals(0.4f, row.pendingAttachments.single { it.localId == "a" }.progress)
        assertNull(row.pendingAttachments.single { it.localId == "a" }.uploadedId)
        assertNull("the untouched part must not gain a progress value too", row.pendingAttachments.single { it.localId == "b" }.progress)
    }

    @Test
    fun `recording an upload clears that part's progress`() = runTest {
        cache.stageOutgoing("req-1", "", listOf(pick("a")))
        cache.updateAttachmentProgress("req-1", "a", 0.9f)

        cache.recordAttachmentUploaded("req-1", "a", "att_a")

        val row = cache.outgoingRow("req-1")!!
        assertNull("a finished part has nothing left to show progress on", row.pendingAttachments.single().progress)
    }

    @Test
    fun `progress on a row that no longer exists is a no-op, not a crash`() = runTest {
        cache.updateAttachmentProgress("no-such-id", "a", 0.5f)
    }

    @Test
    fun `adopting a confirmed send replaces the local picks with the hub's own attachments`() = runTest {
        cache.stageOutgoing("req-1", "look at this", listOf(pick("a", uploadedId = "att_a")))
        val hubAttachment = Attachment(id = "att_a", kind = "image", mimeType = "image/jpeg", size = 4096)

        cache.adopt(
            Message(
                id = 1,
                role = Role.USER,
                createdAt = "2026-07-11T12:00:00Z",
                text = "look at this",
                clientMsgId = "req-1",
                attachments = listOf(hubAttachment),
            ),
        )

        val row = db.messages().findByClientMsgId("req-1")!!
        assertEquals(listOf(hubAttachment), row.attachments)
        assertTrue("the local picks have done their job once the hub's own ids are in", row.pendingAttachments.isEmpty())
    }
}
