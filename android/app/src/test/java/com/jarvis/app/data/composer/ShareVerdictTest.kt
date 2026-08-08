package com.jarvis.app.data.composer

import com.jarvis.app.data.model.MAX_ATTACHMENTS_PER_MESSAGE
import com.jarvis.app.data.model.PendingAttachment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What is decided about a shared bundle before a byte of it is copied. Every case here has to be
 * settled from provider metadata alone — spending disk on a share we then refuse is what leaves
 * files nothing points at.
 */
class ShareVerdictTest {

    private val allowlist = setOf("application/pdf", "video/mp4")

    private fun shared(id: String, mimeType: String = "application/pdf", sizeBytes: Long? = 10) =
        PendingAttachment(
            localId = id,
            uri = "content://sender/$id",
            mimeType = mimeType,
            kind = "file",
            sizeBytes = sizeBytes,
        )

    @Test
    fun `with no session nothing is copied, whatever was shared`() {
        val verdict = shareVerdict(
            candidates = listOf(shared("a"), shared("b")),
            signedIn = false,
            allowlist = allowlist,
            maxBytes = 500,
        )

        assertEquals(ShareVerdict.Refused(SHARE_NEEDS_SIGN_IN), verdict)
    }

    @Test
    fun `a sendable bundle proceeds whole`() {
        val a = shared("a")
        val b = shared("b", mimeType = "video/mp4")

        val outcome = (shareVerdict(listOf(a, b), true, allowlist, 500) as ShareVerdict.Proceed).outcome

        assertEquals(listOf(a, b), outcome.accepted)
        assertFalse(outcome.hasRefusals)
    }

    @Test
    fun `a type the hub would refuse never reaches the copy`() {
        val ok = shared("ok")
        val zip = shared("zip", mimeType = "application/zip")

        val outcome = (shareVerdict(listOf(ok, zip), true, allowlist, 500) as ShareVerdict.Proceed).outcome

        assertEquals(listOf(ok), outcome.accepted)
        assertEquals(listOf(zip), outcome.unsupported)
    }

    @Test
    fun `a stream over the cap never reaches the copy`() {
        val big = shared("big", sizeBytes = 900)

        val outcome = (shareVerdict(listOf(big), true, allowlist, 500) as ShareVerdict.Proceed).outcome

        assertTrue(outcome.accepted.isEmpty())
        assertEquals(listOf(big), outcome.oversized)
    }

    @Test
    fun `a stream whose size the sender never reported is let through, not guessed at`() {
        val unknown = shared("unknown", sizeBytes = null)

        val outcome = (shareVerdict(listOf(unknown), true, allowlist, 500) as ShareVerdict.Proceed).outcome

        assertEquals(listOf(unknown), outcome.accepted)
    }

    @Test
    fun `a bundle past the per-message cap is trimmed, and the drop is counted`() {
        val shares = (1..MAX_ATTACHMENTS_PER_MESSAGE + 3).map { shared("$it") }

        val outcome = (shareVerdict(shares, true, allowlist, 500) as ShareVerdict.Proceed).outcome

        assertEquals(MAX_ATTACHMENTS_PER_MESSAGE, outcome.accepted.size)
        assertEquals(3, outcome.droppedByCap)
    }

    @Test
    fun `the cap runs before the allowlist, so a trimmed tail is not also called unsupported`() {
        val sendable = (1..MAX_ATTACHMENTS_PER_MESSAGE).map { shared("ok$it") }
        val beyondTheCap = listOf(shared("zip", mimeType = "application/zip"))

        val outcome =
            (shareVerdict(sendable + beyondTheCap, true, allowlist, 500) as ShareVerdict.Proceed).outcome

        assertEquals(1, outcome.droppedByCap)
        assertTrue("a stream past the cap was never judged on its type", outcome.unsupported.isEmpty())
    }

    @Test
    fun `nothing shared proceeds with nothing to copy`() {
        val outcome = (shareVerdict(emptyList(), true, allowlist, 500) as ShareVerdict.Proceed).outcome

        assertTrue(outcome.accepted.isEmpty())
        assertFalse(outcome.hasRefusals)
    }

    @Test
    fun `unreadable bytes are counted, singular and plural`() {
        assertEquals("A shared file could not be read", unreadableShareMessage(1))
        assertEquals("3 shared files could not be read", unreadableShareMessage(3))
    }
}
