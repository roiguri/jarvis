package com.jarvis.app.ui.chat

import com.jarvis.app.data.cache.CachedMessage
import com.jarvis.app.data.cache.SendState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [resolveVisibleMessages] — the pure core `ChatScreen`'s shared visibility scan reduces to: a
 * FROZEN set of visible layout keys plus the CURRENT loaded messages, resolved by key rather than
 * by position. The case that matters most is the one no JVM test caught before this function
 * existed: a background merge shifting the list underneath a layout `visibleItemsInfo` that is
 * frozen because the activity is stopped (see `resolveVisibleMessages`'s own doc, and
 * `docs/design/chat.md`). The other is an unloaded slot, which must never be read as a message.
 */
class ResolveVisibleMessagesTest {

    private fun msg(localId: Long, serverId: Int?, role: String = "assistant") = CachedMessage(
        localId = localId,
        serverId = serverId,
        clientMsgId = null,
        role = role,
        text = "m$localId",
        createdAt = "2026-07-11T12:00:00Z",
        sendState = if (serverId == null) SendState.QUEUED.name else SendState.SENT.name,
    )

    /** What the screen hands the scan: a message by its `localId` key, nothing for any other key. */
    private fun resolve(visibleKeys: List<Any>, vararg loaded: CachedMessage): VisibleMessages {
        val byKey = loaded.associateBy { it.localId }
        return resolveVisibleMessages(
            visibleKeys = visibleKeys,
            messageByKey = { key -> (key as? Long)?.let { byKey[it] } },
            // The day is the message's own id here, so an assertion on it names the message.
            epochDayOf = { it.localId },
        )
    }

    /** The key Paging gives an unloaded slot: not a `localId`, so it names no message. */
    private val placeholderKey = Any()

    // ---------------------------------------------------------------- ordinary resolution

    @Test
    fun `resolves topmost and newest-visible from keys that match the loaded messages`() {
        // Bottom to top, everything on screen.
        val result = resolve(
            listOf(3L, 2L, 1L),
            msg(3, 103), msg(2, 102), msg(1, 101),
        )

        assertEquals(1L, result.topmostEpochDay)
        assertEquals(103, result.newestVisibleServerId)
    }

    @Test
    fun `an unsent row is skipped for newest-visible, never a read-cursor value`() {
        val result = resolve(listOf(2L, 1L), msg(2, null), msg(1, 101))

        assertEquals(101, result.newestVisibleServerId)
    }

    // ---------------------------------------------------------------- unloaded slots

    /** No date is known for an empty slot, so the pill has nothing honest to pin. */
    @Test
    fun `a placeholder in the topmost slot leaves no topmost message`() {
        val result = resolve(listOf(2L, 1L, placeholderKey), msg(2, 102), msg(1, 101))

        assertNull(result.topmostEpochDay)
        // The messages below it are still what the reader has seen.
        assertEquals(102, result.newestVisibleServerId)
    }

    /** An empty slot is never a message the reader has seen, so it can never be marked read. */
    @Test
    fun `a placeholder at the bottom is skipped, never read`() {
        val result = resolve(listOf(placeholderKey, 1L), msg(1, 101))

        assertEquals(101, result.newestVisibleServerId)
        assertEquals(1L, result.topmostEpochDay)
    }

    @Test
    fun `only placeholders on screen resolve to nothing at all`() {
        val result = resolve(listOf(placeholderKey, Any()))

        assertNull(result.topmostEpochDay)
        assertNull(result.newestVisibleServerId)
    }

    // ---------------------------------------------------------------- the pinning bug

    /**
     * The defect this function exists to close. A layout froze while message 1 was the newest on
     * screen — the frozen keys carry ITS key. A merge that lands while the layout stays frozen
     * (an FCM tickle reaching Room while the activity is stopped) then puts a brand-new message
     * at the SAME index the frozen layout still calls "index 0". Resolving by key, the scan must
     * still land on message 1 — the message actually seen — never on the new arrival that merely
     * inherited its numeric slot.
     */
    @Test
    fun `a stale key against shifted messages resolves to the originally-seen message`() {
        val frozenVisibleKeys = listOf<Any>(1L, 0L) // captured from the layout before the merge

        val result = resolve(frozenVisibleKeys, msg(2, 102), msg(1, 101), msg(0, 100))

        // Never 102 — the merged arrival that only occupies the old index 0. 101 is the message
        // that was actually on screen when the layout froze.
        assertEquals(101, result.newestVisibleServerId)
        assertEquals(0L, result.topmostEpochDay)
    }

    /**
     * A key the pager has since evicted resolves to NOTHING — never falls back to reading
     * whatever now occupies its old numeric slot.
     */
    @Test
    fun `a stale key with no loaded message is skipped, not reinterpreted by position`() {
        val result = resolve(listOf(99L), msg(2, 102))

        assertNull(result.topmostEpochDay)
        assertNull(result.newestVisibleServerId)
    }
}
