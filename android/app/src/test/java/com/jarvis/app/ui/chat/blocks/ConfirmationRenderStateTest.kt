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
}
