package com.jarvis.app.ui.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [unreadCountPulsed] is the only pure logic in the badge's entrance-and-pulse motion — the
 * animations themselves are composition-level (`AnimatedVisibility`, an `Animatable` driven by
 * `LaunchedEffect`) and pin nothing a JVM test can assert on.
 */
class UnreadBadgeTest {

    @Test
    fun `a count that grows while already visible pulses`() {
        assertTrue(unreadCountPulsed(newCount = 3, previousCount = 2, wasVisible = true))
    }

    @Test
    fun `zero to n is an entrance, not a pulse, because it was not visible before`() {
        assertFalse(unreadCountPulsed(newCount = 3, previousCount = 0, wasVisible = false))
    }

    @Test
    fun `a count that shrinks never pulses`() {
        assertFalse(unreadCountPulsed(newCount = 1, previousCount = 3, wasVisible = true))
    }

    @Test
    fun `a count that holds steady never pulses`() {
        assertFalse(unreadCountPulsed(newCount = 2, previousCount = 2, wasVisible = true))
    }

    @Test
    fun `growth reported as not-yet-visible does not pulse, even though the count itself grew`() {
        // Guards the case the caller is responsible for keeping honest: a badge should never be
        // able to claim it grew while hidden, but the predicate does not trust that on its own.
        assertFalse(unreadCountPulsed(newCount = 5, previousCount = 3, wasVisible = false))
    }
}
