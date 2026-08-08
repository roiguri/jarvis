package com.jarvis.app.ui.chat.attachments

import com.jarvis.app.data.model.PendingAttachment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The media preview's own state transitions: opening a batch of picks, moving the settled page,
 * removing the current pick (including the last one, which closes the preview), raising and
 * settling the leave-confirm, and the two label helpers the top bar and caption field render
 * from. */
class MediaPreviewStateTest {

    private fun pick(localId: String, displayName: String? = "IMG_$localId.jpg") = PendingAttachment(
        localId = localId,
        uri = "content://media/$localId",
        mimeType = "image/jpeg",
        kind = "image",
        displayName = displayName,
        width = 100,
        height = 100,
    )

    // ---------------------------------------------------------------- addPicksToPreview

    @Test
    fun `added picks land after the ones already staged`() {
        val state = mediaPreviewFor(listOf(pick("a"), pick("b")))!!
        val added = addPicksToPreview(state, listOf(pick("c")))
        assertEquals(listOf("a", "b", "c"), added.state.picks.map { it.localId })
        assertEquals(0, added.droppedByCap)
    }

    @Test
    fun `the carousel moves to the first newly-added pick`() {
        val state = mediaPreviewFor(listOf(pick("a"), pick("b")))!!
        val added = addPicksToPreview(state, listOf(pick("c"), pick("d")))
        assertEquals(2, added.state.currentIndex)
    }

    @Test
    fun `the cap trims the batch's tail and says how much it dropped`() {
        val staged = (1..9).map { pick("p$it") }
        val added = addPicksToPreview(mediaPreviewFor(staged)!!, listOf(pick("x"), pick("y"), pick("z")))
        assertEquals(10, added.state.picks.size)
        assertEquals("x", added.state.picks.last().localId)
        assertEquals(2, added.droppedByCap)
    }

    @Test
    fun `a full preview accepts nothing, keeps every staged pick, and holds its page`() {
        val staged = (1..10).map { pick("p$it") }
        val state = withCurrentIndex(mediaPreviewFor(staged)!!, 3)
        val added = addPicksToPreview(state, listOf(pick("x")))
        assertEquals(staged.map { it.localId }, added.state.picks.map { it.localId })
        assertEquals(1, added.droppedByCap)
        // Nothing was added, so there is nothing new to move to — the page must not jump.
        assertEquals(3, added.state.currentIndex)
    }

    @Test
    fun `adding without words of its own leaves the caption and its owed focus alone`() {
        val state = mediaPreviewFor(listOf(pick("a")), caption = "from a share")
        val added = addPicksToPreview(state!!, listOf(pick("b")))
        assertEquals("from a share", added.state.caption)
        assertEquals(true, added.state.captionFocusPending)
        assertEquals(false, added.captionTaken)
    }

    @Test
    fun `a share's words fill an empty caption, and say they were taken`() {
        val blank = mediaPreviewFor(listOf(pick("a")))!!
        val added = addPicksToPreview(blank, listOf(pick("b")), caption = "look at these")
        assertEquals("look at these", added.state.caption)
        assertEquals(true, added.captionTaken)
    }

    @Test
    fun `a share never overwrites a caption already typed, and says it did not take it`() {
        // The false here is what stops the caller dropping those words on the floor: it still
        // owns them, and puts them in the draft instead.
        val typed = mediaPreviewFor(listOf(pick("a")))!!.copy(caption = "my own words")
        val added = addPicksToPreview(typed, listOf(pick("b")), caption = "from a share")
        assertEquals("my own words", added.state.caption)
        assertEquals(false, added.captionTaken)
    }

    @Test
    fun `taking a caption does not raise the keyboard over photos being looked at`() {
        val blank = mediaPreviewFor(listOf(pick("a")))!!
        val added = addPicksToPreview(blank, listOf(pick("b")), caption = "look at these")
        assertEquals(false, added.state.captionFocusPending)
    }

    // ---------------------------------------------------------------- mediaPreviewFor

    @Test
    fun `an empty pick list never opens a preview`() {
        assertNull(mediaPreviewFor(emptyList()))
    }

    @Test
    fun `a non-empty pick list opens at the first pick with a blank caption`() {
        val picks = listOf(pick("1"), pick("2"))

        val state = mediaPreviewFor(picks)

        assertEquals(MediaPreviewState(picks = picks, currentIndex = 0, caption = ""), state)
    }

    // ---------------------------------------------------------------- withCurrentIndex

    @Test
    fun `an in-range index passes through unchanged`() {
        val state = MediaPreviewState(listOf(pick("1"), pick("2"), pick("3")), currentIndex = 0, caption = "")

        assertEquals(1, withCurrentIndex(state, 1).currentIndex)
    }

    @Test
    fun `an out-of-range index clamps to the last pick`() {
        val state = MediaPreviewState(listOf(pick("1"), pick("2")), currentIndex = 0, caption = "")

        assertEquals(1, withCurrentIndex(state, 9).currentIndex)
    }

    @Test
    fun `a negative index clamps to the first pick`() {
        val state = MediaPreviewState(listOf(pick("1"), pick("2")), currentIndex = 1, caption = "")

        assertEquals(0, withCurrentIndex(state, -1).currentIndex)
    }

    // ---------------------------------------------------------------- removeCurrentPick

    @Test
    fun `removing the current pick from a bundle drops only that one`() {
        val state = MediaPreviewState(listOf(pick("1"), pick("2"), pick("3")), currentIndex = 1, caption = "cap")

        val result = removeCurrentPick(state)

        assertEquals(listOf(pick("1"), pick("3")), result?.picks)
    }

    @Test
    fun `removing the last-indexed pick clamps the index into the shrunken list`() {
        val state = MediaPreviewState(listOf(pick("1"), pick("2"), pick("3")), currentIndex = 2, caption = "")

        val result = removeCurrentPick(state)

        assertEquals(listOf(pick("1"), pick("2")), result?.picks)
        assertEquals(1, result?.currentIndex)
    }

    @Test
    fun `removing a middle pick keeps the index pointing at the same slot`() {
        val state = MediaPreviewState(listOf(pick("1"), pick("2"), pick("3")), currentIndex = 1, caption = "")

        val result = removeCurrentPick(state)

        assertEquals(1, result?.currentIndex)
        assertEquals("3", result?.picks?.get(1)?.localId)
    }

    @Test
    fun `removing the only remaining pick closes the preview`() {
        val state = MediaPreviewState(listOf(pick("1")), currentIndex = 0, caption = "cap")

        assertNull(removeCurrentPick(state))
    }

    @Test
    fun `the caption survives a remove that does not close the preview`() {
        val state = MediaPreviewState(listOf(pick("1"), pick("2")), currentIndex = 0, caption = "hello")

        assertEquals("hello", removeCurrentPick(state)?.caption)
    }

    // ---------------------------------------------------------------- requestDiscard / cancelDiscard

    @Test
    fun `a freshly opened preview has no pending discard`() {
        assertEquals(false, mediaPreviewFor(listOf(pick("1")))?.discardPending)
    }

    @Test
    fun `requesting a discard raises the pending flag alone`() {
        val state = MediaPreviewState(listOf(pick("1"), pick("2")), currentIndex = 1, caption = "hello")

        val result = requestDiscard(state)

        assertEquals(true, result.discardPending)
        assertEquals(state.picks, result.picks)
        assertEquals(state.currentIndex, result.currentIndex)
        assertEquals(state.caption, result.caption)
    }

    @Test
    fun `cancelling a pending discard leaves picks, caption and index untouched`() {
        val state = MediaPreviewState(
            listOf(pick("1"), pick("2")),
            currentIndex = 1,
            caption = "hello",
            discardPending = true,
        )

        val result = cancelDiscard(state)

        assertEquals(false, result.discardPending)
        assertEquals(state.picks, result.picks)
        assertEquals(state.currentIndex, result.currentIndex)
        assertEquals(state.caption, result.caption)
    }

    @Test
    fun `removing the last pick closes the preview outright, with no pending discard to cancel`() {
        val state = MediaPreviewState(listOf(pick("1")), currentIndex = 0, caption = "cap")

        assertNull(removeCurrentPick(state))
    }

    // ---------------------------------------------------------------- mediaPreviewScopeHint

    @Test
    fun `a single pick has no scope hint`() {
        assertNull(mediaPreviewScopeHint(1))
    }

    @Test
    fun `a bundle's scope hint names the total`() {
        assertEquals("all 3", mediaPreviewScopeHint(3))
    }

    // ---------------------------------------------------------------- previewMetaLabel

    @Test
    fun `a single pick's meta line has no page count`() {
        assertEquals("IMG_20260725.jpg · photo", previewMetaLabel("IMG_20260725.jpg", currentIndex = 0, pickCount = 1))
    }

    @Test
    fun `a bundle's meta line appends a 1-based page count`() {
        assertEquals("IMG_1.jpg · photo  2/3", previewMetaLabel("IMG_1.jpg", currentIndex = 1, pickCount = 3))
    }

    @Test
    fun `a missing filename falls back to a plain type label, never a blank name`() {
        assertEquals("Photo · photo", previewMetaLabel(null, currentIndex = 0, pickCount = 1))
    }

    // ---------------------------------------------------------------- oversizedPick

    @Test
    fun `every pick fitting the cap returns null`() {
        val picks = listOf(pick("1").copy(sizeBytes = 100), pick("2").copy(sizeBytes = 200))

        assertNull(oversizedPick(picks, maxBytes = 500))
    }

    @Test
    fun `the first pick over the cap is returned`() {
        val small = pick("1").copy(sizeBytes = 100)
        val big = pick("2").copy(sizeBytes = 600)

        assertEquals(big, oversizedPick(listOf(small, big), maxBytes = 500))
    }

    @Test
    fun `a pick exactly at the cap is not oversized`() {
        val exact = pick("1").copy(sizeBytes = 500)

        assertNull(oversizedPick(listOf(exact), maxBytes = 500))
    }

    @Test
    fun `a pick with no known size is let through rather than guessed at`() {
        val unknown = pick("1").copy(sizeBytes = null)

        assertNull(oversizedPick(listOf(unknown), maxBytes = 500))
    }

    // ---------------------------------------------------------------- unsupportedMimePick

    private val allowlist = setOf("image/jpeg", "application/pdf")

    @Test
    fun `every pick in the allowlist returns null`() {
        val picks = listOf(pick("1").copy(mimeType = "image/jpeg"), pick("2").copy(mimeType = "application/pdf"))

        assertNull(unsupportedMimePick(picks, allowlist))
    }

    @Test
    fun `the first pick outside the allowlist is returned`() {
        val ok = pick("1").copy(mimeType = "image/jpeg")
        val disallowed = pick("2").copy(mimeType = "application/zip")

        assertEquals(disallowed, unsupportedMimePick(listOf(ok, disallowed), allowlist))
    }

    @Test
    fun `an empty allowlist rejects every pick`() {
        val pick = pick("1").copy(mimeType = "image/jpeg")

        assertEquals(pick, unsupportedMimePick(listOf(pick), allowlist = emptySet()))
    }

    // ---------------------------------------------------------------- unsupportedMimeMessage

    @Test
    fun `a single unsupported pick's message names the file and its type`() {
        val disallowed = pick("1", displayName = "notes.zip").copy(mimeType = "application/zip")

        assertEquals("notes.zip isn't a supported file type (ZIP)", unsupportedMimeMessage(listOf(disallowed)))
    }

    @Test
    fun `several unsupported picks name the first and count the rest`() {
        val first = pick("1", displayName = "notes.zip").copy(mimeType = "application/zip")
        val second = pick("2", displayName = "app.apk").copy(mimeType = "application/vnd.android.package-archive")

        assertEquals(
            "notes.zip (+1 more) aren't a supported file type (ZIP)",
            unsupportedMimeMessage(listOf(first, second)),
        )
    }

    @Test
    fun `a missing filename falls back to a plain name, never a blank one`() {
        val disallowed = pick("1", displayName = null).copy(mimeType = "application/zip")

        assertEquals("A file isn't a supported file type (ZIP)", unsupportedMimeMessage(listOf(disallowed)))
    }

    // ------------------------------------------------------- caption focus, once and only once

    @Test
    fun `a preview opened with words owes the caption its focus`() {
        val state = mediaPreviewFor(listOf(pick("1")), caption = "look at this")

        assertEquals(true, state?.captionFocusPending)
        assertEquals("look at this", state?.caption)
    }

    @Test
    fun `a preview opened blank owes nothing, because the photos are the thing to look at`() {
        assertEquals(false, mediaPreviewFor(listOf(pick("1")))?.captionFocusPending)
    }

    @Test
    fun `a caption of nothing but whitespace is not words`() {
        assertEquals(false, mediaPreviewFor(listOf(pick("1")), caption = "   ")?.captionFocusPending)
    }

    @Test
    fun `focus taken once is not owed again — a rotation must not re-raise the keyboard`() {
        val opened = mediaPreviewFor(listOf(pick("1")), caption = "look at this")!!

        val afterFocus = captionFocusConsumed(opened)

        assertEquals(false, afterFocus.captionFocusPending)
        assertEquals(false, captionFocusConsumed(afterFocus).captionFocusPending)
    }

    @Test
    fun `typing a caption into a blank preview never makes focus owed`() {
        val opened = mediaPreviewFor(listOf(pick("1")))!!

        val typedInto = opened.copy(caption = "typed by hand")

        assertEquals(false, typedInto.captionFocusPending)
        assertEquals(false, captionFocusConsumed(typedInto).captionFocusPending)
    }
}
