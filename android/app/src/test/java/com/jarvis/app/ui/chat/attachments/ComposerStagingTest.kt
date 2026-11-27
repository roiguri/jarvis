package com.jarvis.app.ui.chat.attachments

import com.jarvis.app.data.model.PendingAttachment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The refusal ladder the Files pick path has always run, now that it is a function rather than a
 * sequence inside a composable. Everything here was previously unreachable by any test.
 */
class ComposerStagingTest {

    private val allowlist = setOf("application/pdf", "image/jpeg")

    private fun pick(
        id: String,
        mimeType: String = "application/pdf",
        sizeBytes: Long? = 10,
        displayName: String? = null,
    ) = PendingAttachment(
        localId = id,
        uri = "content://pick/$id",
        mimeType = mimeType,
        kind = "file",
        displayName = displayName,
        sizeBytes = sizeBytes,
    )

    @Test
    fun `picks the allowlist and the cap both accept are staged`() {
        val a = pick("a")
        val b = pick("b", mimeType = "image/jpeg")

        val outcome = partitionSendable(listOf(a, b), allowlist, maxBytes = 500)

        assertEquals(listOf(a, b), outcome.accepted)
        assertFalse(outcome.hasRefusals)
    }

    @Test
    fun `a disallowed type is refused and never reaches the accepted list`() {
        val ok = pick("ok")
        val zip = pick("zip", mimeType = "application/zip")

        val outcome = partitionSendable(listOf(ok, zip), allowlist, maxBytes = 500)

        assertEquals(listOf(ok), outcome.accepted)
        assertEquals(listOf(zip), outcome.unsupported)
        assertTrue(outcome.oversized.isEmpty())
        assertTrue(outcome.hasRefusals)
    }

    @Test
    fun `a pick over the cap is refused by size`() {
        val small = pick("small", sizeBytes = 10)
        val big = pick("big", sizeBytes = 501)

        val outcome = partitionSendable(listOf(small, big), allowlist, maxBytes = 500)

        assertEquals(listOf(small), outcome.accepted)
        assertEquals(listOf(big), outcome.oversized)
    }

    @Test
    fun `a pick failing both rules is named for its type, not its size`() {
        val both = pick("both", mimeType = "application/zip", sizeBytes = 9_000)

        val outcome = partitionSendable(listOf(both), allowlist, maxBytes = 500)

        assertEquals(listOf(both), outcome.unsupported)
        assertTrue(outcome.oversized.isEmpty())
    }

    @Test
    fun `a pick whose size the provider never reported is let through, not guessed at`() {
        val unknown = pick("unknown", sizeBytes = null)

        val outcome = partitionSendable(listOf(unknown), allowlist, maxBytes = 500)

        assertEquals(listOf(unknown), outcome.accepted)
    }

    @Test
    fun `nothing picked refuses nothing`() {
        val outcome = partitionSendable(emptyList(), allowlist, maxBytes = 500)

        assertTrue(outcome.accepted.isEmpty())
        assertFalse(outcome.hasRefusals)
    }

    @Test
    fun `a staging that only ran out of room still counts as a refusal`() {
        val outcome = StagingOutcome(accepted = listOf(pick("a")), droppedByCap = 2)

        assertTrue(outcome.hasRefusals)
    }

    @Test
    fun `the oversize message names the file and the limit`() {
        val big = pick("big", displayName = "holiday.mp4", sizeBytes = 9_000)

        assertEquals(
            "holiday.mp4 is over the 500 B limit",
            oversizedMessage(listOf(big), maxBytes = 500),
        )
    }

    @Test
    fun `the oversize message counts the rest rather than listing them`() {
        val first = pick("1", displayName = "a.mp4", sizeBytes = 9_000)
        val second = pick("2", displayName = "b.mp4", sizeBytes = 9_000)

        assertEquals(
            "a.mp4 (+1 more) are over the 500 B limit",
            oversizedMessage(listOf(first, second), maxBytes = 500),
        )
    }

    @Test
    fun `an unnamed oversize pick degrades to a generic noun, never a blank`() {
        val big = pick("big", displayName = null, sizeBytes = 9_000)

        assertEquals("A file is over the 500 B limit", oversizedMessage(listOf(big), maxBytes = 500))
    }
}
