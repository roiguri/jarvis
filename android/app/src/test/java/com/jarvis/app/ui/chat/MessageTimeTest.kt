package com.jarvis.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId
import java.util.Locale

/**
 * The timestamp formatter, against the strings a server actually sends.
 *
 * Fixed zone and locale in every case, deliberately: a test that reads
 * `ZoneId.systemDefault()` passes on the machine that wrote it and says nothing about
 * anyone else's phone — which is exactly the class of test that let the `JsonNull` bug
 * through (the suite built its fixtures in Kotlin and tested the app against itself).
 */
class MessageTimeTest {

    private val jerusalem = ZoneId.of("Asia/Jerusalem") // UTC+3 in July
    private val us = Locale.US

    /**
     * **The exact shape our backend sends**, taken from the running spec models rather than
     * imagined: Pydantic normalises to `Z` and keeps microsecond precision. If only one of
     * these tests is allowed to matter, it is this one.
     */
    @Test
    fun `parses the Z form with microseconds, which is what the backend sends`() {
        val time = formatMessageTime("2026-07-11T22:30:27.522135Z", is24Hour = true, zone = jerusalem, locale = us)
        assertEquals("01:30", time)
    }

    @Test
    fun `parses the Z form without fractional seconds`() {
        val time = formatMessageTime("2026-07-12T09:30:00Z", is24Hour = true, zone = jerusalem, locale = us)
        assertEquals("12:30", time)
    }

    /**
     * Not what this backend emits — `Instant.parse` would reject it, and today nothing would
     * notice. It is here for M2, when payloads we did not author start arriving, and because
     * `+00:00` is precisely what Python's own `isoformat()` produces.
     */
    @Test
    fun `parses the offset form an agent might hand-serialise`() {
        val time = formatMessageTime("2026-07-12T09:30:00+00:00", is24Hour = true, zone = jerusalem, locale = us)
        assertEquals("12:30", time)
    }

    /** No offset at all. The protocol says UTC; reading it as local would shift it silently. */
    @Test
    fun `a naive datetime is read as UTC, not as local time`() {
        val time = formatMessageTime("2026-07-12T09:30:00", is24Hour = true, zone = jerusalem, locale = us)
        assertEquals("12:30", time)
    }

    /** The zone is applied, not ignored — the failure this catches renders every time in UTC. */
    @Test
    fun `renders in the reader's zone`() {
        val utc = formatMessageTime("2026-07-12T09:30:00Z", is24Hour = true, zone = ZoneId.of("UTC"), locale = us)
        val tokyo = formatMessageTime("2026-07-12T09:30:00Z", is24Hour = true, zone = ZoneId.of("Asia/Tokyo"), locale = us)
        assertEquals("09:30", utc)
        assertEquals("18:30", tokyo)
    }

    @Test
    fun `honours the twelve-hour setting`() {
        val time = formatMessageTime("2026-07-12T13:05:00Z", is24Hour = false, zone = ZoneId.of("UTC"), locale = us)
        assertEquals("1:05 PM", time)
    }

    @Test
    fun `honours the twenty-four-hour setting`() {
        val time = formatMessageTime("2026-07-12T13:05:00Z", is24Hour = true, zone = ZoneId.of("UTC"), locale = us)
        assertEquals("13:05", time)
    }

    /**
     * A message the server has never seen has no canonical time. Null, not a placeholder:
     * "just now" would be a fact on screen that no clock agrees with.
     */
    @Test
    fun `an empty created_at has no time`() {
        assertNull(formatMessageTime("", is24Hour = true, zone = jerusalem, locale = us))
    }

    /** A shape we cannot read must blank the stamp, never take the message down with it. */
    @Test
    fun `an unparseable created_at has no time`() {
        assertNull(formatMessageTime("last Tuesday", is24Hour = true, zone = jerusalem, locale = us))
    }
}
