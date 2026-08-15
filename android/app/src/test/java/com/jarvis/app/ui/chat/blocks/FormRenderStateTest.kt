package com.jarvis.app.ui.chat.blocks

import com.jarvis.app.data.model.FormRow
import com.jarvis.app.data.model.NumberFormField
import com.jarvis.app.data.model.TextFormField
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Everything a form's card decides that is not a pixel. There is no Compose test harness in this
 * repo, so the composable itself is verified on glass and these four pure functions — the outcome
 * vocabulary, the subtitle, the row collapse and the number filter — are what can be pinned here.
 *
 * The design's own strings are the assertions: `8 × 60 kg`, `4 exercises · tap a field to log` and
 * `Expired - nothing logged` are quoted from the *"Lifecycle — log-a-set block"* mock, never
 * invented, so a render that stops matching it fails here rather than only on a phone.
 */
class FormRenderStateTest {

    private fun number(id: String, unit: String?, default: Double?) =
        NumberFormField(fieldId = id, unit = unit, default = default)

    // ---- the vocabulary this kind owns ----

    @Test
    fun `the two states a form actually reaches map to their own outcomes`() {
        assertEquals(FormOutcome.LOGGED, formOutcomeFor("logged"))
        assertEquals(FormOutcome.EXPIRED, formOutcomeFor("expired"))
    }

    @Test
    fun `a state this build cannot name understates rather than claiming a record exists`() {
        // The pinned trade-off, not an accident: a hub a release ahead could send a fourth value,
        // and the safe lie is the one that does NOT assert a workout was written down.
        assertEquals(FormOutcome.EXPIRED, formOutcomeFor("amended"))
        assertEquals(FormOutcome.EXPIRED, formOutcomeFor("cancelled"))
    }

    // ---- the subtitle: the agent's noun, the renderer's state ----

    @Test
    fun `an open form appends the invitation to the agent's own noun`() {
        assertEquals("4 exercises · tap a field to log", formSubtitle("4 exercises", null))
    }

    @Test
    fun `a logged form appends nothing at all`() {
        // The footer beside it already says `logged`; a second word for it would be a duplicate,
        // which is why this is the one state with no phrase of its own.
        assertEquals("4 exercises", formSubtitle("4 exercises", FormOutcome.LOGGED))
    }

    @Test
    fun `an expired form says nothing was logged`() {
        assertEquals("4 exercises · not logged", formSubtitle("4 exercises", FormOutcome.EXPIRED))
    }

    @Test
    fun `a form with no subtitle gets the state phrase alone, never a dangling separator`() {
        assertEquals("tap a field to log", formSubtitle(null, null))
        assertEquals("not logged", formSubtitle(null, FormOutcome.EXPIRED))
        assertEquals("tap a field to log", formSubtitle("   ", null))
    }

    @Test
    fun `a logged form with no subtitle draws no line at all`() {
        assertEquals(null, formSubtitle(null, FormOutcome.LOGGED))
    }

    // ---- the row collapse ----

    @Test
    fun `two boxes collapse to the design's own line, keeping only the trailing unit`() {
        val row = FormRow(
            label = "Bench press",
            fields = listOf(number("reps", "reps", 8.0), number("weight", "kg", 60.0)),
        )

        assertEquals("8 × 60 kg", formRowValue(row, mapOf("reps" to "8", "weight" to "60")))
    }

    @Test
    fun `a single box keeps its unit`() {
        val row = FormRow("Cable fly", listOf(number("weight", "kg", 22.5)))

        assertEquals("22.5 kg", formRowValue(row, mapOf("weight" to "22.5")))
    }

    @Test
    fun `a text box with no unit collapses to exactly what it holds`() {
        val row = FormRow("Core finisher", listOf(TextFormField("core", default = "plank 3x45s")))

        assertEquals("plank 3x45s", formRowValue(row, mapOf("core" to "plank 3x45s")))
    }

    @Test
    fun `an emptied box drops out, and the unit follows the last one still filled`() {
        // Not `8 kg`: a unit belonging to a box with nothing in it would name a value that was
        // never entered.
        val row = FormRow(
            label = "Bench press",
            fields = listOf(number("reps", "reps", 8.0), number("weight", "kg", 60.0)),
        )

        assertEquals("8 reps", formRowValue(row, mapOf("reps" to "8", "weight" to "")))
    }

    @Test
    fun `a row with every box empty shows a dash rather than a blank`() {
        val row = FormRow("Bench press", listOf(number("reps", "reps", null)))

        assertEquals("—", formRowValue(row, mapOf("reps" to "")))
        assertEquals("—", formRowValue(row, emptyMap()))
    }

    // ---- the number box's own text ----

    @Test
    fun `a whole number default loses the decimal point the wire type gave it`() {
        // `60` arrives as 60.0 because the contract types a default as a float. A box reading
        // `60.0 kg` would be the renderer inventing precision the agent never claimed.
        assertEquals("60", formatFormNumber(60.0))
        assertEquals("8", formatFormNumber(8.0))
    }

    @Test
    fun `a fractional default keeps every digit`() {
        assertEquals("22.5", formatFormNumber(22.5))
        assertEquals("42.5", formatFormNumber(42.5))
    }

    @Test
    fun `a field with no default opens empty rather than holding a zero`() {
        assertEquals("", formFieldText(number("reps", "reps", null)))
        assertEquals("", formFieldText(TextFormField("core")))
    }

    @Test
    fun `a field opens holding its prepopulation`() {
        assertEquals("60", formFieldText(number("weight", "kg", 60.0)))
        assertEquals("plank 3x45s", formFieldText(TextFormField("core", default = "plank 3x45s")))
    }

    // ---- the filter that makes a field-level error state unnecessary ----

    @Test
    fun `a number box accepts every keystroke on the way to a number`() {
        // Each of these is a legal state to be typing THROUGH, not a finished value — refusing
        // them would make the box impossible to type into rather than merely strict.
        assertTrue(acceptsFormNumberInput(""))
        assertTrue(acceptsFormNumberInput("-"))
        assertTrue(acceptsFormNumberInput("4"))
        assertTrue(acceptsFormNumberInput("42."))
        assertTrue(acceptsFormNumberInput("42.5"))
        assertTrue(acceptsFormNumberInput("-1.5"))
        assertTrue(acceptsFormNumberInput(".5"))
    }

    @Test
    fun `a number box refuses a keystroke that could never become a number`() {
        assertFalse(acceptsFormNumberInput("60kg"))
        assertFalse(acceptsFormNumberInput("1.2.3"))
        assertFalse(acceptsFormNumberInput("sixty"))
        assertFalse(acceptsFormNumberInput("1-2"))
        assertFalse(acceptsFormNumberInput(" 60"))
    }
}
