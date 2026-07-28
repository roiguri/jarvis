package com.jarvis.app.data.events

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jarvis.app.data.cache.ChatDatabase
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.cache.RoomMessageCache
import com.jarvis.app.data.cache.SendState
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The SSE event → cache mapping, against a real cache: a reply lands, our own echo does not
 * double, and a delivery update advances ✓ → ✓✓.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatEventHandlerTest {

    private lateinit var db: ChatDatabase
    private lateinit var cache: MessageCache
    private lateinit var handler: ChatEventHandler

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            ChatDatabase::class.java,
        ).allowMainThreadQueries().build()
        cache = RoomMessageCache(db, cacheDir = { error("no discard in this file's fixtures") })
        handler = ChatEventHandler(cache)
    }

    @After
    fun tearDown() = db.close()

    private fun message(
        id: Int,
        role: String,
        text: String,
        clientMsgId: String? = null,
        deliveredAt: String? = null,
    ): String {
        val cmid = clientMsgId?.let { "\"$it\"" } ?: "null"
        val da = deliveredAt?.let { "\"$it\"" } ?: "null"
        return """{"id":$id,"role":"$role","text":"$text","client_msg_id":$cmid,
            "created_at":"2026-07-11T12:00:00Z","delivered_at":$da}""".trimIndent()
    }

    @Test
    fun `a message_created reply is inserted`() = runTest {
        handler.handle("message_created", message(1, "assistant", "on it"))

        assertEquals(listOf("on it"), db.messages().all().map { it.text })
    }

    @Test
    fun `our own message_created echo does not double the row`() = runTest {
        cache.stageOutgoing("req-1", "water the plants")
        // The POST already adopted it (SENT); the stream then echoes the same id.
        handler.handle("message_created", message(5, "user", "water the plants", clientMsgId = "req-1"))
        handler.handle("message_created", message(5, "user", "water the plants", clientMsgId = "req-1"))

        val rows = db.messages().all()
        assertEquals(1, rows.size)
        assertEquals(SendState.SENT.name, rows.single().sendState)
    }

    @Test
    fun `a message_updated with delivered_at advances the row to DELIVERED`() = runTest {
        cache.stageOutgoing("req-1", "hello")
        handler.handle("message_created", message(5, "user", "hello", clientMsgId = "req-1"))
        assertEquals(SendState.SENT.name, db.messages().all().single().sendState)

        handler.handle(
            "message_updated",
            message(5, "user", "hello", clientMsgId = "req-1", deliveredAt = "2026-07-11T12:00:01Z"),
        )

        assertEquals(SendState.DELIVERED.name, db.messages().all().single().sendState)
    }

    @Test
    fun `a message_updated for a message we never saw is inserted, not dropped`() = runTest {
        // The reconnect catch-up should prevent this, but if an update names a row we don't
        // hold, insert it rather than lose it.
        handler.handle(
            "message_updated",
            message(7, "assistant", "already done", deliveredAt = "2026-07-11T12:00:01Z"),
        )

        assertEquals(listOf("already done"), db.messages().all().map { it.text })
    }

    @Test
    fun `an unknown event and an unparseable frame are ignored, not fatal`() = runTest {
        handler.handle("agent_stream_delta", message(9, "assistant", "chip"))
        handler.handle("message_created", "{ this is not json")

        assertEquals("neither touched the cache", 0, db.messages().count())
    }
}
