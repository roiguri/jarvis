package com.jarvis.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pure decisions only. That the swipe yields to scrollers, taps, long-press and the system
 * edge gesture, and consumes a claimed touch, is not covered here: it lives in the pointer
 * handling and is checked on glass.
 */
class ReplySwipeTest {
    private val t = 100f

    private fun outcome(dx: Float, isUser: Boolean) = replySwipeOutcome(dx, isUser, t)

    @Test
    fun `a drag under the threshold does nothing`() {
        assertEquals(ReplySwipeOutcome.None, outcome(-99f, isUser = true))
        assertEquals(ReplySwipeOutcome.None, outcome(99f, isUser = false))
    }

    @Test
    fun `a drag past the threshold toward the middle replies`() {
        assertEquals(ReplySwipeOutcome.Reply, outcome(-100f, isUser = true))
        assertEquals(ReplySwipeOutcome.Reply, outcome(140f, isUser = false))
    }

    @Test
    fun `the wrong direction for the role does nothing`() {
        assertEquals(ReplySwipeOutcome.None, outcome(200f, isUser = true))
        assertEquals(ReplySwipeOutcome.None, outcome(-200f, isUser = false))
    }

    @Test
    fun `the swipe is off while selecting`() {
        assertFalse(replySwipeEnabled(selectionActive = true, canReply = true))
    }

    @Test
    fun `the swipe is off on a row reply is not offered for`() {
        assertFalse(replySwipeEnabled(selectionActive = false, canReply = false))
    }

    @Test
    fun `the swipe is on for a replyable row with nothing selected`() {
        assertTrue(replySwipeEnabled(selectionActive = false, canReply = true))
    }

    @Test
    fun `the latch fires once on crossing and not again until reset`() {
        val latch = ThresholdLatch()
        assertFalse(latch.update(false))
        assertTrue(latch.update(true))
        assertFalse(latch.update(true))
        assertFalse(latch.update(false))
        assertFalse(latch.update(true))
        latch.reset()
        assertTrue(latch.update(true))
    }

    @Test
    fun `the offset follows the finger to the threshold then resists toward the cap`() {
        assertEquals(0f, replySwipeOffset(-30f, t, 140f), 0f)
        assertEquals(60f, replySwipeOffset(60f, t, 140f), 0f)
        assertEquals(100f, replySwipeOffset(100f, t, 140f), 0f)
        val past = replySwipeOffset(200f, t, 140f)
        assertTrue(past > 100f && past < 140f)
        assertTrue(replySwipeOffset(2000f, t, 140f) < 140f)
        assertTrue(replySwipeOffset(300f, t, 140f) > past)
    }

    @Test
    fun `the glyph reaches full at the threshold`() {
        assertEquals(0f, replySwipeProgress(0f, t), 0f)
        assertEquals(0.5f, replySwipeProgress(50f, t), 0f)
        assertEquals(1f, replySwipeProgress(130f, t), 0f)
    }

    @Test
    fun `only a clearly sideways first movement claims the drag`() {
        assertTrue(isClearlyHorizontal(20f, 5f))
        assertFalse(isClearlyHorizontal(20f, 12f))
        assertFalse(isClearlyHorizontal(3f, 20f))
    }

    @Test
    fun `a touch in the system gesture zone is left to the system`() {
        assertTrue(startsInGestureInset(10f, 1000f, 24f, 24f))
        assertTrue(startsInGestureInset(990f, 1000f, 24f, 24f))
        assertFalse(startsInGestureInset(500f, 1000f, 24f, 24f))
    }
}
