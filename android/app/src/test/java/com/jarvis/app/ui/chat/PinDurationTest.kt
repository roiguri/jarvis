package com.jarvis.app.ui.chat

import com.jarvis.app.data.cache.CachedMessage
import com.jarvis.app.data.cache.Pin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

/**
 * The duration options' arithmetic and wording, and when Pin is offered. Fixed zone and locale, for
 * the reason [MessageTimeTest] gives.
 */
class PinDurationTest {

    private val zone = ZoneId.of("Asia/Jerusalem")
    private val us = Locale.US

    // Friday 2026-10-02, 10:14 local.
    private val now = ZonedDateTime.of(2026, 10, 2, 10, 14, 0, 0, zone).toInstant().toEpochMilli()

    private fun detail(duration: PinDuration, is24Hour: Boolean = false, at: Long = now) =
        pinUntilDetail(duration, at, is24Hour, zone, us)

    @Test
    fun `expiry is now plus the lifetime, and null for until-unpinned`() {
        assertEquals(now + 24L * 3_600_000, PinDuration.HOURS_24.expiresAt(now))
        assertEquals(now + 7L * 86_400_000, PinDuration.DAYS_7.expiresAt(now))
        assertEquals(now + 30L * 86_400_000, PinDuration.DAYS_30.expiresAt(now))
        assertNull(PinDuration.UNTIL_UNPINNED.expiresAt(now))
    }

    @Test
    fun `24 hours reads as tomorrow with the time of day`() {
        assertEquals("Until tomorrow, 10:14 AM", detail(PinDuration.HOURS_24))
        assertEquals("Until tomorrow, 10:14", detail(PinDuration.HOURS_24, is24Hour = true))
    }

    @Test
    fun `longer durations name only the date`() {
        assertEquals("Until Fri, Oct 9", detail(PinDuration.DAYS_7))
        assertEquals("Until Sun, Nov 1", detail(PinDuration.DAYS_30))
    }

    @Test
    fun `until-unpinned has no detail`() {
        assertNull(detail(PinDuration.UNTIL_UNPINNED))
    }

    @Test
    fun `a 24 hour pin that lands on the same calendar date reads as today`() {
        // The clocks go back at 02:00 on 2026-10-25 in this zone, so that date is 25 hours long:
        // 24 hours after 00:30 on it is still the same date, at 23:30.
        val beforeClockChange = ZonedDateTime.of(2026, 10, 25, 0, 30, 0, 0, zone).toInstant().toEpochMilli()

        assertEquals("Until today, 11:30 PM", detail(PinDuration.HOURS_24, at = beforeClockChange))
    }

    private fun message(serverId: Int?) = CachedMessage(
        localId = 1,
        serverId = serverId,
        clientMsgId = null,
        role = "assistant",
        text = "hello",
        createdAt = "2026-01-01T00:00:00Z",
        sendState = "SENT",
    )

    @Test
    fun `pin is offered for one synced unpinned message`() {
        assertTrue(selectionCanPin(listOf(message(serverId = 7)), pinnedServerIds = emptySet()))
        assertTrue(selectionCanPin(listOf(message(serverId = 7)), pinnedServerIds = setOf(8)))
    }

    @Test
    fun `pin is hidden for none, several, an unsent message, or an already pinned one`() {
        assertFalse(selectionCanPin(emptyList(), emptySet()))
        assertFalse(selectionCanPin(listOf(message(1), message(2)), emptySet()))
        assertFalse(selectionCanPin(listOf(message(serverId = null)), emptySet()))
        assertFalse(selectionCanPin(listOf(message(serverId = 7)), setOf(7)))
    }

    @Test
    fun `pin and unpin take the one slot by turns across the whole truth table`() {
        val live = setOf(7)
        // Pair is (pin offered, unpin offered).
        fun offered(selected: List<CachedMessage>) =
            selectionCanPin(selected, live) to selectionCanUnpin(selected, live)

        assertEquals(false to false, offered(emptyList()))
        assertEquals(false to false, offered(listOf(message(1), message(2))))
        assertEquals(false to false, offered(listOf(message(serverId = null))))
        assertEquals(false to true, offered(listOf(message(serverId = 7))))
        // A lapsed pin is not in the live set, so the message reads as unpinned again.
        assertEquals(true to false, offered(listOf(message(serverId = 8))))
        // Two messages never offer Unpin, even when both are pinned.
        assertEquals(false to false, offered(listOf(message(7), message(7))))
    }

    @Test
    fun `the toast names the chosen duration, and a bare pin for until-unpinned`() {
        assertEquals("Pinned for 24 hours", PinDuration.HOURS_24.toastText)
        assertEquals("Pinned for 7 days", PinDuration.DAYS_7.toastText)
        assertEquals("Pinned for 30 days", PinDuration.DAYS_30.toastText)
        assertEquals("Pinned", PinDuration.UNTIL_UNPINNED.toastText)
    }

    private fun row(localId: Long, serverId: Int) = message(serverId).copy(localId = localId)

    @Test
    fun `a message selected from the bar resolves though it is outside the loaded window`() {
        val window = listOf(row(10, 100), row(11, 101))
        val offWindow = row(2, 2)
        val pins = listOf(PinnedMessage(Pin(2, null), offWindow))

        // The bar's long-press selects exactly the shown pin's local id.
        val selection = MessageSelection()
        selection.enter(pins.first().message.localId)

        assertEquals(listOf(offWindow), resolveSelected(selection.selectedIds, window, pins.map { it.message }))
    }

    @Test
    fun `resolving takes a windowed message from the window and never twice`() {
        val inWindow = row(10, 100)
        val resolved = resolveSelected(setOf(10, 11), listOf(inWindow, row(11, 101)), listOf(inWindow, row(12, 102)))

        assertEquals(listOf(10L, 11L), resolved.map { it.localId })
        assertEquals(emptyList<CachedMessage>(), resolveSelected(emptySet(), listOf(inWindow), listOf(inWindow)))
    }

    @Test
    fun `a selection ends only when it names ids and none resolve`() {
        val one = listOf(row(1, 1))

        assertTrue(selectionResolvedToNothing(setOf(5), emptyList()))
        assertFalse(selectionResolvedToNothing(emptySet(), emptyList()))
        assertFalse(selectionResolvedToNothing(setOf(1), one))
        // One of two gone leaves the other to act on: in-window behaviour is unchanged.
        assertFalse(selectionResolvedToNothing(setOf(1, 5), one))
    }
}
