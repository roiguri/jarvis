package com.jarvis.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** One toast at a time, replaced at once, and an action that cannot outlive its toast. */
class ActionToastTest {

    @Test
    fun `a toast with an action stays longer than one without`() {
        val state = ActionToastState()

        state.show("Pinned")
        assertEquals(2_000L, state.current!!.displayMillis)

        state.show("Unpinned", ToastAction("Undo") {})
        assertEquals(4_200L, state.current!!.displayMillis)
    }

    @Test
    fun `an error stays as long as a toast with an action, with or without one`() {
        val state = ActionToastState()

        state.show("Couldn't save", isError = true)
        assertEquals(4_200L, state.current!!.displayMillis)

        state.show("Couldn't save", ToastAction("Retry") {}, isError = true)
        assertEquals(4_200L, state.current!!.displayMillis)
    }

    @Test
    fun `a toast is not an error unless it says so`() {
        val state = ActionToastState()

        state.show("Pinned")
        assertEquals(false, state.current!!.isError)
        assertEquals(2_000L, state.current!!.displayMillis)

        state.show("Unpinned", ToastAction("Undo") {})
        assertEquals(false, state.current!!.isError)
        assertEquals(4_200L, state.current!!.displayMillis)

        state.show("Couldn't save", isError = true)
        assertEquals(true, state.current!!.isError)
    }

    @Test
    fun `a newer toast replaces the current one, and the old timer cannot take it down`() {
        val state = ActionToastState()
        state.show("first")
        val firstId = state.current!!.id

        state.show("second")
        state.dismiss(firstId)

        assertEquals("second", state.current!!.message)
        assertNotEquals(firstId, state.current!!.id)
    }

    @Test
    fun `dismissing the current toast clears it`() {
        val state = ActionToastState()
        state.show("Pinned")

        state.dismiss(state.current!!.id)

        assertNull(state.current)
    }

    @Test
    fun `performing runs the action once and takes the toast down`() {
        val state = ActionToastState()
        var runs = 0
        state.show("Unpinned", ToastAction("Undo") { runs++ })
        val id = state.current!!.id

        state.perform(id)
        state.perform(id)

        assertEquals(1, runs)
        assertNull(state.current)
    }

    @Test
    fun `an action cannot run once its toast was replaced or has gone`() {
        val state = ActionToastState()
        var runs = 0
        state.show("Unpinned", ToastAction("Undo") { runs++ })
        val staleId = state.current!!.id

        state.show("Pinned")
        state.perform(staleId)
        assertEquals(0, runs)
        assertEquals("Pinned", state.current!!.message)

        state.show("Unpinned", ToastAction("Undo") { runs++ })
        val id = state.current!!.id
        state.dismiss(id)
        state.perform(id)
        assertEquals(0, runs)
    }
}
