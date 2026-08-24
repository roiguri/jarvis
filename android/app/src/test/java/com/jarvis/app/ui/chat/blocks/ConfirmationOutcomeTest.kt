package com.jarvis.app.ui.chat.blocks

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Confirmation's own reading of the raw `state` string the hub sends. [blockRenderState] carries
 * that string without interpreting it — `confirmed | cancelled | expired` is this kind's
 * vocabulary and no other's — so this is where that narrowing is covered.
 */
class ConfirmationOutcomeTest {

    @Test
    fun `a confirmed state reads as the confirmed outcome`() {
        assertEquals(ConfirmationOutcome.CONFIRMED, confirmationOutcomeFor("confirmed"))
    }

    @Test
    fun `a cancelled state reads as the cancelled outcome`() {
        assertEquals(ConfirmationOutcome.CANCELLED, confirmationOutcomeFor("cancelled"))
    }

    @Test
    fun `an expired state reads as the expired outcome`() {
        assertEquals(ConfirmationOutcome.EXPIRED, confirmationOutcomeFor("expired"))
    }

    @Test
    fun `a state this app does not recognise folds into expired`() {
        // Today's hub only ever sends the three states above — this exercises the fallback a
        // version-skewed hub would actually reach, so the choice stays pinned rather than an
        // incidental default nothing tests. The trade-off it pins is recorded on the function
        // itself: EXPIRED reads as "nobody decided", which is false for a resolved-but-unnamed
        // state, and every other single outcome would move the same false claim elsewhere.
        assertEquals(ConfirmationOutcome.EXPIRED, confirmationOutcomeFor("superseded"))
    }
}
