package com.jarvis.app.ui.chat

import com.jarvis.app.data.chat.CommandDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The open/close/filter rules, and the dismiss lifecycle that has no keyboard to drive it.
 *
 * Fixture list mirrors `fake_agent`'s four real declared commands, so the filtering cases
 * read against a realistic set rather than an invented one.
 */
class SlashMenuStateTest {

    private val commands = listOf(
        CommandDto("card", "Show a card"),
        CommandDto("confirm", "Ask for confirmation"),
        CommandDto("markdown", "Render markdown"),
        CommandDto("depth", "Nested reply"),
    )

    private fun names(menu: SlashMenu) = menu.matches.map { it.name }

    @Test
    fun `a lone slash opens with every command matching`() {
        val state = SlashMenuState(commands)
        state.onDraftChanged("/")
        assertTrue(state.current.isOpen)
        assertEquals(listOf("card", "confirm", "markdown", "depth"), names(state.current))
    }

    @Test
    fun `a prefix filters to the matching command, case-insensitively`() {
        val state = SlashMenuState(commands)
        state.onDraftChanged("/ca")
        assertTrue(state.current.isOpen)
        assertEquals(listOf("card"), names(state.current))

        state.onDraftChanged("/CA")
        assertTrue(state.current.isOpen)
        assertEquals(listOf("card"), names(state.current))
    }

    @Test
    fun `no matching command closes the menu`() {
        val state = SlashMenuState(commands)
        state.onDraftChanged("/z")
        assertFalse(state.current.isOpen)
        assertEquals(emptyList<CommandDto>(), state.current.matches)
    }

    @Test
    fun `a space after the command name closes the menu — the argument has started`() {
        val state = SlashMenuState(commands)
        state.onDraftChanged("/card extra")
        assertFalse(state.current.isOpen)
    }

    @Test
    fun `no leading slash never opens the menu`() {
        val state = SlashMenuState(commands)
        state.onDraftChanged("card")
        assertFalse(state.current.isOpen)
    }

    @Test
    fun `dismissing hides the menu, but the next edit reopens it if a match still exists`() {
        val state = SlashMenuState(commands)
        state.onDraftChanged("/ca")
        assertTrue(state.current.isOpen)

        state.onDismissed()
        assertFalse(state.current.isOpen)

        state.onDraftChanged("/car")
        assertTrue(state.current.isOpen)
        assertEquals(listOf("card"), names(state.current))
    }

    /**
     * Proves dismissal is cleared by ANY edit — not only ones that change the match set. The
     * draft below yields the same single match (`card`) both before and after the edit.
     */
    @Test
    fun `dismissal clears even when the edit leaves the match set unchanged`() {
        val state = SlashMenuState(commands)
        state.onDraftChanged("/car")
        assertTrue(state.current.isOpen)
        assertEquals(listOf("card"), names(state.current))

        state.onDismissed()
        assertFalse(state.current.isOpen)

        state.onDraftChanged("/card")
        assertTrue(state.current.isOpen)
        assertEquals(listOf("card"), names(state.current))
    }

    @Test
    fun `an empty command list never opens, for any draft`() {
        val state = SlashMenuState(emptyList())
        state.onDraftChanged("/")
        assertFalse(state.current.isOpen)
        assertEquals(emptyList<CommandDto>(), state.current.matches)
    }
}
