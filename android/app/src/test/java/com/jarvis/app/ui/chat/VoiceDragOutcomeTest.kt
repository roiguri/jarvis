package com.jarvis.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [voiceDragOutcome] — the drag's own three-way verdict, and its two boundaries. `cancelSlidePx`
 * and `lockRisePx` are picked as round, unrelated numbers so a test that swaps one for the other
 * by mistake fails loudly rather than by coincidence.
 */
class VoiceDragOutcomeTest {

    private val cancelSlidePx = 200f
    private val lockRisePx = 80f

    @Test
    fun `short of both is no outcome`() {
        assertEquals(VoiceDragOutcome.NONE, voiceDragOutcome(dx = -10f, dy = -10f, cancelSlidePx, lockRisePx))
    }

    @Test
    fun `past the lock rise and short of half the cancel reach locks`() {
        assertEquals(VoiceDragOutcome.LOCK, voiceDragOutcome(dx = -20f, dy = -90f, cancelSlidePx, lockRisePx))
    }

    @Test
    fun `past the cancel reach cancels even unrisen`() {
        assertEquals(VoiceDragOutcome.CANCEL, voiceDragOutcome(dx = -210f, dy = 0f, cancelSlidePx, lockRisePx))
    }

    @Test
    fun `past the cancel reach cancels even past the lock rise too`() {
        assertEquals(VoiceDragOutcome.CANCEL, voiceDragOutcome(dx = -210f, dy = -200f, cancelSlidePx, lockRisePx))
    }

    @Test
    fun `risen enough but past half the cancel reach without crossing it is no outcome`() {
        // Past the lock rise, but dx sits in the gap between half the cancel reach and the full
        // reach — neither region claims it, per this function's own KDoc.
        assertEquals(VoiceDragOutcome.NONE, voiceDragOutcome(dx = -150f, dy = -90f, cancelSlidePx, lockRisePx))
    }

    @Test
    fun `exactly the lock rise still locks`() {
        assertEquals(VoiceDragOutcome.LOCK, voiceDragOutcome(dx = -10f, dy = -lockRisePx, cancelSlidePx, lockRisePx))
    }

    @Test
    fun `exactly half the cancel reach does not lock`() {
        assertEquals(
            VoiceDragOutcome.NONE,
            voiceDragOutcome(dx = -cancelSlidePx / 2, dy = -90f, cancelSlidePx, lockRisePx),
        )
    }

    @Test
    fun `exactly the cancel reach cancels`() {
        assertEquals(VoiceDragOutcome.CANCEL, voiceDragOutcome(dx = -cancelSlidePx, dy = 0f, cancelSlidePx, lockRisePx))
    }

    @Test
    fun `one step short of the lock rise is no outcome`() {
        assertEquals(VoiceDragOutcome.NONE, voiceDragOutcome(dx = -20f, dy = -(lockRisePx - 1f), cancelSlidePx, lockRisePx))
    }

    @Test
    fun `one step past the lock rise still locks`() {
        assertEquals(VoiceDragOutcome.LOCK, voiceDragOutcome(dx = -20f, dy = -(lockRisePx + 1f), cancelSlidePx, lockRisePx))
    }

    @Test
    fun `one step short of half the cancel reach still locks`() {
        assertEquals(
            VoiceDragOutcome.LOCK,
            voiceDragOutcome(dx = -(cancelSlidePx / 2 - 1f), dy = -90f, cancelSlidePx, lockRisePx),
        )
    }

    @Test
    fun `one step past half the cancel reach is no outcome`() {
        assertEquals(
            VoiceDragOutcome.NONE,
            voiceDragOutcome(dx = -(cancelSlidePx / 2 + 1f), dy = -90f, cancelSlidePx, lockRisePx),
        )
    }

    @Test
    fun `one step short of the cancel reach is no outcome`() {
        assertEquals(VoiceDragOutcome.NONE, voiceDragOutcome(dx = -(cancelSlidePx - 1f), dy = 0f, cancelSlidePx, lockRisePx))
    }

    @Test
    fun `one step past the cancel reach still cancels`() {
        assertEquals(VoiceDragOutcome.CANCEL, voiceDragOutcome(dx = -(cancelSlidePx + 1f), dy = 0f, cancelSlidePx, lockRisePx))
    }
}
