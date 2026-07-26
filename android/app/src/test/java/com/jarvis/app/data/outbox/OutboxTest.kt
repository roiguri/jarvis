package com.jarvis.app.data.outbox

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The durable-queue dispatch against a real WorkManager: that a send enqueues, that a
 * duplicate enqueue (KEEP) does not double it, and that a manual retry (REPLACE) supersedes
 * the previous attempt. The CONNECTED constraint keeps the work from running in the test —
 * which is the point: it sits enqueued, exactly as an offline send does on the device.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OutboxTest {

    private lateinit var workManager: WorkManager
    private lateinit var outbox: Outbox

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        workManager = WorkManager.getInstance(context)
        outbox = Outbox(workManager)
    }

    /** The live (non-cancelled) work for a send — REPLACE leaves the superseded one CANCELLED. */
    private fun liveWork(clientMsgId: String): List<WorkInfo> =
        workManager.getWorkInfosForUniqueWork(Outbox.uniqueName(clientMsgId)).get()
            .filter { it.state != WorkInfo.State.CANCELLED }

    @Test
    fun `a send enqueues exactly one piece of work`() {
        outbox.enqueue("req-1", "2026-07-11T12:00:00Z", "hello")

        assertEquals(1, liveWork("req-1").size)
    }

    @Test
    fun `enqueuing the same send again keeps the first, never a duplicate`() {
        outbox.enqueue("req-1", "2026-07-11T12:00:00Z", "hello")
        val firstId = liveWork("req-1").single().id

        outbox.enqueue("req-1", "2026-07-11T12:00:00Z", "hello")

        val kept = liveWork("req-1")
        assertEquals(1, kept.size)
        assertEquals("KEEP must not double or replace the queued send", firstId, kept.single().id)
    }

    @Test
    fun `a manual retry replaces the previous attempt`() {
        outbox.enqueue("req-1", "2026-07-11T12:00:00Z", "hello")
        val firstId = liveWork("req-1").single().id

        outbox.enqueue("req-1", "2026-07-11T12:00:00Z", "hello", replace = true)

        val replaced = liveWork("req-1")
        assertEquals(1, replaced.size)
        assertNotEquals("REPLACE must supersede the previous attempt", firstId, replaced.single().id)
    }

    /**
     * Signal's own head-of-line-blocking bug (one stuck attachment upload held up every later
     * message behind it) is exactly what unique-per-`client_msg_id` work is meant to avoid — a
     * media send stalled on a slow upload must never gate a plain text send queued after it.
     * WorkManager only ever serialises work sharing one unique name (that is what the
     * KEEP/REPLACE tests above exercise); [Outbox.enqueue] never chains one `client_msg_id`'s
     * work onto another's (no `beginWith`/`then`), so two different sends get two entirely
     * independent unique-work chains — this pins that structural fact against a real
     * WorkManager rather than trusting the shape of the code.
     */
    @Test
    fun `two different sends get independent unique-work chains that a REPLACE on one never touches`() {
        outbox.enqueue("req-media", "2026-07-11T12:00:00Z", "a photo, still uploading")
        outbox.enqueue("req-text", "2026-07-11T12:00:01Z", "a plain message queued right after it")

        assertEquals("the media send's own work is untouched by the text send existing", 1, liveWork("req-media").size)
        assertEquals("the text send got its own independent work, not queued behind the media one", 1, liveWork("req-text").size)
        assertNotEquals(Outbox.uniqueName("req-media"), Outbox.uniqueName("req-text"))

        // Retrying (REPLACE) the stalled media send must not touch the unrelated text send's own
        // work — proof the two chains are not secretly the same one under different unique names.
        outbox.enqueue("req-media", "2026-07-11T12:00:00Z", "a photo, still uploading", replace = true)
        assertEquals(1, liveWork("req-text").size)
    }
}
