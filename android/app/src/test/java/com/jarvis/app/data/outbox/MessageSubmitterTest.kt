package com.jarvis.app.data.outbox

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.jarvis.app.data.cache.ChatDatabase
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.cache.RoomMessageCache
import com.jarvis.app.data.cache.SendState
import com.jarvis.app.data.model.PendingAttachment
import com.jarvis.app.data.model.ReplyQuote
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The one send path, against a real cache and a real outbox: staging and enqueueing share the
 * same `client_msg_id`, and every part staged rides the enqueued row.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MessageSubmitterTest {

    private lateinit var db: ChatDatabase
    private lateinit var cache: MessageCache
    private lateinit var workManager: WorkManager
    private lateinit var submitter: MessageSubmitter

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, ChatDatabase::class.java)
            .allowMainThreadQueries().build()
        cache = RoomMessageCache(db, cacheDir = { error("no discard in this file's fixtures") })
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        workManager = WorkManager.getInstance(context)
        submitter = MessageSubmitter(cache, Outbox(workManager))
    }

    @After
    fun tearDown() = db.close()

    private fun liveWork(clientMsgId: String): List<WorkInfo> =
        workManager.getWorkInfosForUniqueWork(Outbox.uniqueName(clientMsgId)).get()
            .filter { it.state != WorkInfo.State.CANCELLED }

    @Test
    fun `stages a QUEUED row and enqueues it under the same id`() = runTest {
        submitter.stageAndEnqueue("water the plants")

        val row = db.messages().all().single()
        assertEquals("water the plants", row.text)
        assertEquals(SendState.QUEUED.name, row.sendState)
        assertEquals(1, liveWork(row.clientMsgId!!).size)
    }

    @Test
    fun `carries pending attachments onto the staged row`() = runTest {
        val pick = PendingAttachment(
            localId = "local-1",
            uri = "content://picked/1",
            mimeType = "image/jpeg",
            kind = "image",
        )

        submitter.stageAndEnqueue("", pendingAttachments = listOf(pick))

        val row = db.messages().all().single()
        assertEquals(listOf(pick), row.pendingAttachments)
    }

    @Test
    fun `two sends stage two rows under two different ids`() = runTest {
        submitter.stageAndEnqueue("first")
        submitter.stageAndEnqueue("second")

        val rows = db.messages().all()
        assertEquals(2, rows.size)
        assertNotEquals(rows[0].clientMsgId, rows[1].clientMsgId)
        rows.forEach { assertEquals(1, liveWork(it.clientMsgId!!).size) }
    }

    @Test
    fun `a reply is staged with its quote and enqueued as one send`() = runTest {
        val quote = ReplyQuote(41, "assistant", "Dentist, 15:00")

        submitter.stageAndEnqueue("done", replyTo = quote)

        val row = db.messages().all().single()
        assertEquals(quote, row.replyTo)
        assertEquals(1, liveWork(row.clientMsgId!!).size)
    }
}
