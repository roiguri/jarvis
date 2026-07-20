package com.jarvis.app.data.chat

import com.jarvis.app.data.model.protocolJson
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The decode of `GET /v1/commands`'s body — a bare JSON array, unlike [HistoryApi]'s
 * enveloped page. A pure-JVM test over the wire shape, not a fake: what matters is that
 * the declared fields survive the round trip and nothing else does.
 */
class CommandsApiTest {

    private fun decode(json: String): List<CommandDto> =
        protocolJson.decodeFromString(ListSerializer(CommandDto.serializer()), json)

    @Test
    fun `each entry decodes to exactly name and description`() {
        val commands = decode(
            """[{"name":"card","description":"Show a card"},{"name":"confirm","description":"Ask yes or no"}]""",
        )

        assertEquals(
            listOf(CommandDto("card", "Show a card"), CommandDto("confirm", "Ask yes or no")),
            commands,
        )
    }

    @Test
    fun `an empty declared list decodes to an empty list, not an error`() {
        assertEquals(emptyList<CommandDto>(), decode("[]"))
    }

    @Test
    fun `a field this app does not read does not sink the decode`() {
        // The contract forbids extra fields server-side, but the client's protocolJson is
        // lenient by construction (ignoreUnknownKeys) — a future field must not be a crash.
        val commands = decode("""[{"name":"card","description":"Show a card","icon":"card.png"}]""")

        assertEquals(listOf(CommandDto("card", "Show a card")), commands)
    }
}
