package com.jarvis.app.ui.chat

import com.jarvis.app.data.chat.CommandDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [declaredCommandRange]: the accent marks a command only where Jarvis will treat it as one.
 * Fixture list mirrors `fake_agent`'s declared commands, as [SlashMenuStateTest] does.
 */
class DeclaredCommandRangeTest {

    private val commands = listOf(
        CommandDto("card", "Show a card"),
        CommandDto("confirm", "Ask for confirmation"),
        CommandDto("markdown", "Render markdown"),
        CommandDto("depth", "Nested reply"),
    )

    @Test
    fun `a declared command opening the draft is marked, name only`() {
        assertEquals(0 until 5, declaredCommandRange("/card show me", commands))
        assertEquals(0 until 9, declaredCommandRange("/markdown", commands))
        assertEquals(0 until 8, declaredCommandRange("/confirm\nnext line", commands))
    }

    @Test
    fun `matched as the menu matches, ignoring case`() {
        assertEquals(0 until 5, declaredCommandRange("/CARD x", commands))
    }

    @Test
    fun `nothing Jarvis would not treat as a command is marked`() {
        assertNull(declaredCommandRange("/car", commands)) // a prefix, still being typed
        assertNull(declaredCommandRange("/cards", commands)) // not declared
        assertNull(declaredCommandRange("/", commands))
        assertNull(declaredCommandRange("see /card", commands)) // not at the start
        assertNull(declaredCommandRange(" /card", commands))
        assertNull(declaredCommandRange("/card", emptyList())) // the list has not loaded
    }

    @Test
    fun `the leading command's name is what a bubble looks for`() {
        assertEquals("card", declaredLeadingCommand("/card show me", commands))
        assertEquals("CARD", declaredLeadingCommand("/CARD", commands))
        assertNull(declaredLeadingCommand("/cards", commands))
        assertNull(declaredLeadingCommand("hello", commands))
    }
}
