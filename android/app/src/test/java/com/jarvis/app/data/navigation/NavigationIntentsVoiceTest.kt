package com.jarvis.app.data.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationIntentsVoiceTest {

    @Test
    fun consumeStartVoiceMessageClaimsOnce() {
        val intents = NavigationIntents()
        intents.submit(NavigationIntent.StartVoiceMessage)
        assertTrue(intents.consumeStartVoiceMessage())
        assertFalse(intents.consumeStartVoiceMessage())
        assertNull(intents.pending.value)
    }

    @Test
    fun consumeStartVoiceMessageLeavesOtherIntentsUntouched() {
        val intents = NavigationIntents()
        val openApp = NavigationIntent.OpenApp(ns = "collections", path = "42")
        intents.submit(openApp)
        assertFalse(intents.consumeStartVoiceMessage())
        assertEquals(openApp, intents.pending.value)
    }
}
