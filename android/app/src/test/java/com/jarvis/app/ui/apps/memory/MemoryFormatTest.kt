package com.jarvis.app.ui.apps.memory

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class MemoryFormatTest {

    private val now: Instant = Instant.parse("2026-08-05T12:00:00Z")

    @Test
    fun `sizes are shown at the precision a reader can use`() {
        assertEquals("512 B", formatSize(512))
        assertEquals("1.0 KB", formatSize(1024))
        assertEquals("3.5 KB", formatSize(3584))
        assertEquals("34 KB", formatSize(34_816))
        assertEquals("1.5 MB", formatSize(1_572_864))
    }

    @Test
    fun `modified times collapse to the coarsest true unit`() {
        assertEquals("just now", formatModified("2026-08-05T11:59:30Z", now))
        assertEquals("2 min ago", formatModified("2026-08-05T11:58:00Z", now))
        assertEquals("3 h ago", formatModified("2026-08-05T09:00:00Z", now))
        assertEquals("yesterday", formatModified("2026-08-04T09:00:00Z", now))
        assertEquals("4 days ago", formatModified("2026-08-01T09:00:00Z", now))
    }

    @Test
    fun `an unparseable timestamp is dropped, not rendered as an error`() {
        // Nothing validates these — the hub relays the agent's payload untouched — so a
        // value that will not parse must cost the row its date, not the whole row.
        assertEquals("", formatModified("last Tuesday", now))
        assertEquals("", formatModified(null, now))
    }

    @Test
    fun `a clock skewed into the future reads as just now, never as negative time`() {
        assertEquals("just now", formatModified("2026-08-05T12:00:30Z", now))
    }

    @Test
    fun `the meta line joins what it has and omits what it does not`() {
        assertEquals("1.0 KB · updated 2 min ago", fileMeta(1024, "2026-08-05T11:58:00Z", now))
        assertEquals("1.0 KB", fileMeta(1024, null, now))
        assertEquals("updated 2 min ago", fileMeta(null, "2026-08-05T11:58:00Z", now))
        assertEquals("", fileMeta(null, null, now))
    }
}
