package com.jarvis.app.data.chat

import com.jarvis.app.data.model.BlockSerializer
import com.jarvis.app.data.model.ConfirmationBlock
import com.jarvis.app.data.model.ConfirmationPayload
import com.jarvis.app.data.model.FormBlock
import com.jarvis.app.data.model.FormPayload
import com.jarvis.app.data.model.FormRow
import com.jarvis.app.data.model.NumberFormField
import com.jarvis.app.data.model.TextFormField
import com.jarvis.app.data.model.UnknownBlock
import com.jarvis.app.data.model.protocolJson
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The decode this app's leniency actually rests on. `blocks` was deliberately left undeclared
 * on [MessageDto]: an undeclared field is skipped as a subtree (`ignoreUnknownKeys`), so
 * nothing about its shape could ever reach a typed field to break on. Declaring it means a
 * malformed block *can* reach a typed field — this file is what pins that it still cannot
 * break the decode.
 *
 * A pure-JVM test, same as [MessageDtoTest] — a `kotlinx.serialization` question, not a
 * database one.
 */
class BlockDecodeTest {

    private fun decode(json: String): MessageDto = protocolJson.decodeFromString(MessageDto.serializer(), json)

    @Test
    fun `a confirmation block decodes with its payload`() {
        val msg = decode(
            """
            {"id":20,"role":"assistant","text":"Delete the file?","client_msg_id":null,
             "created_at":"2026-07-11T12:00:00Z",
             "blocks":[{"kind":"confirmation","summary":"Delete the file?","state":null,
                        "payload":{"callback_id":"cb_1","title":"Careful","body":"Delete the file?",
                                   "confirm_label":"Delete","cancel_label":"Keep"}}]}
            """.trimIndent(),
        ).toMessage()

        val block = msg.blocks.single() as ConfirmationBlock
        assertEquals("Delete the file?", block.summary)
        assertEquals("cb_1", block.payload.callbackId)
        assertEquals("Careful", block.payload.title)
        assertEquals("Delete the file?", block.payload.body)
        assertEquals("Delete", block.payload.confirmLabel)
        assertEquals("Keep", block.payload.cancelLabel)
        assertEquals(null, block.state)
    }

    @Test
    fun `a confirmation with no title decodes with title null, not an empty string`() {
        val msg = decode(
            """
            {"id":26,"role":"assistant","text":"Delete the file?","client_msg_id":null,
             "created_at":"2026-07-11T12:00:00Z",
             "blocks":[{"kind":"confirmation","summary":"Delete the file?","state":null,
                        "payload":{"callback_id":"cb_3","body":"Delete the file?"}}]}
            """.trimIndent(),
        ).toMessage()

        assertEquals(null, (msg.blocks.single() as ConfirmationBlock).payload.title)
    }

    @Test
    fun `a resolved confirmation carries its state`() {
        val msg = decode(
            """
            {"id":21,"role":"assistant","text":"Delete the file?","client_msg_id":null,
             "created_at":"2026-07-11T12:00:00Z",
             "blocks":[{"kind":"confirmation","summary":"Delete the file?","state":"confirmed",
                        "payload":{"callback_id":"cb_2","body":"Delete the file?"}}]}
            """.trimIndent(),
        ).toMessage()

        assertEquals("confirmed", (msg.blocks.single() as ConfirmationBlock).state)
    }

    // ------------------------------------------------------------------ form

    @Test
    fun `a form block decodes its rows, its fields and both default types`() {
        val msg = decode(
            """
            {"id":40,"role":"assistant","text":"Got it - push day.","client_msg_id":null,
             "created_at":"2026-07-11T12:00:00Z",
             "blocks":[{"kind":"form","summary":"Push day: 4 exercises to log","state":null,
                        "payload":{"callback_id":"cb_form","title":"Push day","subtitle":"4 exercises",
                                   "submit_label":"Log workout",
                                   "rows":[{"label":"Bench press","fields":[
                                              {"field_id":"bench_reps","type":"number","unit":"reps","default":8},
                                              {"field_id":"bench_weight","type":"number","unit":"kg","default":60}]},
                                           {"label":"Core finisher","fields":[
                                              {"field_id":"core","type":"text","default":"plank 3x45s"}]}]}}]}
            """.trimIndent(),
        ).toMessage()

        val block = msg.blocks.single() as FormBlock
        assertEquals("Push day: 4 exercises to log", block.summary)
        assertEquals("cb_form", block.payload.callbackId)
        assertEquals("Push day", block.payload.title)
        assertEquals("4 exercises", block.payload.subtitle)
        assertEquals("Log workout", block.payload.submitLabel)
        assertEquals(2, block.payload.rows.size)

        // A whole number on the wire lands as a Double, because the contract types a default as a
        // float. That is a formatting question for the renderer, never a decode failure here.
        val reps = block.payload.rows[0].fields[0] as NumberFormField
        assertEquals("bench_reps", reps.fieldId)
        assertEquals("reps", reps.unit)
        assertEquals(8.0, reps.default!!, 0.0)

        val core = block.payload.rows[1].fields.single() as TextFormField
        assertEquals("core", core.fieldId)
        assertEquals(null, core.unit)
        assertEquals("plank 3x45s", core.default)
    }

    @Test
    fun `a form with no subtitle and no defaults decodes rather than failing`() {
        val msg = decode(
            """
            {"id":41,"role":"assistant","text":"Log it","client_msg_id":null,
             "created_at":"2026-07-11T12:00:00Z",
             "blocks":[{"kind":"form","summary":"Log it","state":null,
                        "payload":{"callback_id":"cb_bare","title":"Log it",
                                   "rows":[{"label":"Weight","fields":[{"field_id":"w","type":"number"}]}]}}]}
            """.trimIndent(),
        ).toMessage()

        val block = msg.blocks.single() as FormBlock
        assertEquals(null, block.payload.subtitle)
        // The default the *client* falls back to when the hub sends none — the contract's own,
        // which is what a form drawn from this payload must show on its one control.
        assertEquals("Submit", block.payload.submitLabel)
        assertEquals(null, (block.payload.rows.single().fields.single() as NumberFormField).default)
    }

    @Test
    fun `a resolved form carries the values that were submitted, nulls included`() {
        // What the hub records at the tap. Without it the only values a restored card could draw
        // are the payload's defaults — the agent's proposal, not the user's submission.
        val msg = decode(
            """
            {"id":45,"role":"assistant","text":"Logged","client_msg_id":null,
             "created_at":"2026-07-11T12:00:00Z",
             "blocks":[{"kind":"form","summary":"Push day","state":"logged",
                        "values":{"reps":8,"weight":62.5,"core":null},
                        "payload":{"callback_id":"cb_form","title":"Push day",
                                   "rows":[{"label":"Bench press","fields":[
                                              {"field_id":"reps","type":"number","unit":"reps","default":8}]}]}}]}
            """.trimIndent(),
        ).toMessage()

        val values = (msg.blocks.single() as FormBlock).values!!
        // The literal survives, so a whole number reads back whole rather than through a Double.
        assertEquals("8", values.getValue("reps").content)
        assertEquals("62.5", values.getValue("weight").content)
        // Present and null, never absent — `null` means seen and left empty, which is information.
        assertEquals(JsonNull, values.getValue("core"))
    }

    @Test
    fun `a form with no values decodes them as null, not as an empty map`() {
        // Every form before its tap, and every one stored before the hub began recording this.
        val msg = decode(
            """
            {"id":46,"role":"assistant","text":"Log it","client_msg_id":null,
             "created_at":"2026-07-11T12:00:00Z",
             "blocks":[{"kind":"form","summary":"Log it","state":null,
                        "payload":{"callback_id":"cb_bare","title":"Log it",
                                   "rows":[{"label":"Weight","fields":[{"field_id":"w","type":"number"}]}]}}]}
            """.trimIndent(),
        ).toMessage()

        assertEquals(null, (msg.blocks.single() as FormBlock).values)
    }

    @Test
    fun `a resolved form carries its state`() {
        val msg = decode(
            """
            {"id":42,"role":"assistant","text":"Logged","client_msg_id":null,
             "created_at":"2026-07-11T12:00:00Z",
             "blocks":[{"kind":"form","summary":"Push day","state":"logged",
                        "payload":{"callback_id":"cb_form","title":"Push day",
                                   "rows":[{"label":"Bench press","fields":[{"field_id":"r","type":"number"}]}]}}]}
            """.trimIndent(),
        ).toMessage()

        assertEquals("logged", (msg.blocks.single() as FormBlock).state)
    }

    @Test
    fun `a form carrying a field type this build cannot draw degrades to unknown, not to a form with a hole in it`() {
        // The leniency that matters most for this kind: a hub a release ahead may grow the type
        // vocabulary, and a `select` this build has no renderer for must take the WHOLE block down
        // to its honest chip. Drawing the form with one field silently absent would be a card that
        // lies about what it is collecting.
        val msg = decode(
            """
            {"id":43,"role":"assistant","text":"Pick one","client_msg_id":null,
             "created_at":"2026-07-11T12:00:00Z",
             "blocks":[{"kind":"form","summary":"Pick a routine","state":null,
                        "payload":{"callback_id":"cb_sel","title":"Routine",
                                   "rows":[{"label":"Split","fields":[
                                              {"field_id":"s","type":"select","options":["push","pull"]}]}]}}]}
            """.trimIndent(),
        ).toMessage()

        val block = msg.blocks.single() as UnknownBlock
        assertEquals("form", block.kind)
        assertEquals("Pick a routine", block.summary)
    }

    @Test
    fun `a form whose default disagrees with its own type degrades rather than rendering junk`() {
        val msg = decode(
            """
            {"id":44,"role":"assistant","text":"Log it","client_msg_id":null,
             "created_at":"2026-07-11T12:00:00Z",
             "blocks":[{"kind":"form","summary":"Log it","state":null,
                        "payload":{"callback_id":"cb_bad","title":"Log it",
                                   "rows":[{"label":"Weight","fields":[
                                              {"field_id":"w","type":"number","default":"sixty"}]}]}}]}
            """.trimIndent(),
        ).toMessage()

        assertTrue(msg.blocks.single() is UnknownBlock)
    }

    @Test
    fun `a kind this app does not render survives as an opaque unknown block, carrying its summary`() {
        // `card` is a real kind the hub validates and produces (fake_agent's own example) —
        // not a typo. This app simply has no renderer for it yet.
        val msg = decode(
            """
            {"id":22,"role":"assistant","text":"Your workout","client_msg_id":null,
             "created_at":"2026-07-11T12:00:00Z",
             "blocks":[{"kind":"card","summary":"Your workout: 5x5","state":null,
                        "payload":{"title":"Workout","body":"5x5"}}]}
            """.trimIndent(),
        ).toMessage()

        val block = msg.blocks.single() as UnknownBlock
        assertEquals("card", block.kind)
        assertEquals("Your workout: 5x5", block.summary)
        assertEquals("Workout", block.payload.jsonObject["title"]?.jsonPrimitive?.content)
    }

    @Test
    fun `a block that is not even a JSON object survives as unknown rather than throwing`() {
        val msg = decode(
            """{"id":23,"role":"assistant","text":"weird","client_msg_id":null,
                "created_at":"2026-07-11T12:00:00Z","blocks":["not-a-block"]}
            """.trimIndent(),
        ).toMessage()

        assertTrue(msg.blocks.single() is UnknownBlock)
    }

    @Test
    fun `a block missing kind entirely survives as unknown rather than throwing`() {
        val msg = decode(
            """{"id":24,"role":"assistant","text":"weird","client_msg_id":null,
                "created_at":"2026-07-11T12:00:00Z","blocks":[{"state":null,"payload":{}}]}
            """.trimIndent(),
        ).toMessage()

        val block = msg.blocks.single() as UnknownBlock
        assertEquals("unknown", block.kind)
    }

    @Test
    fun `a malformed confirmation that already carries a real summary and state keeps both`() {
        // A `confirmation` missing its `callback_id`/`body` still fails to decode as one — but
        // it may already carry a real `summary` and be resolved, and dropping either would tell
        // a lie: a blank chip for a block that has real words, or a resolved block rendered as
        // if it were still live (`state is not None` as the staleness test).
        val msg = decode(
            """{"id":25,"role":"assistant","text":"weird","client_msg_id":null,
                "created_at":"2026-07-11T12:00:00Z",
                "blocks":[{"kind":"confirmation","summary":"Delete the file?","state":"confirmed","payload":{}}]}
            """.trimIndent(),
        ).toMessage()

        val block = msg.blocks.single() as UnknownBlock
        assertEquals("confirmation", block.kind)
        assertEquals("Delete the file?", block.summary)
        assertEquals("confirmed", block.state)
    }

    @Test
    fun `a malformed block does not sink the rest of a page of messages`() {
        // The risk this file exists to close: both routes into the client decode a `blocks`
        // array through this same serializer, and a history page decodes every item in one
        // call with no per-item catch above it (`JsonHttp.send`) — so one bad element here
        // must not turn into a whole-page failure. `cb_missing` has no `callback_id`, which a
        // real hub would refuse at the door, but this app must survive it regardless.
        val page = """
            [
              {"id":30,"role":"assistant","text":"first","client_msg_id":null,
               "created_at":"2026-07-11T12:00:00Z",
               "blocks":[{"kind":"confirmation","summary":"Delete the file?","state":null,
                          "payload":{"callback_id":"cb_ok","body":"Delete the file?"}}]},
              {"id":31,"role":"assistant","text":"second","client_msg_id":null,
               "created_at":"2026-07-11T12:00:00Z",
               "blocks":[{"kind":"confirmation","state":null,"payload":{}}]}
            ]
        """.trimIndent()

        val messages = protocolJson.decodeFromString(ListSerializer(MessageDto.serializer()), page).map { it.toMessage() }

        assertEquals(2, messages.size)
        assertEquals("cb_ok", (messages[0].blocks.single() as ConfirmationBlock).payload.callbackId)
        assertEquals("second", messages[1].text)
        assertTrue(messages[1].blocks.single() is UnknownBlock)
    }

    @Test
    fun `a message this app does not render leaves the rest of the message intact`() {
        val msg = decode(
            """
            {"id":32,"role":"assistant","text":"Your workout","client_msg_id":null,
             "created_at":"2026-07-11T12:00:00Z",
             "blocks":[{"kind":"card","summary":"Your workout","state":null,"payload":{"title":"Workout"}}]}
            """.trimIndent(),
        ).toMessage()

        assertEquals("Your workout", msg.text)
    }

    // ------------------------------------------------------------------ re-encoding

    @Test
    fun `a confirmation block round-trips through re-encoding unchanged`() {
        val original = ConfirmationBlock(
            ConfirmationPayload("cb_1", body = "Delete the file?", title = "Careful", confirmLabel = "Yes", cancelLabel = "No"),
            summary = "Delete the file?",
            state = "confirmed",
        )

        val json = protocolJson.encodeToString(BlockSerializer, original)
        val decoded = protocolJson.decodeFromString(BlockSerializer, json)

        assertEquals(original, decoded)
    }

    @Test
    fun `a form block round-trips through re-encoding unchanged`() {
        // The cache stores a block by re-encoding it, so the field union's own discriminator has
        // to survive the trip: lose it and every field comes back undecodable, taking the whole
        // form down to an opaque unknown on the next read from disk.
        val original = FormBlock(
            payload = FormPayload(
                callbackId = "cb_form",
                title = "Push day",
                subtitle = "4 exercises",
                submitLabel = "Log workout",
                rows = listOf(
                    FormRow(
                        "Bench press",
                        listOf(
                            NumberFormField("bench_reps", unit = "reps", default = 8.0),
                            NumberFormField("bench_weight", unit = "kg", default = 60.0),
                        ),
                    ),
                    FormRow("Core finisher", listOf(TextFormField("core", default = "plank 3x45s"))),
                ),
            ),
            summary = "Push day: 4 exercises to log",
            state = "logged",
        )

        val json = protocolJson.encodeToString(BlockSerializer, original)
        val decoded = protocolJson.decodeFromString(BlockSerializer, json)

        assertEquals(original, decoded)
    }

    @Test
    fun `an unknown block round-trips through re-encoding unchanged`() {
        val original = UnknownBlock(
            kind = "card",
            state = null,
            summary = "Your workout: 5x5",
            payload = buildJsonObject { put("title", JsonPrimitive("Workout")) },
        )

        val json = protocolJson.encodeToString(BlockSerializer, original)
        val decoded = protocolJson.decodeFromString(BlockSerializer, json)

        assertEquals(original, decoded)
    }
}
