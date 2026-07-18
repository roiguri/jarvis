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
}
