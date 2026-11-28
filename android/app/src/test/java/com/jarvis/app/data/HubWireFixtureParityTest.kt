package com.jarvis.app.data

import com.jarvis.app.BuildConfig
import com.jarvis.app.data.apps.AppsApiImpl
import com.jarvis.app.data.chat.CommandsApiImpl
import com.jarvis.app.data.chat.HistoryApiImpl
import com.jarvis.app.data.chat.MessageDto
import com.jarvis.app.data.chat.toMessage
import com.jarvis.app.data.connect.ConnectResult
import com.jarvis.app.data.connect.HealthApiImpl
import com.jarvis.app.data.model.ConfirmationBlock
import com.jarvis.app.data.model.FormBlock
import com.jarvis.app.data.model.Role
import com.jarvis.app.data.model.UnknownBlock
import com.jarvis.app.data.model.protocolJson
import com.jarvis.app.data.network.Connectivity
import com.jarvis.app.data.network.JsonHttp
import com.jarvis.app.data.network.NetworkOutcome
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * Hub -> Android wire-contract parity tests.
 *
 * Loads real Hub-emitted JSON payloads committed under `docs/contracts/fixtures/`
 * (generated and drift-checked by `hub/scripts/export_wire_fixtures.py --check`)
 * and feeds them through the real Android HTTP clients and Kotlinx Serialization
 * DTOs. Any breaking change in Hub response shapes or SSE envelopes fails here
 * in under a second without needing an emulator or live Hub.
 */
class HubWireFixtureParityTest {

    private lateinit var server: MockWebServer
    private lateinit var http: JsonHttp
    private lateinit var fixturesDir: File

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        http = JsonHttp(
            client = OkHttpClient(),
            connectivity = Connectivity { true },
            json = protocolJson,
        )
        fixturesDir = locateFixturesDir()
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun locateFixturesDir(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").canonicalFile
        while (dir != null) {
            val candidate = File(dir, "docs/contracts/fixtures")
            if (candidate.isDirectory) return candidate
            dir = dir.parentFile
        }
        error("Could not locate docs/contracts/fixtures from ${System.getProperty("user.dir")}")
    }

    private fun fixture(name: String): String =
        File(fixturesDir, name).also {
            assertTrue("Missing fixture $name", it.isFile)
        }.readText(Charsets.UTF_8)

    private fun baseUrl(): String = server.url("/").toString().trimEnd('/')

    @Test
    fun `health fixture decodes through HealthApiImpl and matches BuildConfig CONTRACT_VERSION`() = runTest {
        server.enqueue(MockResponse(code = 200, body = fixture("health.json")))

        val result = HealthApiImpl(http).check(baseUrl())

        assertTrue("Expected ConnectResult.Ok, got $result", result is ConnectResult.Ok)
        val ok = result as ConnectResult.Ok
        assertEquals(BuildConfig.CONTRACT_VERSION, ok.health.contractVersion)
        assertTrue(ok.health.historyEpoch.isNotBlank())
    }

    @Test
    fun `commands fixture decodes through CommandsApiImpl`() = runTest {
        server.enqueue(MockResponse(code = 200, body = fixture("commands.json")))

        val outcome = CommandsApiImpl(http).list(baseUrl(), "tok")

        assertTrue("Expected Success, got $outcome", outcome is NetworkOutcome.Success)
        val commands = (outcome as NetworkOutcome.Success).body
        assertEquals(listOf("help", "clear"), commands.map { it.name })
    }

    @Test
    fun `apps fixture decodes through AppsApiImpl with entries and params`() = runTest {
        server.enqueue(MockResponse(code = 200, body = fixture("apps.json")))

        val outcome = AppsApiImpl(http).list(baseUrl(), "tok")

        assertTrue("Expected Success, got $outcome", outcome is NetworkOutcome.Success)
        val apps = (outcome as NetworkOutcome.Success).body
        assertEquals(1, apps.size)
        assertEquals("memory", apps.single().ns)
        assertEquals(listOf("list", "read"), apps.single().entries.map { it.id })
        assertEquals(listOf("path"), apps.single().entries.first().params)
    }

    @Test
    fun `history page fixture decodes attachments, blocks, delivered_at, and reply quotes`() = runTest {
        server.enqueue(MockResponse(code = 200, body = fixture("history_page.json")))

        val outcome = HistoryApiImpl(http).page(baseUrl(), "tok")

        assertTrue("Expected Success, got $outcome", outcome is NetworkOutcome.Success)
        val page = (outcome as NetworkOutcome.Success).body
        assertEquals(5, page.messages.size)

        // 1. User message with delivered_at + image attachment metadata
        val userWithAttachment = page.messages[0]
        assertEquals(Role.USER, userWithAttachment.role)
        assertNotNull(userWithAttachment.deliveredAt)
        assertEquals(1, userWithAttachment.attachments.size)
        val att = userWithAttachment.attachments.single()
        assertEquals("image", att.kind)
        assertEquals(320, att.width)
        assertEquals(240, att.height)

        // 2. Assistant card block (client decodes non-confirmation/form kinds leniently as UnknownBlock)
        val cardMsg = page.messages[1]
        assertEquals(Role.ASSISTANT, cardMsg.role)
        val cardBlock = cardMsg.blocks.single() as UnknownBlock
        assertEquals("card", cardBlock.kind)
        assertEquals("Tokyo Trip — Nov 28 - Dec 4", cardBlock.summary)

        // 3. Assistant confirmation block (resolved to confirmed)
        val confirmMsg = page.messages[2]
        val confirmBlock = confirmMsg.blocks.single() as ConfirmationBlock
        assertEquals("confirmed", confirmBlock.state)
        assertEquals("cb-fixture-1", confirmBlock.payload.callbackId)

        // 4. Assistant form block
        val formMsg = page.messages[3]
        val formBlock = formMsg.blocks.single() as FormBlock
        assertEquals("form-fixture-1", formBlock.payload.callbackId)
        assertEquals("Push day", formBlock.payload.title)

        // 5. User reply quoting the card message
        val replyMsg = page.messages[4]
        val replyTo = replyMsg.replyTo
        assertNotNull(replyTo)
        assertEquals(cardMsg.id, replyTo!!.id)
        assertEquals("assistant", replyTo.role)
        assertEquals("Summary ready.", replyTo.excerpt)
    }

    @Test
    fun `error envelope fixture decodes through JsonHttp HttpFailure`() = runTest {
        server.enqueue(MockResponse(code = 422, body = fixture("error_envelope.json")))

        val outcome = CommandsApiImpl(http).list(baseUrl(), "tok")

        assertTrue("Expected HttpFailure, got $outcome", outcome is NetworkOutcome.HttpFailure)
        val failure = outcome as NetworkOutcome.HttpFailure
        assertEquals(422, failure.status)
        assertNotNull(failure.error)
        assertEquals("validation_error", failure.error!!.code)
    }

    @Test
    fun `sse events fixture decodes all persistent message_created and message_updated payloads`() {
        val events = protocolJson.parseToJsonElement(fixture("sse_events.json")) as JsonArray
        assertTrue(events.isNotEmpty())

        var createdCount = 0
        var updatedCount = 0
        var thinkingCount = 0

        for (element in events) {
            val obj = element.jsonObject
            val type = obj["type"]!!.jsonPrimitive.content
            val dataElement = obj["data"]!!
            when (type) {
                "message_created" -> {
                    val msg = protocolJson.decodeFromJsonElement(MessageDto.serializer(), dataElement).toMessage()
                    assertTrue(msg.id > 0)
                    createdCount++
                }
                "message_updated" -> {
                    val msg = protocolJson.decodeFromJsonElement(MessageDto.serializer(), dataElement).toMessage()
                    assertTrue(msg.id > 0)
                    updatedCount++
                }
                "agent_thinking" -> {
                    assertTrue(dataElement.jsonObject["ttl_ms"]!!.jsonPrimitive.content.toInt() > 0)
                    thinkingCount++
                }
            }
        }

        assertTrue("Expected >= 1 message_created event", createdCount >= 1)
        assertTrue("Expected >= 1 message_updated event", updatedCount >= 1)
        assertEquals(1, thinkingCount)
    }
}
