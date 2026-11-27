package com.jarvis.app.ui.chat.blocks

import com.jarvis.app.data.model.FormRow
import com.jarvis.app.data.model.NumberFormField
import com.jarvis.app.data.model.TextFormField
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.runtime.snapshots.SnapshotStateMap
import com.jarvis.app.data.model.protocolJson
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Everything a form's card decides that is not a pixel. There is no Compose test harness in this
 * repo, so the composable itself is verified on glass and the pure functions are what can be
 * pinned here: the seven render states read as four card shapes, the subtitle, the row collapse,
 * the number filter, and what a submit actually puts on the wire.
 *
 * The design's own strings are the assertions — `4 exercises · tap a field to log`,
 * `Sent … - waiting for Jarvis`, `Expired - nothing logged` are quoted from the
 * *"Lifecycle — log-a-set block"* mock, never invented, so a render that stops matching it fails
 * here rather than only on a phone. **The row collapse is the one deliberate departure**, and it
 * has its own test saying so.
 */
class FormRenderStateTest {

    private fun number(id: String, unit: String?, default: Double?) =
        NumberFormField(fieldId = id, unit = unit, default = default)

    // ---- seven render states, four card shapes ----

    @Test
    fun `the two states a form actually reaches map to their own phases`() {
        assertEquals(FormPhase.LOGGED, formPhase(BlockRenderState.Resolved("logged")))
        assertEquals(FormPhase.EXPIRED, formPhase(BlockRenderState.Resolved("expired")))
    }

    @Test
    fun `a state this build cannot name understates rather than claiming a record exists`() {
        // The pinned trade-off, not an accident: a hub a release ahead could send a fourth value,
        // and the safe lie is the one that does NOT assert a workout was written down.
        assertEquals(FormPhase.EXPIRED, formPhase(BlockRenderState.Resolved("amended")))
        assertEquals(FormPhase.EXPIRED, formPhase(BlockRenderState.Resolved("cancelled")))
    }

    @Test
    fun `live and both pre-resolution failures are one shape - editable, with a live control`() {
        // Nothing was accepted in any of the three, so the card must stay usable. A failure that
        // collapsed the rows would strand the user's own typing behind a card that had given up.
        assertEquals(FormPhase.OPEN, formPhase(BlockRenderState.Live))
        assertEquals(FormPhase.OPEN, formPhase(BlockRenderState.Failed))
        assertEquals(FormPhase.OPEN, formPhase(BlockRenderState.OfflineRefused))
    }

    @Test
    fun `commit, awaiting and timeout are one shape - collapsed, with no control`() {
        // The submit is gone rather than dimmed in all three, which is what makes a second submit
        // impossible rather than merely discouraged.
        assertEquals(FormPhase.SENT, formPhase(BlockRenderState.Committed("submit")))
        assertEquals(FormPhase.SENT, formPhase(BlockRenderState.Awaiting("submit")))
        assertEquals(FormPhase.SENT, formPhase(BlockRenderState.TimedOut))
    }

    // ---- the subtitle: the agent's noun, the renderer's state ----

    @Test
    fun `an open form appends the invitation to the agent's own noun`() {
        assertEquals("4 exercises · tap a field to log", formSubtitle("4 exercises", FormPhase.OPEN))
    }

    @Test
    fun `a submitted form says sent while it waits`() {
        assertEquals("4 exercises · sent", formSubtitle("4 exercises", FormPhase.SENT))
    }

    @Test
    fun `a logged form appends nothing at all`() {
        // The footer beside it already says `logged`; a second word for it would be a duplicate,
        // which is why this is the one state with no phrase of its own.
        assertEquals("4 exercises", formSubtitle("4 exercises", FormPhase.LOGGED))
    }

    @Test
    fun `an expired form says nothing was logged`() {
        assertEquals("4 exercises · not logged", formSubtitle("4 exercises", FormPhase.EXPIRED))
    }

    @Test
    fun `a form with no subtitle gets the state phrase alone, never a dangling separator`() {
        assertEquals("tap a field to log", formSubtitle(null, FormPhase.OPEN))
        assertEquals("not logged", formSubtitle(null, FormPhase.EXPIRED))
        assertEquals("tap a field to log", formSubtitle("   ", FormPhase.OPEN))
    }

    @Test
    fun `a logged form with no subtitle draws no line at all`() {
        assertEquals(null, formSubtitle(null, FormPhase.LOGGED))
    }

    // ---- the row collapse ----

    @Test
    fun `two boxes collapse with every unit kept, joined by a separator that claims nothing`() {
        // Not `8 × 60 kg`, which is what the mock draws: an operator asserts a relationship that
        // holds for reps and kilos and not for a systolic and a diastolic, and nothing in the
        // payload tells a renderer which it has. Dropping `reps` would also discard exactly what
        // the hub's mandatory-unit-per-multi-field-row rule exists to preserve.
        val row = FormRow(
            label = "Bench press",
            fields = listOf(number("reps", "reps", 8.0), number("weight", "kg", 60.0)),
        )

        assertEquals("8 reps · 60 kg", formRowValue(row, mapOf("reps" to "8", "weight" to "60")))
    }

    @Test
    fun `a row from a domain that has no operator reads correctly, which is the point`() {
        val row = FormRow(
            label = "Blood pressure",
            fields = listOf(number("sys", "sys", 120.0), number("dia", "dia", 80.0)),
        )

        assertEquals("120 sys · 80 dia", formRowValue(row, mapOf("sys" to "120", "dia" to "80")))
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
    fun `an emptied box drops out, taking its own unit with it`() {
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

    // ---- what the submit actually puts on the wire ----

    private val workout = listOf(
        FormRow("Bench press", listOf(number("bench_reps", "reps", 8.0), number("bench_weight", "kg", 60.0))),
        FormRow("Cable fly", listOf(number("fly_weight", "kg", 22.5))),
        FormRow("Core finisher", listOf(TextFormField("core", default = "plank 3x45s"))),
    )

    @Test
    fun `the submit names every declared field, in the order the form declared them`() {
        val values = formValues(workout, mapOf("bench_reps" to "8", "bench_weight" to "62.5", "fly_weight" to "22.5", "core" to "plank 3x45s"))

        assertEquals(listOf("bench_reps", "bench_weight", "fly_weight", "core"), values.keys.toList())
    }

    @Test
    fun `a whole number goes on the wire whole, and a fraction keeps its point`() {
        // The hub promises the agent that `8` arrives as `8` and not `8.0`. That only holds if the
        // literal is built here — a Double handed to a serialiser always re-encodes with the point.
        val values = formValues(workout, mapOf("bench_reps" to "8", "bench_weight" to "62.5", "fly_weight" to "22.5", "core" to "x"))

        assertEquals("8", values.getValue("bench_reps").toString())
        assertEquals("62.5", values.getValue("bench_weight").toString())
    }

    @Test
    fun `an empty box submits null rather than dropping out`() {
        // The opposite of what the row collapse does with an empty box, and deliberately so: on
        // screen an empty box has nothing to show, but on the wire `null` means *seen and left
        // empty*, and a missing key would be ambiguous between that and something lost in transit.
        // The hub refuses a partial body for exactly this reason.
        val values = formValues(workout, mapOf("bench_reps" to "8", "bench_weight" to "", "core" to "x"))

        assertEquals(4, values.size)
        assertEquals(JsonNull, values.getValue("bench_weight"))
        assertEquals(JsonNull, values.getValue("fly_weight"))
    }

    @Test
    fun `a box holding a keystroke that is not yet a number submits null`() {
        // `-` and `.` pass the filter because they are legal things to be typing THROUGH. Neither
        // is a value, so neither is submitted as one.
        val values = formValues(workout, mapOf("bench_reps" to "-", "bench_weight" to ".", "fly_weight" to "22.5", "core" to "x"))

        assertEquals(JsonNull, values.getValue("bench_reps"))
        assertEquals(JsonNull, values.getValue("bench_weight"))
    }

    @Test
    fun `a text box submits its own string, untouched but trimmed`() {
        val values = formValues(workout, mapOf("bench_reps" to "8", "bench_weight" to "60", "fly_weight" to "22.5", "core" to "  plank 3x45s  "))

        assertEquals("plank 3x45s", values.getValue("core").jsonPrimitive.content)
    }

    @Test
    fun `the nulls survive encoding, which is the whole reason this is a JsonObject`() {
        // `protocolJson` sets explicitNulls = false. A map of nullable values would lose exactly
        // the keys the hub requires, turning a legal submission into a 422 — this pins that the
        // JsonObject route does not.
        val values = formValues(workout, mapOf("bench_reps" to "8", "bench_weight" to "60", "fly_weight" to "", "core" to ""))

        val encoded = protocolJson.encodeToString(JsonObject.serializer(), values)

        assertEquals("""{"bench_reps":8,"bench_weight":60,"fly_weight":null,"core":null}""", encoded)
    }

    // ---- what the hub recorded, read back ----

    @Test
    fun `recorded values read back as the text their boxes held`() {
        val recorded = mapOf(
            "bench_reps" to JsonPrimitive(8),
            "bench_weight" to JsonPrimitive(62.5),
            "core" to JsonPrimitive("plank 3x45s"),
        )

        assertEquals(
            mapOf("bench_reps" to "8", "bench_weight" to "62.5", "core" to "plank 3x45s"),
            formSubmittedTexts(recorded),
        )
    }

    @Test
    fun `a recorded null reads back empty, not as the word null`() {
        // It was a box seen and left blank, so it must collapse out of a row exactly as an
        // untouched one does — never render the four letters of its own JSON.
        val texts = formSubmittedTexts(mapOf("core" to JsonNull))!!

        assertEquals("", texts.getValue("core"))
        assertEquals("—", formRowValue(FormRow("Core finisher", listOf(TextFormField("core"))), texts))
    }

    @Test
    fun `a block with nothing recorded reads back null, so the card falls through to its draft`() {
        assertEquals(null, formSubmittedTexts(null))
    }

    @Test
    fun `a recorded row collapses to what was submitted, not to what was proposed`() {
        // The whole point of storing it: the payload still says 60, the submission said 62.5.
        val row = FormRow(
            label = "Bench press",
            fields = listOf(number("reps", "reps", 8.0), number("weight", "kg", 60.0)),
        )
        val texts = formSubmittedTexts(
            mapOf("reps" to JsonPrimitive(8), "weight" to JsonPrimitive(62.5)),
        )!!

        assertEquals("8 reps · 62.5 kg", formRowValue(row, texts))
    }

    // ---- the draft, written into saved instance state ----

    private fun saveDraft(draft: SnapshotStateMap<String, String>): List<String>? =
        with(FORM_DRAFT_SAVER) { SaverScope { true }.save(draft) }

    @Test
    fun `a half-filled form round-trips through saved instance state`() {
        // What makes K0's "persisted · survives restart" true — and, because the chat list is
        // keyed, what also survives the row scrolling out of view, which is the case that
        // actually happens.
        val draft = mutableStateMapOf("bench_reps" to "8", "bench_weight" to "62.5", "core" to "")

        val restored = FORM_DRAFT_SAVER.restore(saveDraft(draft)!!)

        assertEquals(mapOf("bench_reps" to "8", "bench_weight" to "62.5", "core" to ""), restored)
    }

    @Test
    fun `an emptied box survives as empty, not as an absent key`() {
        // A box the user deliberately cleared is a state they chose. Restoring it as absent would
        // refill it from the agent's default and quietly undo the clearing.
        val restored = FORM_DRAFT_SAVER.restore(saveDraft(mutableStateMapOf("weight" to ""))!!)!!

        assertTrue("weight" in restored)
        assertEquals("", restored.getValue("weight"))
    }

    @Test
    fun `an untouched form round-trips as an empty draft rather than as nothing`() {
        val restored = FORM_DRAFT_SAVER.restore(saveDraft(mutableStateMapOf())!!)

        assertEquals(emptyMap<String, String>(), restored)
    }

    @Test
    fun `text a bundle has no trouble with, including unicode, comes back unchanged`() {
        val draft = mutableStateMapOf("core" to "plank 3×45s", "note" to "run · 5k")

        val restored = FORM_DRAFT_SAVER.restore(saveDraft(draft)!!)!!

        assertEquals("plank 3×45s", restored.getValue("core"))
        assertEquals("run · 5k", restored.getValue("note"))
    }

    @Test
    fun `a malformed saved list restores as null rather than inventing a draft`() {
        // `null` means *could not restore*, which sends the card back to the agent's defaults —
        // where it starts from anyway. Pairing off whatever survived would invent a draft nobody
        // typed and show it as their own.
        assertEquals(null, FORM_DRAFT_SAVER.restore(listOf("bench_reps", "8", "orphan")))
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

    // ---- a row's label and boxes: one line or two ----

    @Test
    fun `a row stays on one line only while the label fits at its natural width`() {
        assertTrue(formRowFitsOneLine(labelWidth = 100, gap = 8, trailingWidth = 192, available = 300))
        assertFalse(formRowFitsOneLine(labelWidth = 101, gap = 8, trailingWidth = 192, available = 300))
    }

    @Test
    fun `boxes as wide as the card always wrap, even beside a one-letter label`() {
        assertFalse(formRowFitsOneLine(labelWidth = 1, gap = 8, trailingWidth = 300, available = 300))
    }
}
