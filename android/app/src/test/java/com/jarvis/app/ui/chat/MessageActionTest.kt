package com.jarvis.app.ui.chat

import com.jarvis.app.data.cache.CachedMessage
import com.jarvis.app.data.model.Attachment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [joinForExport]'s two jobs: sanitizing each message's markdown to plain text, and ordering the
 * thread's own way — never selection order — plus dropping a message that sanitizes to nothing
 * from the join entirely, rather than joining it in as a blank entry. Also [selectionAttachments],
 * [selectionCarriesText], and [selectionIsShareCoherent] — the reductions Copy's enablement and
 * Share's kind-aware branching and enablement are built on — [ShareActionTest] covers the
 * intent-building and fetch-then-share machinery those feed.
 */
class MessageActionTest {

    private fun message(
        text: String,
        createdAt: String = "2026-01-01T00:00:00Z",
        localId: Long = 1,
        serverId: Int? = null,
        attachments: List<Attachment> = emptyList(),
    ) = CachedMessage(
        localId = localId,
        serverId = serverId,
        clientMsgId = null,
        role = "user",
        text = text,
        createdAt = createdAt,
        sendState = "SENT",
        attachments = attachments,
    )

    private fun attachment(id: String, kind: String = "image") =
        Attachment(id = id, kind = kind, mimeType = "image/jpeg", size = 1024)

    @Test
    fun `a plain-text message with no markdown is unchanged by sanitizing`() {
        val plain = "Just a plain message, no markdown here."
        assertEquals(plain, joinForExport(listOf(message(plain))))
    }

    /**
     * One message covering every rule at once: a heading loses its `#`, bold loses its `**`, the
     * link keeps both its label and its destination (`label (url)`), inline code keeps its
     * content verbatim with the backticks gone, and the list becomes one bulleted line per item.
     * Block separation survives as blank lines between the heading/paragraph/list, and the two
     * list items join tight on a single newline — the same structure `plainTextOfBlocks` already
     * gives a notification body, just with a link rendered for an export instead.
     */
    @Test
    fun `sanitizes a heading, bold, a link, inline code, and a list to plain text`() {
        val markdown = """
            # Heading

            **bold** and a [link](https://example.com) and `code`

            - item one
            - item two
        """.trimIndent()

        val expected = "Heading\n\nbold and a link (https://example.com) and code\n\n• item one\n• item two"

        assertEquals(expected, joinForExport(listOf(message(markdown))))
    }

    @Test
    fun `multiple markdown messages are each sanitized, then joined thread-ordered`() {
        val first = message("**Hello** [there](https://example.com)", localId = 1, serverId = 10)
        val second = message("# Second\n\nplain line", localId = 2, serverId = 20)

        // Passed in reverse of thread order — the join must still read oldest to newest.
        val expected = "Hello there (https://example.com)\n\nSecond\n\nplain line"
        assertEquals(expected, joinForExport(listOf(second, first)))
    }

    /**
     * All three share one `createdAt` — this app's own seed data's actual granularity, and
     * exactly the case that let a `createdAt`-keyed sort silently tie and fall back to whatever
     * order the caller passed the messages in. Selected in a scrambled order (newest tapped
     * first, then oldest, then middle) to prove the join reads the THREAD's order, not that one.
     */
    @Test
    fun `messages tied on createdAt join in serverId order, not selection order`() {
        val oldest = message("one", localId = 1, serverId = 10)
        val middle = message("two", localId = 2, serverId = 20)
        val newest = message("three", localId = 3, serverId = 30)

        val selectedInScrambledOrder = listOf(newest, oldest, middle)

        assertEquals("one\n\ntwo\n\nthree", joinForExport(selectedInScrambledOrder))
    }

    @Test
    fun `an unsent message with no serverId sorts after every synced one`() {
        val synced = message("synced", localId = 1, serverId = 10)
        val unsent = message("unsent", localId = 2, serverId = null)

        assertEquals("synced\n\nunsent", joinForExport(listOf(unsent, synced)))
    }

    @Test
    fun `a media message with no caption contributes nothing to the join — no leading blank line`() {
        val mediaNoCaption = message("", localId = 1, serverId = 10, attachments = listOf(attachment("att_a")))
        val texted = message("hello", localId = 2, serverId = 20)

        assertEquals("hello", joinForExport(listOf(mediaNoCaption, texted)))
    }

    @Test
    fun `an uncaptioned media message between two texted ones leaves no stray blank line`() {
        val first = message("one", localId = 1, serverId = 10)
        val mediaNoCaption = message("", localId = 2, serverId = 20, attachments = listOf(attachment("att_a")))
        val third = message("three", localId = 3, serverId = 30)

        assertEquals("one\n\nthree", joinForExport(listOf(first, mediaNoCaption, third)))
    }

    // ---------------------------------------------------------------- selectionAttachments

    @Test
    fun `selectionAttachments flattens every message's attachments in thread order`() {
        val first = message("", localId = 1, serverId = 10, attachments = listOf(attachment("att_a")))
        val second = message("", localId = 2, serverId = 20, attachments = listOf(attachment("att_b"), attachment("att_c")))

        // Passed in reverse of thread order — the flatten must still read oldest to newest.
        val result = selectionAttachments(listOf(second, first))

        assertEquals(listOf("att_a", "att_b", "att_c"), result.map { it.id })
    }

    @Test
    fun `selectionAttachments ignores a still-queued message's pendingAttachments`() {
        val queued = message("", localId = 1, serverId = null)

        assertTrue(selectionAttachments(listOf(queued)).isEmpty())
    }

    // ---------------------------------------------------------------- selectionCarriesText

    @Test
    fun `a media-only message with no caption carries no text`() {
        val mediaOnly = message("", attachments = listOf(attachment("att_a")))

        assertFalse(selectionCarriesText(listOf(mediaOnly)))
    }

    @Test
    fun `a caption on a media message still counts as text`() {
        val captioned = message("On the summit!", attachments = listOf(attachment("att_a")))

        assertTrue(selectionCarriesText(listOf(captioned)))
    }

    /**
     * The user's own case: copying this selection used to silently drop the text message,
     * copying only nothing (the photo has no caption to contribute) — the same silent-loss
     * failure the rest of this slice removes everywhere else, now applied to Copy too.
     */
    @Test
    fun `a text message plus an UNCAPTIONED photo carries no text — one contributes nothing`() {
        val texted = message("hello", localId = 1, serverId = 10)
        val mediaOnly = message("", localId = 2, serverId = 20, attachments = listOf(attachment("att_a")))

        assertFalse(selectionCarriesText(listOf(mediaOnly, texted)))
    }

    @Test
    fun `a text message plus a CAPTIONED photo carries text — every message contributes`() {
        val texted = message("hello", localId = 1, serverId = 10)
        val captioned = message("On the summit!", localId = 2, serverId = 20, attachments = listOf(attachment("att_a")))

        assertTrue(selectionCarriesText(listOf(captioned, texted)))
    }

    @Test
    fun `two or more text-only messages carry text`() {
        val first = message("hello", localId = 1, serverId = 10)
        val second = message("there", localId = 2, serverId = 20)

        assertTrue(selectionCarriesText(listOf(first, second)))
    }

    @Test
    fun `an empty selection carries no text`() {
        assertFalse(selectionCarriesText(emptyList()))
    }

    // ---------------------------------------------------------------- selectionIsShareCoherent

    @Test
    fun `an all text-only selection is coherent`() {
        val first = message("hello", localId = 1, serverId = 10)
        val second = message("there", localId = 2, serverId = 20)

        assertTrue(selectionIsShareCoherent(listOf(first, second)))
    }

    @Test
    fun `a single media message with its own caption is coherent`() {
        val captioned = message("On the summit!", attachments = listOf(attachment("att_a")))

        assertTrue(selectionIsShareCoherent(listOf(captioned)))
    }

    @Test
    fun `several media messages, captioned or not, are coherent`() {
        val captioned = message("view from the top", localId = 1, serverId = 10, attachments = listOf(attachment("att_a")))
        val uncaptioned = message("", localId = 2, serverId = 20, attachments = listOf(attachment("att_b")))

        assertTrue(selectionIsShareCoherent(listOf(captioned, uncaptioned)))
    }

    @Test
    fun `a media message's own caption plus a SEPARATE text-only message is NOT coherent`() {
        val captionedMedia = message("view from the top", localId = 1, serverId = 10, attachments = listOf(attachment("att_a")))
        val standaloneText = message("also, we're heading down soon", localId = 2, serverId = 20)

        assertFalse(selectionIsShareCoherent(listOf(captionedMedia, standaloneText)))
    }
}
