package com.jarvis.app.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DebugRouteTest {

    @Test
    fun `parses known routes case-insensitively and trims whitespace`() {
        assertEquals(Chat, DebugRoute.parse("chat"))
        assertEquals(Search, DebugRoute.parse("  SEARCH "))
        assertEquals(Settings, DebugRoute.parse("Settings"))
        assertEquals(AppScreen(ns = "collections"), DebugRoute.parse("collections"))
        assertEquals(AppScreen(ns = "fitness"), DebugRoute.parse("fitness"))
        assertEquals(AppScreen(ns = "memory"), DebugRoute.parse("memory"))
        assertEquals(AppScreen(ns = "travel"), DebugRoute.parse("travel"))
    }

    @Test
    fun `rejects null, blank, or unknown routes`() {
        assertNull(DebugRoute.parse(null))
        assertNull(DebugRoute.parse(""))
        assertNull(DebugRoute.parse("   "))
        assertNull(DebugRoute.parse("unknown"))
        assertNull(DebugRoute.parse("welcome"))
    }
}
