package com.jarvis.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Enter in a list: what the draft becomes and where the caret lands, plus which edits count as a
 * typed Enter at all.
 */
class ListContinuationTest {

    /** Types Enter at the `|` in [draft]; returns the resulting draft with the caret as `|`, or
     * null when the newline is left as typed. */
    private fun enter(draft: String): String? {
        val at = draft.indexOf('|')
        val text = draft.removeRange(at, at + 1).let { it.substring(0, at) + "\n" + it.substring(at) }
        val edit = listContinuation(text, at) ?: return null
        val result = text.replaceRange(edit.start, edit.end, edit.text)
        return result.substring(0, edit.caret) + "|" + result.substring(edit.caret)
    }

    @Test
    fun `a bullet continues with the same bullet`() {
        assertEquals("- milk\n- |", enter("- milk|"))
        assertEquals("* milk\n* |", enter("* milk|"))
        assertEquals("+ milk\n+ |", enter("+ milk|"))
    }

    @Test
    fun `a number continues with the next number and the same delimiter`() {
        assertEquals("1. eggs\n2. |", enter("1. eggs|"))
        assertEquals("9) eggs\n10) |", enter("9) eggs|"))
    }

    @Test
    fun `indent and gap are carried exactly`() {
        assertEquals("- a\n  -   b\n  -   |", enter("- a\n  -   b|"))
        assertEquals("\t1.\tx\n\t2.\t|", enter("\t1.\tx|"))
    }

    @Test
    fun `later items are not renumbered`() {
        assertEquals("1. a\n2. b\n3. |\n3. c", enter("1. a\n2. b|\n3. c"))
    }

    @Test
    fun `a bare marker ends the list, leaving the caret on an empty line`() {
        assertEquals("- milk\n|", enter("- milk\n- |"))
        assertEquals("1. a\n|", enter("1. a\n2.   |"))
        assertEquals("|", enter("  - |"))
    }

    @Test
    fun `Enter before an item's text splits it rather than ending the list`() {
        assertEquals("- \n- |milk", enter("- |milk"))
    }

    @Test
    fun `Enter mid-item carries the rest onto the new item`() {
        assertEquals("- mi\n- |lk", enter("- mi|lk"))
    }

    @Test
    fun `lines that are not list items keep the plain newline`() {
        assertNull(enter("hello|"))
        assertNull(enter("-milk|"))
        assertNull(enter("**bold**|"))
        assertNull(enter("---|"))
        assertNull(enter("-|"))
        assertNull(enter("1.5 kg|"))
        assertNull(enter("- a\nplain|"))
    }

    @Test
    fun `a single typed newline is recognised, with an IME commit riding along`() {
        assertEquals(6, typedNewlineAt("- milk", "- milk\n", 7, 7))
        assertEquals(3, typedNewlineAt("- abc", "- a\nbc", 4, 4))
        // "mil" committed as "milk" in the same batch as the Enter.
        assertEquals(6, typedNewlineAt("- mil", "- milk\n", 7, 7))
        // A newline typed beside another: the shared newline does not hide the edit.
        assertEquals(4, typedNewlineAt("- a\n\nb", "- a\n\n\nb", 5, 5))
    }

    @Test
    fun `anything other than a typed newline is not`() {
        assertNull(typedNewlineAt("- mil", "- milk", 6, 6)) // a letter
        assertNull(typedNewlineAt("", "- a\n- b\n", 8, 8)) // a pasted block
        assertNull(typedNewlineAt("- milk", "- milk\n", 0, 7)) // a selection, not a caret
        assertNull(typedNewlineAt("- milk\n\n", "- milk\n", 7, 7)) // a deletion
    }
}
