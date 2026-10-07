package com.jarvis.app.ui.chat.attachments

import com.jarvis.app.data.model.PendingAttachment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The trim window's arithmetic and the preview's trim bookkeeping. */
class VideoTrimTest {

    private val mb = 1024L * 1024L
    private val cap = 50 * mb

    // A 3:12, 148 MB clip — far over the cap.
    private val totalMs = 192_000L
    private val totalBytes = 148 * mb

    @Test
    fun `the estimate scales with the share of the duration kept`() {
        assertEquals(totalBytes / 2, estimateTrimBytes(TrimRange(0, 96_000), totalMs, totalBytes))
    }

    @Test
    fun `the longest cut that fits keeps the safety margin under the cap`() {
        val max = maxTrimLengthMs(totalMs, totalBytes, cap)
        assertTrue(estimateTrimBytes(TrimRange(0, max), totalMs, totalBytes) <= cap * TRIM_SIZE_MARGIN)
        assertEquals(61_621L, max)
    }

    @Test
    fun `a video already under the cap can keep all of itself`() {
        assertEquals(24_000L, maxTrimLengthMs(24_000, 18 * mb, cap))
    }

    @Test
    fun `the editor opens on the longest stretch that fits, from the start`() {
        assertEquals(TrimRange(0, 61_621), initialTrim(totalMs, totalBytes, cap))
    }

    @Test
    fun `dragging the start moves it to exactly where it was dropped and leaves the end`() {
        val r = dragTrim(TrimRange(0, 60_000), TrimHandle.Start, 10_700, totalMs, 61_621)
        assertEquals(TrimRange(10_700, 60_000), r)
    }

    @Test
    fun `the start cannot be dragged past the end, less the shortest cut`() {
        val r = dragTrim(TrimRange(0, 60_000), TrimHandle.Start, 500_000, totalMs, 61_621)
        assertEquals(TrimRange(59_000, 60_000), r)
    }

    @Test
    fun `dragging the start back stops where the window would no longer fit`() {
        val r = dragTrim(TrimRange(100_000, 150_000), TrimHandle.Start, -90_000, totalMs, 61_621)
        assertEquals(TrimRange(150_000 - 61_621, 150_000), r)
    }

    @Test
    fun `the end stops where the cut would no longer fit`() {
        val r = dragTrim(TrimRange(0, 30_000), TrimHandle.End, 120_000, totalMs, 61_621)
        assertEquals(TrimRange(0, 61_621), r)
    }

    @Test
    fun `the end never passes the start, less the shortest cut`() {
        val r = dragTrim(TrimRange(10_000, 30_000), TrimHandle.End, -60_000, totalMs, 61_621)
        assertEquals(TrimRange(10_000, 11_000), r)
    }

    @Test
    fun `moving the window keeps its length and lands where it was dropped`() {
        val r = dragTrim(TrimRange(0, 60_000), TrimHandle.Window, 40_400, totalMs, 61_621)
        assertEquals(TrimRange(40_400, 100_400), r)
    }

    @Test
    fun `the window stops at the end of the video`() {
        val r = dragTrim(TrimRange(0, 60_000), TrimHandle.Window, 500_000, totalMs, 61_621)
        assertEquals(TrimRange(132_000, totalMs), r)
    }

    @Test
    fun `a range from the start to the end is the whole video`() {
        assertTrue(isWholeVideo(TrimRange(0, 24_000), 24_000))
        assertFalse(isWholeVideo(TrimRange(1_000, 24_000), 24_000))
    }

    @Test
    fun `the clock reads minutes and seconds, and hours past an hour`() {
        assertEquals("0:00", formatClock(0))
        assertEquals("1:01", formatClock(61_400))
        assertEquals("3:12", formatClock(192_000))
        assertEquals("1:02:05", formatClock(3_725_000))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a range that keeps nothing is refused`() {
        TrimRange(5_000, 5_000)
    }

    @Test
    fun `a video's meta line names its length and size`() {
        assertEquals("VID_2482.mp4 · video 3:12 · 148.0 MB", previewVideoMetaLabel("VID_2482.mp4", 192_000, totalBytes, 0, 1))
        assertEquals("Video · video  2/3", previewVideoMetaLabel(null, null, null, 1, 3))
    }

    // ---------------------------------------------------------------- preview state

    private fun video(id: String, bytes: Long = totalBytes) = PendingAttachment(
        localId = id,
        uri = "content://media/$id",
        mimeType = "video/mp4",
        kind = "file",
        sizeBytes = bytes,
        durationMs = totalMs.toInt(),
    )

    private fun cut(id: String, range: TrimRange) = video(id).copy(
        uri = "file:///cache/trimmed_videos/$id-${range.startMs}.mp4",
        sizeBytes = estimateTrimBytes(range, totalMs, totalBytes),
    )

    private fun opened(state: MediaPreviewState, id: String = "v") =
        openTrimEditor(state, id, totalMs, totalBytes, cap)

    @Test
    fun `the editor opens on what fits, and reopens on the range last kept`() {
        val state = mediaPreviewFor(listOf(video("v")))!!
        assertEquals(TrimRange(0, 61_621), opened(state).trimEditor!!.work)

        val kept = TrimRange(20_000, 60_000)
        val applied = applyTrim(opened(state), "v", kept, cut("v", kept)).state
        assertEquals(kept, opened(applied).trimEditor!!.work)
        assertEquals(video("v"), originalPick(applied, "v"))
    }

    @Test
    fun `opening marks the video as prompted, so it does not open by itself again`() {
        assertTrue("v" in opened(mediaPreviewFor(listOf(video("v")))!!).trimPrompted)
    }

    @Test
    fun `a trim swaps the cut into the same slot, and a second trim supersedes the first cut`() {
        val first = TrimRange(0, 40_000)
        val once = applyTrim(opened(mediaPreviewFor(listOf(video("v")))!!), "v", first, cut("v", first))
        assertNull("the picker's bytes are not ours to delete", once.superseded)
        assertEquals(cut("v", first).uri, once.state.picks.single().uri)
        assertTrue(isEdited(once.state, "v"))

        val second = TrimRange(10_000, 50_000)
        val twice = applyTrim(opened(once.state), "v", second, cut("v", second))
        assertEquals(cut("v", first).uri, twice.superseded?.uri)
        assertEquals(video("v"), twice.state.originals["v"])
    }

    @Test
    fun `keeping the whole video restores the original`() {
        val first = TrimRange(0, 40_000)
        val once = applyTrim(opened(mediaPreviewFor(listOf(video("v")))!!), "v", first, cut("v", first)).state
        val restored = applyTrim(opened(once), "v", TrimRange(0, totalMs), trimmed = null)
        assertEquals(video("v"), restored.state.picks.single())
        assertTrue(restored.state.trims.isEmpty())
        assertFalse(isEdited(restored.state, "v"))
    }

    @Test
    fun `a removed video takes its trim with it, and a trimmed one counts as an edited copy`() {
        val first = TrimRange(0, 40_000)
        val state = applyTrim(opened(mediaPreviewFor(listOf(video("v"), video("w")))!!), "v", first, cut("v", first)).state
        assertEquals(listOf(cut("v", first).uri), editedPicks(state).map { it.uri })
        val removed = removeCurrentPick(state.copy(currentIndex = 0))!!
        assertFalse("v" in removed.trims)
    }

    @Test
    fun `a cut's progress is kept while it runs, and dropped when Cancel stops it`() {
        val running = trimProgress(trimSaving(opened(mediaPreviewFor(listOf(video("v")))!!)), 0.4f)
        assertEquals(0.4f, running.trimEditor!!.progress)
        val stopped = trimCutStopped(running).trimEditor!!
        assertFalse(stopped.saving)
        assertNull(stopped.progress)
        assertNull("no progress once nothing is cutting", trimProgress(trimCutStopped(running), 0.9f).trimEditor!!.progress)
    }

    @Test
    fun `nothing moves while Done is cutting, and Reset returns to what fits`() {
        val saving = trimSaving(opened(mediaPreviewFor(listOf(video("v")))!!))
        assertSame(saving, withTrimWork(saving, TrimRange(5_000, 10_000)))

        val moved = withTrimWork(opened(mediaPreviewFor(listOf(video("v")))!!), TrimRange(5_000, 10_000))
        assertEquals(TrimRange(0, 61_621), resetTrimWork(moved, cap).trimEditor!!.work)
    }
}
