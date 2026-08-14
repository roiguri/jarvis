package com.jarvis.app.ui.chat.blocks

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [blockRenderState]'s own decision: the block's own `state` and any local tap, mapped to what a
 * card draws. There is no Compose test harness in this repo, so this pure function is the covered
 * part — the composable itself is verified on glass.
 *
 * Nothing here reads a *kind's* vocabulary: this function hands the hub's raw string on untouched,
 * and what `confirmed` or `expired` mean to a confirmation is [ConfirmationOutcomeTest]'s.
 */
class BlockRenderStateTest {

    @Test
    fun `a null state renders live`() {
        assertEquals(BlockRenderState.Live, blockRenderState(null))
    }

    @Test
    fun `any non-null state resolves, carrying the hub's own string unread`() {
        // The point of the raw string: this function never learns a kind's vocabulary, so a value
        // it has never heard of resolves exactly like one it has. Reading it is the card's job.
        assertEquals(BlockRenderState.Resolved("confirmed"), blockRenderState("confirmed"))
        assertEquals(BlockRenderState.Resolved("cancelled"), blockRenderState("cancelled"))
        assertEquals(BlockRenderState.Resolved("expired"), blockRenderState("expired"))
        assertEquals(BlockRenderState.Resolved("logged"), blockRenderState("logged"))
        assertEquals(BlockRenderState.Resolved("superseded"), blockRenderState("superseded"))
    }

    // ---- the tap's own local overlay ----

    @Test
    fun `with no server state and no local tap, it still reads live`() {
        assertEquals(BlockRenderState.Live, blockRenderState(state = null, localTap = null))
    }

    @Test
    fun `a committed tap renders committed, naming which button was tapped`() {
        assertEquals(
            BlockRenderState.Committed("confirm"),
            blockRenderState(state = null, localTap = BlockTapState.Committed("confirm")),
        )
    }

    @Test
    fun `an awaiting tap renders awaiting, naming which button was tapped`() {
        assertEquals(
            BlockRenderState.Awaiting("confirm"),
            blockRenderState(state = null, localTap = BlockTapState.Awaiting("confirm")),
        )
    }

    @Test
    fun `a timed-out tap renders TimedOut`() {
        assertEquals(
            BlockRenderState.TimedOut,
            blockRenderState(state = null, localTap = BlockTapState.TimedOut),
        )
    }

    @Test
    fun `a failed tap renders Failed`() {
        // Carries no `action_id` of its own — the retry is a fresh tap on a live button, never a
        // replay of which one failed (the control that once read it back is gone).
        assertEquals(
            BlockRenderState.Failed,
            blockRenderState(state = null, localTap = BlockTapState.Failed),
        )
    }

    @Test
    fun `an offline-refused tap renders OfflineRefused, distinct from Failed`() {
        assertEquals(
            BlockRenderState.OfflineRefused,
            blockRenderState(state = null, localTap = BlockTapState.OfflineRefused),
        )
    }

    @Test
    fun `a tap resolved elsewhere locks to the state its own detail carried`() {
        assertEquals(
            BlockRenderState.Resolved("confirmed"),
            blockRenderState(state = null, localTap = BlockTapState.ResolvedElsewhere("confirmed")),
        )
    }

    @Test
    fun `the block's own server state always wins over a local tap, once it resolves`() {
        // The block's own `message_updated` has already caught up — a stale local Awaiting must
        // not out-rank it and leave the card looking mid-flight forever.
        assertEquals(
            BlockRenderState.Resolved("cancelled"),
            blockRenderState(state = "cancelled", localTap = BlockTapState.Awaiting("confirm")),
        )
    }

    @Test
    fun `the block's own server state also wins over a still-committed local tap`() {
        // A fast, below-LLM resolve can land before the grace window even promotes Committed to
        // Awaiting — this is what keeps that race from ever reading as anything but resolved.
        assertEquals(
            BlockRenderState.Resolved("confirmed"),
            blockRenderState(state = "confirmed", localTap = BlockTapState.Committed("confirm")),
        )
    }
}
