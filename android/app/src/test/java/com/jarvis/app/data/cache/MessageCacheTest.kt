package com.jarvis.app.data.cache

import androidx.paging.PagingSource
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.PendingAttachment
import com.jarvis.app.data.model.Role
import com.jarvis.app.ui.chat.attachments.attachmentCacheFolder
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

/**
 * The cache's invariants, exercised against a real SQLite database.
 *
 * Robolectric, not a fake DAO: the things most likely to be wrong here are the
 * *queries* — the ordering, the `WHERE serverId IS NOT NULL` on the cursors, the unique
 * indices. A fake DAO would test the code I wrote against the code I wrote, and prove
 * nothing about any of them.
 */
@RunWith(RobolectricTestRunner::class)
// The SDK is pinned rather than defaulted, and the pin is required, not chosen: Robolectric
// defaults to the app's targetSdk (37) and ships sandboxes only to 36, so an unpinned run
// fails outright. 35 is then the ceiling, because Robolectric's SDK-36 sandbox demands Java
// 21 and this project's build JDK is 17. It is also the floor — Robolectric refuses to
// simulate below the app's own minSdk — so at minSdk 35 this number is the one value that
// works, not a preference. So these tests run against an older Android than the device does
// (35 against 37) — a real gap, accepted deliberately: what is under test is SQLite and the
// SQL Room generates, neither of which has much SDK-specific behaviour. It closes when the
// build JDK moves to 21 and this can follow the floor up; do not weaken an assertion.
@Config(sdk = [35])
class MessageCacheTest {

    private lateinit var db: ChatDatabase
    private lateinit var cache: MessageCache
    private lateinit var cacheDir: File

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            ChatDatabase::class.java,
        ).allowMainThreadQueries().build()
        cacheDir = Files.createTempDirectory("message-cache-test").toFile()
        cache = RoomMessageCache(db, cacheDir = { cacheDir })
    }

    @After
    fun tearDown() {
        db.close()
        cacheDir.deleteRecursively()
    }

    // ------------------------------------------------------------------ helpers

    private var nextId = 1

    /** A hub message. `id` ascends with insertion by default; pass it to break that order. */
    private fun serverMessage(
        text: String,
        role: Role = Role.ASSISTANT,
        clientMsgId: String? = null,
        id: Int = nextId++,
        deliveredAt: String? = null,
    ) = Message(
        id = id,
        role = role,
        createdAt = "2026-07-11T12:00:00Z",
        text = text,
        clientMsgId = clientMsgId,
        deliveredAt = deliveredAt,
    )

    private suspend fun texts(): List<String> = db.messages().all().map { it.text }

    /**
     * The paged read, materialised in its own order — the render order the UI sees, which is
     * the *reverse* of [texts]/`all()`. Loaded through the real `PagingSource` so the assertion
     * is against the production query, not a proxy.
     */
    private suspend fun pagedTexts(): List<String> {
        val result = db.messages().pagingSource().load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 100, placeholdersEnabled = false),
        )
        return (result as PagingSource.LoadResult.Page).data.map { it.text }
    }

    // ------------------------------------------------------------------ ordering

    @Test
    fun `synced rows render in server-id order, not the order they arrived`() = runTest {
        // Received out of order — a since= page can hand us a run of ids we already
        // half-hold — but the thread is the hub's order, which is its monotonic id.
        cache.merge(listOf(serverMessage("three", id = 3)))
        cache.merge(listOf(serverMessage("one", id = 1)))
        cache.merge(listOf(serverMessage("two", id = 2)))

        assertEquals(listOf("one", "two", "three"), texts())

        // Prove the fixture is adversarial: sorted by serverId, the rows are NOT in
        // localId (insertion) order — so a query that leaned on insertion would fail here.
        val localIds = db.messages().all().map { it.localId }
        assertNotEquals(localIds.sorted(), localIds)
    }

    @Test
    fun `an older page merges above what we already have`() = runTest {
        cache.merge(listOf(serverMessage("newest", id = 9)))
        cache.merge(listOf(serverMessage("oldest", id = 5), serverMessage("middle", id = 6)))

        assertEquals(listOf("oldest", "middle", "newest"), texts())
    }

    @Test
    fun `an unsent row sorts after every message the hub has seen`() = runTest {
        cache.merge(listOf(serverMessage("history one"), serverMessage("history two")))
        cache.stageOutgoing("req-1", "a message only this phone knows about")

        // No server id, so it cannot sort by one — it must fall to the bottom, where the
        // newest thing in the thread belongs.
        assertEquals("a message only this phone knows about", texts().last())
        assertEquals(SendState.QUEUED.name, db.messages().all().last().sendState)
    }

    @Test
    fun `the paged read is newest-first, the reverse of all()`() = runTest {
        cache.merge(listOf(serverMessage("one", id = 1), serverMessage("two", id = 2), serverMessage("three", id = 3)))

        // The UI opens on the newest message, so the paged read must lead with it — the reverse
        // of the logical order `all()` returns. This is what puts Paging's cold-start anchor
        // (index 0) on the newest row instead of backfilling older pages from the wrong end.
        assertEquals(listOf("three", "two", "one"), pagedTexts())
        assertEquals(listOf("one", "two", "three"), texts())
    }

    @Test
    fun `multiple unsent rows stack with the latest-queued at the bottom`() = runTest {
        cache.merge(listOf(serverMessage("history", id = 5)))
        cache.stageOutgoing("req-early", "queued first")
        cache.stageOutgoing("req-late", "queued second")

        // Both unsent rows are newer than any synced row, so they lead the paged read; and the
        // LATEST-queued is the newest thing in the thread, so it is index 0 (the bottom of the
        // reverse-layout list). This is the localId-DESC tiebreak — leave localId ascending and
        // these two stack backwards, a bug invisible until there is more than one queued send.
        assertEquals(listOf("queued second", "queued first", "history"), pagedTexts())
    }

    // ------------------------------------------------------------------ cursors

    @Test
    fun `cursors never come from a message the hub has not seen`() = runTest {
        cache.merge(listOf(serverMessage("history")))
        cache.stageOutgoing("req-1", "a message only this phone knows about")

        // The staged row is the NEWEST thing in the cache — so a naive "newest row" anchor
        // would hand the hub an id it has never heard of, and earn a 400.
        assertEquals(db.messages().newestSynced()!!.serverId, cache.syncAnchor())
        assertEquals(db.messages().oldestSynced()!!.serverId, cache.backCursor())
        assertNull(db.messages().all().last().serverId)
    }

    @Test
    fun `an empty cache has no cursors at all`() = runTest {
        assertNull(cache.syncAnchor())
        assertNull(cache.backCursor())
        assertTrue(cache.isEmpty())
    }

    // ------------------------------------------------------------------ identity

    @Test
    fun `the phone recognises its own message and adopts the canonical id`() = runTest {
        val staged = cache.stageOutgoing("req-1", "water the plants at 6")

        cache.adopt(serverMessage("water the plants at 6", Role.USER, clientMsgId = "req-1"))

        val rows = db.messages().all()
        assertEquals("the message must be ADOPTED, never inserted a second time", 1, rows.size)
        assertEquals(staged.localId, rows[0].localId) // same row: the list must not swap it
        assertEquals(SendState.SENT.name, rows[0].sendState)
        assertTrue(rows[0].serverId != null)
    }

    @Test
    fun `a message synced down later still matches the row we gave up on`() = runTest {
        // The dropped-network path: the send reached the hub, the stream died, the phone
        // gave up. The agent answered anyway. Now the foreground sync brings the user's own
        // words back wearing a canonical name the phone has never seen.
        cache.stageOutgoing("req-1", "cancel my 3pm")
        cache.markFailed("req-1")
        assertEquals(SendState.FAILED.name, db.messages().all().single().sendState)

        cache.merge(
            listOf(
                serverMessage("cancel my 3pm", Role.USER, clientMsgId = "req-1"),
                serverMessage("Cancelled."),
            ),
        )

        assertEquals(
            "the user's words must not render twice — once as undelivered, once as real",
            listOf("cancel my 3pm", "Cancelled."),
            texts(),
        )
        assertEquals(SendState.SENT.name, db.messages().all().first().sendState)
    }

    @Test
    fun `a message already accepted is not relabelled as failed`() = runTest {
        cache.stageOutgoing("req-1", "hello")
        cache.adopt(serverMessage("hello", Role.USER, clientMsgId = "req-1"))

        // The stream dies AFTER the hub took the message. It is not undelivered.
        cache.markFailed("req-1")

        assertEquals(SendState.SENT.name, db.messages().all().single().sendState)
    }

    @Test
    fun `the same message arriving twice is stored once`() = runTest {
        // A since= page racing the SSE stream that is already delivering it. Ordinary phone
        // timing on a foreground, not a corner case.
        val reply = serverMessage("hello there")
        cache.merge(listOf(reply))
        cache.merge(listOf(reply))

        assertEquals(1, db.messages().count())
    }

    @Test
    fun `two assistant replies with no client id are stored as two rows, never merged`() = runTest {
        // Every assistant message carries a null client id. Reconciliation must treat those
        // as distinct, or a second reply would adopt the first one's row — the historical
        // "every reply shares one identity" bug, whose visible symptom is replies collapsing
        // into a single row.
        cache.merge(listOf(serverMessage("first reply"), serverMessage("second reply")))

        assertEquals(2, db.messages().count())
        assertEquals(listOf("first reply", "second reply"), texts())
    }

    @Test
    fun `an assistant message cannot adopt a user's queued row by sharing its client id`() = runTest {
        val staged = cache.stageOutgoing("req-1", "my own words")

        // An assistant reply arrives wearing the user's client id — the shape the decode bug
        // took when it read a JSON null as the four-character string "null" and stamped it on
        // every reply. The role guard refuses to adopt it into a user's row; the unique index
        // then refuses the duplicate id outright. Either way the user's send is not silently
        // overwritten. Delete the `role == USER` guard and this row adopts to SENT instead.
        runCatching {
            cache.adopt(serverMessage("not your reply", Role.ASSISTANT, clientMsgId = "req-1"))
        }

        val userRow = db.messages().findByClientMsgId("req-1")!!
        assertEquals(staged.localId, userRow.localId)
        assertEquals(SendState.QUEUED.name, userRow.sendState) // not adopted to SENT
        assertNull(userRow.serverId) // not stamped with the reply's id
        assertEquals("my own words", userRow.text) // not overwritten
    }

    // ------------------------------------------------------------------ wiping

    @Test
    fun `a manual retry puts a failed send back in the queue`() = runTest {
        cache.stageOutgoing("req-1", "cancel my 3pm")
        cache.markFailed("req-1")
        assertEquals(SendState.FAILED.name, db.messages().all().single().sendState)

        cache.markQueued("req-1")

        assertEquals(SendState.QUEUED.name, db.messages().all().single().sendState)
    }

    @Test
    fun `re-queuing does nothing once the hub already has the message`() = runTest {
        cache.stageOutgoing("req-1", "hello")
        cache.adopt(serverMessage("hello", Role.USER, clientMsgId = "req-1"))

        // A retry that raced the send that got through must not drag an accepted row back.
        cache.markQueued("req-1")

        assertEquals(SendState.SENT.name, db.messages().all().single().sendState)
    }

    @Test
    fun `discard removes a failed row outright`() = runTest {
        val staged = cache.stageOutgoing("req-1", "never made it")
        cache.markFailed("req-1")

        cache.discard(staged.localId)

        assertTrue(db.messages().all().isEmpty())
    }

    @Test
    fun `discard leaves a still-queued row untouched`() = runTest {
        // A send in flight is not a rejected one — there is a WorkManager job that still owns
        // it, and this guard is what stops a stray discard call from sweeping it up anyway.
        val staged = cache.stageOutgoing("req-1", "still trying")

        cache.discard(staged.localId)

        assertEquals(SendState.QUEUED.name, db.messages().all().single().sendState)
    }

    @Test
    fun `discard leaves an already-adopted row untouched`() = runTest {
        // The hub took the message between the tap and the confirm landing — this row is no
        // longer the one thing the cache holds that the hub does not, so it must survive.
        val staged = cache.stageOutgoing("req-1", "hello")
        cache.adopt(serverMessage("hello", Role.USER, clientMsgId = "req-1"))

        cache.discard(staged.localId)

        assertEquals(1, db.messages().count())
    }

    @Test
    fun `discard on an unknown id is a no-op`() = runTest {
        cache.stageOutgoing("req-1", "hello")
        cache.markFailed("req-1")

        cache.discard(999L)

        assertEquals(1, db.messages().count())
    }

    // ------------------------------------------------------------------ discard: attachment-cache release

    private fun uploadedPart(kind: String, uploadedId: String?) = PendingAttachment(
        localId = "p1",
        uri = "content://picked/1",
        mimeType = "application/octet-stream",
        kind = kind,
        uploadedId = uploadedId,
    )

    @Test
    fun `discard releases an already-uploaded audio part's cached bytes`() = runTest {
        val part = uploadedPart(kind = "audio", uploadedId = "att_audio")
        val staged = cache.stageOutgoing("req-1", "", listOf(part))
        cache.markFailed("req-1")
        val folder = attachmentCacheFolder(cacheDir, "att_audio").apply { mkdirs() }
        File(folder, "note.ogg").writeText("bytes")

        cache.discard(staged.localId)

        assertFalse("the folder RecordedAudioCache.promote wrote into must be gone", folder.exists())
    }

    @Test
    fun `discard releases an already-uploaded file part's cached bytes`() = runTest {
        val part = uploadedPart(kind = "file", uploadedId = "att_file")
        val staged = cache.stageOutgoing("req-1", "", listOf(part))
        cache.markFailed("req-1")
        val folder = attachmentCacheFolder(cacheDir, "att_file").apply { mkdirs() }
        File(folder, "invoice.pdf").writeText("bytes")

        cache.discard(staged.localId)

        assertFalse("the folder SentFileCache.promote wrote into must be gone", folder.exists())
    }

    @Test
    fun `discard leaves an uploaded image part's cache alone — an image is never promoted there`() = runTest {
        // MessageSender never moves or copies an image's bytes into this cache (Coil already
        // cached it off the picker's own URI) — so there is nothing here for discard to release.
        // A decoy is pre-created at this id anyway (the same shape the still-queued test above
        // uses): asserting a folder that was never created stays missing proves nothing — it
        // would pass identically whether the kind check was even there. Asserting a folder that
        // WAS there survives is what actually distinguishes "correctly skipped" from "nothing to
        // skip".
        val part = uploadedPart(kind = "image", uploadedId = "att_image")
        val staged = cache.stageOutgoing("req-1", "", listOf(part))
        cache.markFailed("req-1")
        val folder = attachmentCacheFolder(cacheDir, "att_image").apply { mkdirs() }
        File(folder, "photo.jpg").writeText("bytes")

        cache.discard(staged.localId)

        assertTrue(folder.exists())
    }

    @Test
    fun `discard is a no-op on a part that never finished uploading`() = runTest {
        // No uploadedId — nothing was ever moved or copied anywhere, so there is no folder to
        // key on. Must not throw for lack of one.
        val part = uploadedPart(kind = "file", uploadedId = null)
        val staged = cache.stageOutgoing("req-1", "", listOf(part))
        cache.markFailed("req-1")

        cache.discard(staged.localId)

        assertTrue(db.messages().all().isEmpty())
    }

    @Test
    fun `discard leaves a still-queued row's already-uploaded parts alone too`() = runTest {
        // The row itself survives (see the QUEUED guard above) — its already-uploaded parts'
        // bytes must survive with it, since a resumed send still needs them.
        val part = uploadedPart(kind = "audio", uploadedId = "att_live")
        val staged = cache.stageOutgoing("req-1", "", listOf(part)) // QUEUED, never marked FAILED
        val folder = attachmentCacheFolder(cacheDir, "att_live").apply { mkdirs() }
        File(folder, "note.ogg").writeText("bytes")

        cache.discard(staged.localId)

        assertTrue(folder.exists())
    }

    /**
     * [MessageCache.discard] already checks a row's state itself before ever reaching
     * [MessageDao.deleteFailed], so calling through the cache can never exercise
     * `deleteFailed`'s OWN guard on its own — this calls the DAO directly, the only way to prove
     * the query's `sendState = 'FAILED'` is load-bearing and not merely redundant with the
     * caller's check.
     */
    @Test
    fun `deleteFailed's own guard refuses a row that is not FAILED`() = runTest {
        val staged = cache.stageOutgoing("req-1", "still trying") // QUEUED

        db.messages().deleteFailed(staged.localId)

        assertEquals(1, db.messages().count())
    }

    @Test
    fun `a message already delivered arrives at the double tick, not the single`() = runTest {
        // History fetched after the fact carries delivered_at, so it must render ✓✓ directly.
        cache.merge(listOf(serverMessage("water the plants", Role.USER, deliveredAt = "2026-07-11T12:00:01Z")))

        assertEquals(SendState.DELIVERED.name, db.messages().all().single().sendState)
    }

    @Test
    fun `resetting the history keeps the words the hub never saw`() = runTest {
        cache.merge(listOf(serverMessage("old history")))
        cache.stageOutgoing("req-failed", "never made it")
        cache.markFailed("req-failed")
        cache.stageOutgoing("req-queued", "still trying") // QUEUED — no serverId, just as unsent

        cache.resetHistory()

        // The one thing this cache holds that exists NOWHERE ELSE IN THE WORLD — and a QUEUED
        // row is no less that than a FAILED one. Keeping only FAILED would drop "still trying".
        assertEquals(listOf("never made it", "still trying"), texts())
    }

    @Test
    fun `signing out takes everything, unsent words included`() = runTest {
        cache.merge(listOf(serverMessage("history")))
        cache.stageOutgoing("req-1", "never made it")
        cache.markFailed("req-1")

        cache.clear()

        assertTrue(cache.isEmpty())
    }

    // ------------------------------------------------------------------ read cursor

    @Test
    fun `the read cursor reads back what was written`() = runTest {
        cache.markRead(5)

        assertEquals(5, cache.lastReadId())
    }

    @Test
    fun `the read cursor advances but never rewinds`() = runTest {
        cache.markRead(3)
        cache.markRead(7)
        assertEquals(7, cache.lastReadId()) // advanced

        // A stale mark — a notification tapped an hour late — must not drag read state backward.
        cache.markRead(4)
        assertEquals("a stale id must not rewind read state", 7, cache.lastReadId())
    }

    @Test
    fun `a fresh cache reads nothing-read, so every synced message is unread`() = runTest {
        cache.merge(listOf(serverMessage("a", id = 1), serverMessage("b", id = 2)))

        // No markRead has happened, and a missing row means 0, not a crash — so the whole thread
        // counts as unread the first time it is seen.
        assertEquals(0, cache.lastReadId())
        assertEquals(2, cache.unreadCount())
    }

    @Test
    fun `the unread count is the synced rows past the cursor, never the unsent ones`() = runTest {
        cache.merge(
            listOf(
                serverMessage("read", id = 1),
                serverMessage("unread one", id = 2),
                serverMessage("unread two", id = 3),
            ),
        )
        // An unsent row is the newest thing in the thread and has no serverId — the user's own
        // words, which are never unread to their own author. It must not inflate the count.
        cache.stageOutgoing("req-1", "my own queued words")
        cache.markRead(1)

        assertEquals(2, cache.unreadCount())
    }

    @Test
    fun `the user's own acked message never counts as unread`() = runTest {
        // The bug this slice fixes: the hub acks a sent message and stamps it with a serverId
        // newer than the cursor, but it is the reader's own words, not something to be read.
        cache.merge(listOf(serverMessage("history", Role.USER, id = 1)))
        cache.markRead(1)
        cache.merge(listOf(serverMessage("my own sent message", Role.USER, id = 2)))

        assertEquals(0, cache.unreadCount())
        assertEquals(0, cache.unreadCountFlow().first())
    }

    @Test
    fun `a received message newer than the cursor counts as unread`() = runTest {
        cache.merge(listOf(serverMessage("history", id = 1)))
        cache.markRead(1)
        cache.merge(listOf(serverMessage("a reply", Role.ASSISTANT, id = 2)))

        assertEquals(1, cache.unreadCount())
        assertEquals(1, cache.unreadCountFlow().first())
    }

    @Test
    fun `mixed newer rows count only the received one, not the user's own`() = runTest {
        cache.merge(
            listOf(
                serverMessage("my own sent message", Role.USER, id = 1),
                serverMessage("a reply", Role.ASSISTANT, id = 2),
            ),
        )
        // Cursor at 0 (nothing read): both rows are newer than the cursor, but only the
        // received one is unread.
        assertEquals(1, cache.unreadCount())
    }

    @Test
    fun `the unread flow re-emits as the cursor advances`() = runTest {
        cache.merge(
            listOf(serverMessage("a", id = 1), serverMessage("b", id = 2), serverMessage("c", id = 3)),
        )
        assertEquals(3, cache.unreadCountFlow().first())

        cache.markRead(2)

        // The same query, observed: advancing the cursor leaves only id 3 past it. A stored count
        // would not move here — this is what proves the badge is live off the read_state table.
        assertEquals(1, cache.unreadCountFlow().first())
    }

    @Test
    fun `the unread flow re-emits as new messages arrive`() = runTest {
        cache.merge(listOf(serverMessage("a", id = 1)))
        assertEquals(1, cache.unreadCountFlow().first())

        cache.merge(listOf(serverMessage("b", id = 2)))

        // The other half of "either table changes": a message arriving past the cursor bumps the
        // live count with no cursor write — what makes the FAB badge move on an incoming reply.
        assertEquals(2, cache.unreadCountFlow().first())
    }

    @Test
    fun `both wipes reset the read cursor to nothing-read`() = runTest {
        cache.merge(listOf(serverMessage("history", id = 5)))
        cache.markRead(5)
        assertEquals(5, cache.lastReadId())

        // A rebuilt-hub reload: the cursor's id may no longer name the same message, so it resets.
        cache.resetHistory()
        assertEquals(0, cache.lastReadId())

        cache.markRead(9)
        assertEquals(9, cache.lastReadId())

        // Sign-out: a different user reads everything unread.
        cache.clear()
        assertEquals(0, cache.lastReadId())
    }

    // ------------------------------------------------------------------ pins

    @Test
    fun `pins stream newest message first, not in pinning order, and unpin removes exactly one`() = runTest {
        cache.pin(serverId = 1, expiresAt = null)
        cache.pin(serverId = 3, expiresAt = 900)
        cache.pin(serverId = 2, expiresAt = null)

        assertEquals(listOf(3, 2, 1), cache.pinsFlow().first().map { it.serverId })

        cache.unpin(2)

        assertEquals(listOf(3, 1), cache.pinsFlow().first().map { it.serverId })
    }

    @Test
    fun `pinning an already pinned message replaces its row`() = runTest {
        cache.pin(serverId = 1, expiresAt = 500)
        cache.pin(serverId = 1, expiresAt = null)

        assertEquals(listOf(Pin(serverId = 1, expiresAt = null)), cache.pinsFlow().first())
    }

    @Test
    fun `a pin is active until its expiry instant and a null expiry never lapses`() {
        val timed = Pin(serverId = 1, expiresAt = 1_000)

        assertTrue(timed.isActive(now = 999))
        assertFalse(timed.isActive(now = 1_000))
        assertFalse(timed.isActive(now = 5_000))
        assertTrue(Pin(serverId = 2, expiresAt = null).isActive(now = Long.MAX_VALUE))
    }

    @Test
    fun `both wipes empty the pins`() = runTest {
        cache.pin(serverId = 1, expiresAt = null)
        cache.resetHistory()
        assertTrue(cache.pinsFlow().first().isEmpty())

        cache.pin(serverId = 2, expiresAt = null)
        cache.clear()
        assertTrue(cache.pinsFlow().first().isEmpty())
    }

    // ------------------------------------------------------------------ notification card

    @Test
    fun `unreadForNotification returns unread rows newest first`() = runTest {
        cache.merge(listOf(serverMessage("a", id = 1), serverMessage("b", id = 2), serverMessage("c", id = 3)))
        cache.markRead(1)

        assertEquals(listOf("c", "b"), cache.unreadForNotification().map { it.text })
    }

    @Test
    fun `unreadForNotification excludes the user's own messages, the same definition unreadCount uses`() = runTest {
        cache.merge(
            listOf(
                serverMessage("my own sent message", Role.USER, id = 1),
                serverMessage("a reply", Role.ASSISTANT, id = 2),
            ),
        )

        assertEquals(listOf("a reply"), cache.unreadForNotification().map { it.text })
    }

    @Test
    fun `unreadForNotification never includes an unsent row`() = runTest {
        cache.merge(listOf(serverMessage("history", id = 1)))
        cache.stageOutgoing("req-1", "not yet sent")

        assertEquals(listOf("history"), cache.unreadForNotification().map { it.text })
    }

    @Test
    fun `unreadForNotification's rows carry their own server id, not the row's localId`() = runTest {
        cache.merge(listOf(serverMessage("a", id = 7)))

        assertEquals(7, cache.unreadForNotification().single().id)
    }

    @Test
    fun `unreadForNotification is capped at 32 rows, keeping the newest`() = runTest {
        cache.merge((1..40).map { serverMessage("m$it", id = it) })

        val rows = cache.unreadForNotification()

        assertEquals(32, rows.size)
        assertEquals("m40", rows.first().text) // newest first
        // ids 1..8 fall outside the 32-row window (40 rows total, newest 32 kept).
        assertEquals("m9", rows.last().text)
    }

    @Test
    fun `an inbound image's attachment fields survive a Room round-trip`() = runTest {
        val attachment = Attachment(
            id = "att_1",
            kind = "image",
            mimeType = "image/jpeg",
            size = 48_000,
            width = 240,
            height = 160,
            blurPreview = "UklGRlYAAABXRUJQVlA4",
        )
        cache.merge(listOf(serverMessage("a photo", id = 1).copy(attachments = listOf(attachment))))

        val row = db.messages().findByServerId(1)

        assertEquals(listOf(attachment), row?.attachments)
    }

    // ------------------------------------------------------------------ selection by localId

    @Test
    fun `rows resolve by local id in thread order, unsent ones above, missing ids absent`() = runTest {
        cache.merge(listOf(serverMessage("one", id = 1), serverMessage("two", id = 2), serverMessage("three", id = 3)))
        cache.stageOutgoing("req-1", "unsent")
        val byText = db.messages().all().associateBy { it.text }
        val ids = listOf("one", "unsent", "three").map { byText.getValue(it).localId } + 9_999L

        val resolved = db.messages().messagesByLocalIdsFlow(ids).first()

        assertEquals(listOf("unsent", "three", "one"), resolved.map { it.text })
    }

    @Test
    fun `a selection resolves though its rows are far outside any loaded page`() = runTest {
        cache.merge((1..400).map { serverMessage("m$it", id = it) })
        val oldest = db.messages().findByServerId(1)!!.localId

        // A page at the newest end, as after a jump: the oldest row is nowhere in it.
        val page = db.messages().pagingSource().load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 50, placeholdersEnabled = false),
        ) as PagingSource.LoadResult.Page
        assertFalse(page.data.any { it.localId == oldest })

        assertEquals(listOf("m1"), db.messages().messagesByLocalIdsFlow(listOf(oldest)).first().map { it.text })
    }

    @Test
    fun `a selection resolves to nothing only once the rows are gone from the cache`() = runTest {
        cache.merge(listOf(serverMessage("one", id = 1), serverMessage("two", id = 2)))
        val ids = db.messages().all().map { it.localId }

        assertEquals(2, db.messages().messagesByLocalIdsFlow(ids).first().size)

        cache.resetHistory()

        assertEquals(emptyList<String>(), db.messages().messagesByLocalIdsFlow(ids).first().map { it.text })
    }
}
