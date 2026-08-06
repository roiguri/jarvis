package com.jarvis.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The pure boundary logic behind the thinking indicator's escalation ladder. The clock that
 * drives real turns is [ChatViewModel]'s own — see [ChatViewModelThinkingTest] for that — this
 * only pins where each rung starts.
 */
class ThinkingTierTest {

    @Test
    fun `just under 4s is still Plain`() {
        assertEquals(ThinkingTier.PLAIN, tierFor(THINKING_TIER_WORKING_AT_MS - 1))
    }

    @Test
    fun `exactly 4s is already Working`() {
        assertEquals(ThinkingTier.WORKING, tierFor(THINKING_TIER_WORKING_AT_MS))
    }

    @Test
    fun `just over 4s is Working`() {
        assertEquals(ThinkingTier.WORKING, tierFor(THINKING_TIER_WORKING_AT_MS + 1))
    }

    @Test
    fun `just under 12s is still Working`() {
        assertEquals(ThinkingTier.WORKING, tierFor(THINKING_TIER_STUCK_AT_MS - 1))
    }

    @Test
    fun `exactly 12s is already Stuck`() {
        assertEquals(ThinkingTier.STUCK, tierFor(THINKING_TIER_STUCK_AT_MS))
    }

    @Test
    fun `just over 12s is Stuck`() {
        assertEquals(ThinkingTier.STUCK, tierFor(THINKING_TIER_STUCK_AT_MS + 1))
    }

    @Test
    fun `zero elapsed is Plain`() {
        assertEquals(ThinkingTier.PLAIN, tierFor(0L))
    }
}
