package com.jarvis.app.ui.chat

import com.jarvis.app.data.chat.CommandDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The inline ghost-text suffix: what it shows on a sole match, and the cases where there is
 * nothing unambiguous to complete to.
 *
 * Fixture list mirrors `fake_agent`'s four real declared commands, same as [SlashMenuStateTest].
 */
class GhostSuffixTest {

    private val commands = listOf(
        CommandDto("card", "Show a card"),
        CommandDto("confirm", "Ask for confirmation"),
        CommandDto("markdown", "Render markdown"),
        CommandDto("depth", "Nested reply"),
    )

    @Test
    fun `a sole match shows the remaining letters as the suffix`() {
        val state = SlashMenuState(commands)
        state.onDraftChanged("/mark")
        assertEquals("down", ghostSuffix(state.current, "/mark"))
    }

    @Test
    fun `case-insensitive typing still yields the declared name's own casing`() {
        val state = SlashMenuState(commands)
        state.onDraftChanged("/MARK")
        assertEquals("down", ghostSuffix(state.current, "/MARK"))
    }

    @Test
    fun `two or more matches show no suffix`() {
        val state = SlashMenuState(commands)
        state.onDraftChanged("/c")
        assertEquals(2, state.current.matches.size)
        assertNull(ghostSuffix(state.current, "/c"))
    }

    @Test
    fun `zero matches show no suffix`() {
        val state = SlashMenuState(commands)
        state.onDraftChanged("/z")
        assertNull(ghostSuffix(state.current, "/z"))
    }

    @Test
    fun `the draft already spelling the full name shows no suffix`() {
        val state = SlashMenuState(commands)
        state.onDraftChanged("/markdown")
        assertEquals(1, state.current.matches.size)
        assertNull(ghostSuffix(state.current, "/markdown"))
    }

    @Test
    fun `a dismissed menu shows no suffix even with a sole match underneath`() {
        val state = SlashMenuState(commands)
        state.onDraftChanged("/mark")
        assertEquals(1, state.current.matches.size)
        state.onDismissed()
        assertNull(ghostSuffix(state.current, "/mark"))
    }

    @Test
    fun `no leading slash shows no suffix`() {
        val state = SlashMenuState(commands)
        state.onDraftChanged("card")
        assertNull(ghostSuffix(state.current, "card"))
    }
}
