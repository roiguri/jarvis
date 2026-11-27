package com.jarvis.app.data.cache

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jarvis.app.data.model.Block
import com.jarvis.app.data.model.ConfirmationBlock
import com.jarvis.app.data.model.ConfirmationPayload
import com.jarvis.app.data.model.FormBlock
import com.jarvis.app.data.model.FormPayload
import com.jarvis.app.data.model.FormRow
import com.jarvis.app.data.model.NumberFormField
import com.jarvis.app.data.model.TextFormField
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.Role
import com.jarvis.app.data.model.UnknownBlock
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The cache's new surface: `blocks` carried through [MessageCache.merge] and
 * [MessageCache.applyUpdate], and surviving further than a Room transaction — a real close and
 * reopen of the database file, which is the one thing an in-memory database ([MessageCacheTest]'s
 * whole fixture) can never prove.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MessageCacheBlockTest {

    private lateinit var db: ChatDatabase
    private lateinit var cache: MessageCache

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            ChatDatabase::class.java,
        ).allowMainThreadQueries().build()
        cache = RoomMessageCache(db, cacheDir = { error("no attachments in this file's fixtures") })
    }

    @After
    fun tearDown() = db.close()

    private fun cardBlock(title: String): Block =
        UnknownBlock(
            kind = "card",
            state = null,
            summary = title,
            payload = buildJsonObject { put("title", JsonPrimitive(title)) },
        )

    private fun agentMessage(id: Int, text: String, blocks: List<Block>) = Message(
        id = id,
        role = Role.ASSISTANT,
        createdAt = "2026-07-11T12:00:00Z",
        text = text,
        blocks = blocks,
    )

    @Test
    fun `a confirmation block persists through the cache`() = runTest {
        val confirmation = ConfirmationBlock(
            ConfirmationPayload("cb_1", body = "Delete the file?", confirmLabel = "Delete", cancelLabel = "Keep"),
            summary = "Delete the file?",
        )
        cache.merge(listOf(agentMessage(1, "Delete the file?", listOf(confirmation))))

        val row = db.messages().findByServerId(1)

        assertEquals(listOf(confirmation), row?.blocks)
    }

    @Test
    fun `a kind this app does not render persists through the cache unchanged`() = runTest {
        val card = cardBlock("Workout")
        cache.merge(listOf(agentMessage(2, "Your workout", listOf(card))))

        val row = db.messages().findByServerId(2)

        assertEquals(listOf(card), row?.blocks)
    }

    @Test
    fun `a message_updated carrying a resolved state locks the stored block`() = runTest {
        val payload = ConfirmationPayload("cb_1", body = "Delete the file?")
        cache.merge(
            listOf(agentMessage(3, "Delete the file?", listOf(ConfirmationBlock(payload, summary = "Delete the file?")))),
        )

        cache.applyUpdate(
            agentMessage(
                3,
                "Delete the file?",
                listOf(ConfirmationBlock(payload, summary = "Delete the file?", state = "confirmed")),
            ),
        )

        val row = db.messages().findByServerId(3)
        assertEquals("confirmed", (row?.blocks?.single() as ConfirmationBlock).state)
    }

    @Test
    fun `a form block persists through the cache with its rows and both field types intact`() = runTest {
        // The kind with real structure below the payload — rows of a discriminated field union.
        // A confirmation's payload is five flat strings, so it could never have proven that the
        // field discriminator survives being written as a JSON blob and read back.
        val form = FormBlock(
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
        )
        cache.merge(listOf(agentMessage(9, "Got it - push day.", listOf(form))))

        val row = db.messages().findByServerId(9)

        assertEquals(listOf(form), row?.blocks)
    }

    @Test
    fun `a message_updated resolving a form locks the stored block to logged`() = runTest {
        val payload = FormPayload(
            callbackId = "cb_form",
            title = "Push day",
            rows = listOf(FormRow("Bench press", listOf(NumberFormField("r", unit = "reps", default = 8.0)))),
        )
        cache.merge(listOf(agentMessage(10, "Got it", listOf(FormBlock(payload, summary = "Push day")))))

        cache.applyUpdate(
            agentMessage(10, "Got it", listOf(FormBlock(payload, summary = "Push day", state = "logged"))),
        )

        val row = db.messages().findByServerId(10)
        assertEquals("logged", (row?.blocks?.single() as FormBlock).state)
    }

    @Test
    fun `an unresolved form is a reconciliation candidate exactly as a confirmation is`() = runTest {
        val payload = FormPayload(
            callbackId = "cb_form",
            title = "Push day",
            rows = listOf(FormRow("Bench press", listOf(NumberFormField("r", unit = "reps", default = 8.0)))),
        )
        cache.merge(
            listOf(
                agentMessage(11, "Got it", listOf(FormBlock(payload, summary = "Push day"))),
                agentMessage(12, "Done", listOf(FormBlock(payload, summary = "Push day", state = "logged"))),
            ),
        )

        assertEquals(listOf(11), cache.openMessageIds())
    }

    @Test
    fun `a message with no blocks still carries an empty list, not a crash`() = runTest {
        cache.merge(listOf(agentMessage(4, "plain text", emptyList())))

        val row = db.messages().findByServerId(4)

        assertEquals(emptyList<Block>(), row?.blocks)
    }

    @Test
    fun `openMessageIds names a live confirmation, never a resolved one`() = runTest {
        val live = ConfirmationBlock(ConfirmationPayload("cb_1", body = "Delete the file?"), summary = "Delete the file?")
        val resolved = ConfirmationBlock(
            ConfirmationPayload("cb_2", body = "Send it?"),
            summary = "Send it?",
            state = "confirmed",
        )
        cache.merge(
            listOf(
                agentMessage(5, "Delete the file?", listOf(live)),
                agentMessage(6, "Send it?", listOf(resolved)),
            ),
        )

        assertEquals(listOf(5), cache.openMessageIds())
    }

    @Test
    fun `a stale unresolved copy landing after the resolution never reopens the block`() = runTest {
        // The open-message reconcile reads the row while it is still live; the resolution then
        // arrives over the stream; the refetch lands last. A resolution is terminal.
        val live = ConfirmationBlock(ConfirmationPayload("cb_1", body = "Delete the file?"), summary = "Delete the file?")
        cache.merge(listOf(agentMessage(5, "Delete the file?", listOf(live))))

        cache.applyUpdate(agentMessage(5, "Delete the file?", listOf(live.copy(state = "confirmed"))))
        cache.applyUpdate(agentMessage(5, "Delete the file?", listOf(live)))

        assertEquals("confirmed", (db.messages().findByServerId(5)?.blocks?.single() as ConfirmationBlock).state)
        assertEquals(emptyList<Int>(), cache.openMessageIds())
    }

    @Test
    fun `a message with no block at all is not a candidate`() = runTest {
        cache.merge(listOf(agentMessage(7, "plain text", emptyList())))

        assertEquals(emptyList<Int>(), cache.openMessageIds())
    }

    @Test
    fun `a kind this app does not render still counts as unresolved while its state is null`() = runTest {
        cache.merge(listOf(agentMessage(8, "Your workout", listOf(cardBlock("Workout")))))

        assertEquals(listOf(8), cache.openMessageIds())
    }

    /**
     * The gap [MessageCacheTest]'s in-memory fixture cannot see, same reasoning as
     * [ChatDatabaseMigrationTest]: a real file, closed and reopened as a *different* Room
     * instance — which is the only way to actually exercise the `blocks` column surviving
     * what the app calls a restart, rather than merely a transaction commit within one still-open
     * connection.
     */
    @Test
    fun `blocks come back after the database is closed and reopened`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val confirmation = ConfirmationBlock(
            ConfirmationPayload("cb_1", body = "Delete the file?", confirmLabel = "Delete", cancelLabel = "Keep"),
            summary = "Delete the file?",
            state = "confirmed",
        )
        val card = cardBlock("Workout")

        val firstOpen = ChatDatabase.open(context)
        try {
            RoomMessageCache(firstOpen, cacheDir = { error("no attachments in this fixture") })
                .merge(listOf(agentMessage(1, "Delete the file?", listOf(confirmation, card))))
        } finally {
            firstOpen.close()
        }

        // A brand new Room instance over the same file — nothing here is the object that wrote
        // it, which is what makes this a process-death simulation rather than a re-read.
        val secondOpen = ChatDatabase.open(context)
        try {
            val row = secondOpen.messages().findByServerId(1)
            assertEquals(listOf(confirmation, card), row?.blocks)
        } finally {
            secondOpen.close()
        }
    }
}
