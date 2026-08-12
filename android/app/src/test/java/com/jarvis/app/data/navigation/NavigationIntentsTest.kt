package com.jarvis.app.data.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationIntentsTest {

    private val intents = NavigationIntents()

    @Test
    fun `nothing is pending until something is submitted`() {
        assertNull(intents.pending.value)
        assertNull(intents.consume())
    }

    @Test
    fun `a submitted intent is claimed exactly once`() {
        intents.submit(NavigationIntent.Pairing("https://hub.example"))
        assertEquals(NavigationIntent.Pairing("https://hub.example"), intents.pending.value)

        assertEquals(NavigationIntent.Pairing("https://hub.example"), intents.consume())
        // The second claim is the rotation that recomposes the NavHost, or a second collector
        // racing the first — neither may re-fire a route the first pass already took.
        assertNull(intents.consume())
        assertNull(intents.pending.value)
    }

    @Test
    fun `consuming leaves nothing to replay across a recreate`() {
        intents.submit(NavigationIntent.Pairing("https://hub.example"))
        intents.consume()

        // The holder lives on the container, so it survives an Activity recreate untouched —
        // unlike an Intent still carrying its payload, which a rotated onCreate would read
        // again. Nothing here resubmits on its own, so the slot stays empty.
        assertNull(intents.pending.value)
        assertNull(intents.consume())
    }

    @Test
    fun `a later submission takes the slot from an unclaimed earlier one`() {
        intents.submit(NavigationIntent.Pairing("https://old.example"))
        intents.submit(NavigationIntent.Pairing("https://new.example"))

        assertEquals(NavigationIntent.Pairing("https://new.example"), intents.consume())
    }

    @Test
    fun `an intent submitted after a claim stands on its own`() {
        intents.submit(NavigationIntent.Pairing("https://first.example"))
        intents.consume()

        intents.submit(NavigationIntent.Pairing("https://second.example"))
        assertEquals(NavigationIntent.Pairing("https://second.example"), intents.consume())
    }

    // --- consumeNotificationTap: the tap's own second reader, claiming only its own event ---

    @Test
    fun `a pending notification tap is claimed by consumeNotificationTap, and only once`() {
        intents.submit(NavigationIntent.NotificationTap)

        assertTrue(intents.consumeNotificationTap())
        assertFalse(intents.consumeNotificationTap())
        assertNull(intents.pending.value)
    }

    @Test
    fun `consumeNotificationTap finds nothing when nothing is pending`() {
        assertFalse(intents.consumeNotificationTap())
    }

    @Test
    fun `consumeNotificationTap leaves a pending pairing link untouched for the ordinary consume`() {
        intents.submit(NavigationIntent.Pairing("https://hub.example"))

        assertFalse(intents.consumeNotificationTap())
        assertEquals(NavigationIntent.Pairing("https://hub.example"), intents.consume())
    }

    @Test
    fun `the ordinary consume claims a pending notification tap too — it is not type-selective`() {
        intents.submit(NavigationIntent.NotificationTap)

        assertEquals(NavigationIntent.NotificationTap, intents.consume())
        assertFalse("already claimed by consume() above — nothing left for consumeNotificationTap", intents.consumeNotificationTap())
    }
}
