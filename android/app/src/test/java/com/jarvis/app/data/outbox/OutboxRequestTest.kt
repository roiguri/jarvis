package com.jarvis.app.data.outbox

import androidx.work.BackoffPolicy
import androidx.work.NetworkType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What the enqueued work is made of. The constraint is the load-bearing one: it is what
 * makes an offline send *queue* rather than fail — WorkManager holds the work until the
 * network returns, and the cache row sits at QUEUED meanwhile.
 *
 * Reads the built request's `workSpec` directly (hence `@Suppress("RestrictedApi")`) rather
 * than standing up a WorkManager, so the assertion is on the request itself.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OutboxRequestTest {

    @Test
    @Suppress("RestrictedApi")
    fun `the send waits for a network, so an offline send queues instead of failing`() {
        val request = Outbox.buildRequest("req-1", "2026-07-11T12:00:00Z", "hello")

        assertEquals(NetworkType.CONNECTED, request.workSpec.constraints.requiredNetworkType)
    }

    @Test
    @Suppress("RestrictedApi")
    fun `the request carries the send payload`() {
        val request = Outbox.buildRequest("req-1", "ts-1", "hello there")

        val input = request.workSpec.input
        assertEquals("req-1", input.getString(SendWorker.KEY_CLIENT_MSG_ID))
        assertEquals("ts-1", input.getString(SendWorker.KEY_CLIENT_TS))
        assertEquals("hello there", input.getString(SendWorker.KEY_TEXT))
    }

    @Test
    @Suppress("RestrictedApi")
    fun `a transient failure backs off rather than hammering the hub`() {
        val request = Outbox.buildRequest("req-1", "ts", "hi")

        assertEquals(BackoffPolicy.EXPONENTIAL, request.workSpec.backoffPolicy)
    }

    @Test
    fun `the unique name is stable per client id, so a resend does not double`() {
        assertEquals(Outbox.uniqueName("req-1"), Outbox.uniqueName("req-1"))
        assertNotEquals(Outbox.uniqueName("req-1"), Outbox.uniqueName("req-2"))
    }
}
