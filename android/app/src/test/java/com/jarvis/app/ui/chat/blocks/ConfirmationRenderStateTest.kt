package com.jarvis.app.ui.chat.blocks

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [confirmationRenderState]'s own decision: every `state` value a confirmation block can carry,
 * mapped to what the card draws. There is no Compose test harness in this repo, so this pure
 * function is the covered part — the composable itself is verified on glass.
 */
class ConfirmationRenderStateTest {

    @Test
    fun `a null state renders live`() {
        assertEquals(ConfirmationRenderState.Live, confirmationRenderState(null))
    }

    @Test
    fun `a confirmed state locks on the confirmed outcome`() {
        assertEquals(
            ConfirmationRenderState.Locked(ConfirmationOutcome.CONFIRMED),
            confirmationRenderState("confirmed"),
        )
    }

    @Test
    fun `a cancelled state locks on the cancelled outcome`() {
        assertEquals(
            ConfirmationRenderState.Locked(ConfirmationOutcome.CANCELLED),
            confirmationRenderState("cancelled"),
        )
    }

    @Test
    fun `an expired state locks on the expired outcome`() {
        assertEquals(
            ConfirmationRenderState.Locked(ConfirmationOutcome.EXPIRED),
            confirmationRenderState("expired"),
        )
    }

    @Test
    fun `a state this app does not recognise still locks, folded into expired`() {
        // Today's hub only ever sends the three states above — this exercises the fallback a
        // version-skewed hub would actually reach, so the choice stays pinned rather than an
        // incidental default nothing tests.
        assertEquals(
            ConfirmationRenderState.Locked(ConfirmationOutcome.EXPIRED),
            confirmationRenderState("superseded"),
        )
    }

    // ---- the tap's own local overlay ----

    @Test
    fun `with no server state and no local tap, it still reads live`() {
        assertEquals(ConfirmationRenderState.Live, confirmationRenderState(state = null, localTap = null))
    }

    @Test
    fun `a committed tap renders committed, naming which button was tapped`() {
        assertEquals(
            ConfirmationRenderState.Committed("confirm"),
            confirmationRenderState(state = null, localTap = ConfirmationTapState.Committed("confirm")),
        )
    }

    @Test
    fun `an awaiting tap renders awaiting, naming which button was tapped`() {
        assertEquals(
            ConfirmationRenderState.Awaiting("confirm"),
            confirmationRenderState(state = null, localTap = ConfirmationTapState.Awaiting("confirm")),
        )
    }

    @Test
    fun `a timed-out tap renders TimedOut`() {
        assertEquals(
            ConfirmationRenderState.TimedOut,
            confirmationRenderState(state = null, localTap = ConfirmationTapState.TimedOut),
        )
    }

    @Test
    fun `a failed tap renders Failed`() {
        // Carries no `action_id` of its own — the retry is a fresh tap on a live button, never a
        // replay of which one failed (the control that once read it back is gone).
        assertEquals(
            ConfirmationRenderState.Failed,
            confirmationRenderState(state = null, localTap = ConfirmationTapState.Failed),
        )
    }

    @Test
    fun `an offline-refused tap renders OfflineRefused, distinct from Failed`() {
        assertEquals(
            ConfirmationRenderState.OfflineRefused,
            confirmationRenderState(state = null, localTap = ConfirmationTapState.OfflineRefused),
        )
    }

    @Test
    fun `a tap resolved elsewhere locks to the state its own detail carried`() {
        assertEquals(
            ConfirmationRenderState.Locked(ConfirmationOutcome.CONFIRMED),
            confirmationRenderState(state = null, localTap = ConfirmationTapState.ResolvedElsewhere("confirmed")),
        )
    }

    @Test
    fun `the block's own server state always wins over a local tap, once it resolves`() {
        // The block's own `message_updated` has already caught up — a stale local Awaiting must
        // not out-rank it and leave the card looking mid-flight forever.
        assertEquals(
            ConfirmationRenderState.Locked(ConfirmationOutcome.CANCELLED),
            confirmationRenderState(state = "cancelled", localTap = ConfirmationTapState.Awaiting("confirm")),
        )
    }

    @Test
    fun `the block's own server state also wins over a still-committed local tap`() {
        // A fast, below-LLM resolve can land before the grace window even promotes Committed to
        // Awaiting — this is what keeps that race from ever reading as anything but Locked.
        assertEquals(
            ConfirmationRenderState.Locked(ConfirmationOutcome.CONFIRMED),
            confirmationRenderState(state = "confirmed", localTap = ConfirmationTapState.Committed("confirm")),
        )
    }
}
