package com.jarvis.app.ui.chat

import com.jarvis.app.data.cache.CachedMessage
import com.jarvis.app.data.cache.SendState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [resolveVisibleMessages] — the pure core `ChatScreen`'s shared visibility scan reduces to: a
 * FROZEN set of visible layout keys plus the CURRENT rows, resolved by key rather than by
 * position. The case that matters most here is the one no JVM test caught before this function
 * existed: a background merge shifting the rows underneath a layout `visibleItemsInfo` that is
 * frozen because the activity is stopped (see `resolveVisibleMessages`'s own doc, and
 * `docs/design/chat.md`).
 */
class ResolveVisibleMessagesTest {

    private fun msg(localId: Long, serverId: Int?, role: String = "assistant") = ThreadRow.Message(
        message = CachedMessage(
            localId = localId,
            serverId = serverId,
            clientMsgId = null,
            role = role,
            text = "m$localId",
            createdAt = "2026-07-11T12:00:00Z",
            sendState = if (serverId == null) SendState.QUEUED.name else SendState.SENT.name,
        ),
        epochDay = 100L,
    )

    /** The same O(1) map `ChatScreen` precomputes over `reversedRows` — aligned to [rows] by
     * position, not by content. */
    private fun pagingIndexByRow(rows: List<ThreadRow>): IntArray {
        val map = IntArray(rows.size)
        var pagingIndex = 0
        for (i in rows.indices) {
            map[i] = if (rows[i] is ThreadRow.Message) pagingIndex++ else -1
        }
        return map
    }

    // ---------------------------------------------------------------- ordinary resolution

    @Test
    fun `resolves topmost and newest-visible from keys that match the current rows`() {
        // Newest-first, reverse-layout order: index 0 is the newest, at the bottom.
        val rows = listOf(msg(localId = 3, serverId = 103), msg(localId = 2, serverId = 102), msg(localId = 1, serverId = 101))
        val visibleKeys = listOf<Any>(3L, 2L, 1L) // bottom to top, everything on screen

        val result = resolveVisibleMessages(visibleKeys, rows, pagingIndexByRow(rows))

        assertEquals(1L, result.topmost?.localId)
        assertEquals(103, result.newestVisibleServerId)
    }

    @Test
    fun `an unsent row is skipped for newest-visible, never a read-cursor value`() {
        val rows = listOf(msg(localId = 2, serverId = null), msg(localId = 1, serverId = 101))
        val visibleKeys = listOf<Any>(2L, 1L)

        val result = resolveVisibleMessages(visibleKeys, rows, pagingIndexByRow(rows))

        assertEquals(101, result.newestVisibleServerId)
    }

    // ---------------------------------------------------------------- the pinning bug

    /**
     * The defect this function exists to close. A layout froze while message 1 was the newest on
     * screen — `frozenVisibleKeys` carries ITS key. A merge that lands while the layout stays
     * frozen (an FCM tickle reaching Room while the activity is stopped) then puts a brand-new
     * message at the SAME index the frozen layout still calls "index 0". Resolving by key, the
     * scan must still land on message 1 — the message actually seen — never on the new arrival
     * that merely inherited its numeric slot.
     */
    @Test
    fun `a stale key against a shifted row list resolves to the originally-seen message, never the new occupant of its old index`() {
        val frozenVisibleKeys = listOf<Any>(1L, 0L) // captured from the layout before the merge

        // The merge lands a new newest message (localId 2) while the layout stays frozen — the
        // SAME index 0 that used to hold message 1 now holds message 2.
        val shiftedRows = listOf(msg(localId = 2, serverId = 102), msg(localId = 1, serverId = 101), msg(localId = 0, serverId = 100))

        val result = resolveVisibleMessages(frozenVisibleKeys, shiftedRows, pagingIndexByRow(shiftedRows))

        // Never 102 — the merged arrival that only occupies the old index 0. 101 is the message
        // that was actually on screen when the layout froze.
        assertEquals(101, result.newestVisibleServerId)
        assertEquals(0L, result.topmost?.localId)
    }

    /**
     * A key the merge has since dropped from the window (a backfill trimmed it, say) resolves to
     * NOTHING — never falls back to reading whatever now occupies its old numeric slot.
     */
    @Test
    fun `a stale key with no match in the current rows is skipped, not reinterpreted by position`() {
        val frozenVisibleKeys = listOf<Any>(99L) // no row below carries this key
        val shiftedRows = listOf(msg(localId = 2, serverId = 102))

        val result = resolveVisibleMessages(frozenVisibleKeys, shiftedRows, pagingIndexByRow(shiftedRows))

        assertNull(result.topmost)
        assertNull(result.newestVisibleServerId)
    }

    @Test
    fun `topmost's paging index is read from the row's CURRENT position, not the frozen one`() {
        val frozenVisibleKeys = listOf<Any>(1L)
        // Message 1 has shifted from paging index 0 (when the layout froze) to paging index 1
        // (now) after a new message was merged ahead of it.
        val shiftedRows = listOf(msg(localId = 2, serverId = 102), msg(localId = 1, serverId = 101))

        val result = resolveVisibleMessages(frozenVisibleKeys, shiftedRows, pagingIndexByRow(shiftedRows))

        assertEquals(1, result.topmost?.pagingIndex)
    }
}
