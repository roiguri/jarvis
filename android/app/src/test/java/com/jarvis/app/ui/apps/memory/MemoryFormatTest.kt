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
    fun `the meta line joins what it has and omits what it does not`() {
        assertEquals("1.0 KB · updated 2 min ago", fileMeta(1024, "2026-08-05T11:58:00Z", now))
        assertEquals("1.0 KB", fileMeta(1024, null, now))
        assertEquals("updated 2 min ago", fileMeta(null, "2026-08-05T11:58:00Z", now))
        assertEquals("", fileMeta(null, null, now))
    }
}
