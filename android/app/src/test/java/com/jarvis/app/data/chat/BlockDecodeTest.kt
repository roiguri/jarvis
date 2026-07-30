package com.jarvis.app.data.chat

import com.jarvis.app.data.model.BlockSerializer
import com.jarvis.app.data.model.ConfirmationBlock
import com.jarvis.app.data.model.ConfirmationPayload
import com.jarvis.app.data.model.UnknownBlock
import com.jarvis.app.data.model.protocolJson
import kotlinx.serialization.builtins.ListSerializer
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
             "blocks":[{"kind":"confirmation","state":null,
                        "payload":{"callback_id":"cb_1","confirm_label":"Delete","cancel_label":"Keep"}}]}
            """.trimIndent(),
        ).toMessage()

        val block = msg.blocks.single() as ConfirmationBlock
        assertEquals("cb_1", block.payload.callbackId)
        assertEquals("Delete", block.payload.confirmLabel)
        assertEquals("Keep", block.payload.cancelLabel)
        assertEquals(null, block.state)
    }

    @Test
    fun `a resolved confirmation carries its state`() {
        val msg = decode(
            """
            {"id":21,"role":"assistant","text":"Delete the file?","client_msg_id":null,
             "created_at":"2026-07-11T12:00:00Z",
             "blocks":[{"kind":"confirmation","state":"confirmed","payload":{"callback_id":"cb_2"}}]}
            """.trimIndent(),
        ).toMessage()

        assertEquals("confirmed", (msg.blocks.single() as ConfirmationBlock).state)
    }

    @Test
    fun `a kind this app does not render survives as an opaque unknown block`() {
        // `card` is a real kind the hub validates and produces (fake_agent's own example) —
        // not a typo. This app simply has no renderer for it yet.
        val msg = decode(
            """
            {"id":22,"role":"assistant","text":"Your workout","client_msg_id":null,
             "created_at":"2026-07-11T12:00:00Z",
             "blocks":[{"kind":"card","state":null,"payload":{"title":"Workout","body":"5x5"}}]}
            """.trimIndent(),
        ).toMessage()

        val block = msg.blocks.single() as UnknownBlock
        assertEquals("card", block.kind)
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
    fun `a malformed confirmation that already carries a real state keeps that state`() {
        // A `confirmation` missing its `callback_id` still fails to decode as one — but it may
        // already be resolved, and reporting that as `null` would tell the one lie the base
        // envelope's staleness test (`state is not None`) can never afford: a resolved block
        // rendered as if it were still live.
        val msg = decode(
            """{"id":25,"role":"assistant","text":"weird","client_msg_id":null,
                "created_at":"2026-07-11T12:00:00Z",
                "blocks":[{"kind":"confirmation","state":"confirmed","payload":{}}]}
            """.trimIndent(),
        ).toMessage()

        val block = msg.blocks.single() as UnknownBlock
        assertEquals("confirmation", block.kind)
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
               "blocks":[{"kind":"confirmation","state":null,"payload":{"callback_id":"cb_ok"}}]},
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
             "blocks":[{"kind":"card","state":null,"payload":{"title":"Workout"}}]}
            """.trimIndent(),
        ).toMessage()

        assertEquals("Your workout", msg.text)
    }

    // ------------------------------------------------------------------ re-encoding

    @Test
    fun `a confirmation block round-trips through re-encoding unchanged`() {
        val original = ConfirmationBlock(ConfirmationPayload("cb_1", "Yes", "No"), state = "confirmed")

        val json = protocolJson.encodeToString(BlockSerializer, original)
        val decoded = protocolJson.decodeFromString(BlockSerializer, json)

        assertEquals(original, decoded)
    }

    @Test
    fun `an unknown block round-trips through re-encoding unchanged`() {
        val original = UnknownBlock(
            kind = "card",
            state = null,
            payload = buildJsonObject { put("title", JsonPrimitive("Workout")) },
        )

        val json = protocolJson.encodeToString(BlockSerializer, original)
        val decoded = protocolJson.decodeFromString(BlockSerializer, json)

        assertEquals(original, decoded)
    }
}
