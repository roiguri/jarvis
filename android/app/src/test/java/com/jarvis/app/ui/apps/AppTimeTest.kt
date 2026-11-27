package com.jarvis.app.ui.apps

import com.jarvis.app.data.network.ApiError
import com.jarvis.app.data.network.NetworkOutcome
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class AppTimeTest {

    private val now: Instant = Instant.parse("2026-08-05T12:00:00Z")

    @Test
    fun `times collapse to the coarsest true unit`() {
        assertEquals("just now", formatAgo("2026-08-05T11:59:30Z", now))
        assertEquals("2 min ago", formatAgo("2026-08-05T11:58:00Z", now))
        assertEquals("3 h ago", formatAgo("2026-08-05T09:00:00Z", now))
        assertEquals("yesterday", formatAgo("2026-08-04T09:00:00Z", now))
        assertEquals("4 days ago", formatAgo("2026-08-01T09:00:00Z", now))
    }

    @Test
    fun `an unparseable timestamp is dropped, not rendered as an error`() {
        // Nothing validates these — the hub relays the agent's payload untouched — so a
        // value that will not parse must cost the row its date, not the whole row.
        assertEquals("", formatAgo("last Tuesday", now))
        assertEquals("", formatAgo(null, now))
    }

    @Test
    fun `a clock skewed into the future reads as just now, never as negative time`() {
        assertEquals("just now", formatAgo("2026-08-05T12:00:30Z", now))
    }

    @Test
    fun `instant overload matches string formatting without re-parsing`() {
        assertEquals("2 min ago", formatAgo(Instant.parse("2026-08-05T11:58:00Z"), now))
        assertEquals("yesterday", formatAgo(Instant.parse("2026-08-04T09:00:00Z"), now))
        assertEquals("just now", formatAgo(now.plusSeconds(30), now))
    }

    @Test
    fun `appRefreshErrorMessage formats offline and generic errors with optional age`() {
        val twoMinutesAgo = now.minusSeconds(120).toEpochMilli()
        val threeHoursAgo = now.minusSeconds(3 * 3600).toEpochMilli()

        assertEquals(
            "Offline · updated 2 min ago",
            appRefreshErrorMessage(NetworkOutcome.Offline, twoMinutesAgo, now),
        )
        assertEquals("Offline", appRefreshErrorMessage(NetworkOutcome.Offline, null, now))

        assertEquals(
            "Couldn't refresh · updated 3 h ago",
            appRefreshErrorMessage(NetworkOutcome.Timeout, threeHoursAgo, now),
        )
        assertEquals(
            "Couldn't refresh · updated 3 h ago",
            appRefreshErrorMessage(
                NetworkOutcome.HttpFailure(504, ApiError("agent_timeout", "Timed out")),
                threeHoursAgo,
                now,
            ),
        )
        assertEquals("Couldn't refresh", appRefreshErrorMessage(NetworkOutcome.Unreachable, null, now))
    }
}
