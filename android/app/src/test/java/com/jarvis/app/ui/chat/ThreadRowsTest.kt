package com.jarvis.app.ui.chat

import com.jarvis.app.data.cache.CachedMessage
import com.jarvis.app.data.cache.SendState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * Day bucketing and the dividers built from it.
 *
 * Fixed zone, fixed locale, fixed "today" in every case. A test that reads
 * `LocalDate.now()` or `ZoneId.systemDefault()` passes on the machine that wrote it and says
 * nothing about anyone else's phone — and the single most likely bug here is precisely a zone
 * bug, so a test that inherits the machine's zone is testing the wrong thing on purpose.
 */
class ThreadRowsTest {

    private val jerusalem = ZoneId.of("Asia/Jerusalem") // UTC+3 in July
    private val us = Locale.US
    private val today = LocalDate.of(2026, 7, 12)

    // [CachedMessage.localId] is a Room-minted key, not meaningful before a row is
    // inserted — so [id] is carried as the message TEXT instead, and the row assertions
    // below key off that rather than off localId. Role defaults to "assistant" — a received
    // message — since most fixtures here are about day-bucketing or the serverId boundary,
    // not about who sent the message; tests about the unread boundary's role filter pass it.
    private fun msg(id: String, createdAt: String, role: String = "assistant", serverId: Int? = null) = CachedMessage(
        serverId = serverId,
        clientMsgId = null,
        role = role,
        text = id,
        createdAt = createdAt,
        sendState = if (serverId == null) SendState.QUEUED.name else SendState.SENT.name,
    )

    // ---------------------------------------------------------------- the day boundary

    /**
     * **The bug that looks completely correct.** 22:30 UTC on 11 July is 01:30 on 12 July in
     * Israel. Bucket on the raw UTC date and this message files itself under YESTERDAY — for
     * three hours out of every twenty-four, invisibly to anyone testing during the day.
     */
    @Test
    fun `a message after local midnight belongs to the local day, not the UTC one`() {
        val day = messageDay("2026-07-11T22:30:00Z", jerusalem)
        assertEquals(LocalDate.of(2026, 7, 12), day)
    }

    @Test
    fun `the same instant buckets differently in a different zone`() {
        assertEquals(LocalDate.of(2026, 7, 11), messageDay("2026-07-11T22:30:00Z", ZoneId.of("UTC")))
        assertEquals(LocalDate.of(2026, 7, 12), messageDay("2026-07-11T22:30:00Z", jerusalem))
    }

    // ---------------------------------------------------------------- the labels

    /**
     * Today, Yesterday, then dates — no weekday tier ("Wednesday" cannot say whether it means 3
     * days or 10), and the year dropped for the CURRENT year only, never merely because it
     * repeats, so a December and a January are told apart.
     */
    @Test
    fun `labels are today, yesterday, then dates with the year only outside the current one`() {
        assertEquals("Today", dayLabel(LocalDate.of(2026, 7, 12), today, us))
        assertEquals("Yesterday", dayLabel(LocalDate.of(2026, 7, 11), today, us))
        assertEquals("Jul 8", dayLabel(LocalDate.of(2026, 7, 8), today, us))
        assertEquals("Mar 15", dayLabel(LocalDate.of(2026, 3, 15), today, us))
        assertEquals("Jan 5", dayLabel(LocalDate.of(2026, 1, 5), today, us))
        assertEquals("Mar 15, 2025", dayLabel(LocalDate.of(2025, 3, 15), today, us))
        assertEquals("Dec 30, 2025", dayLabel(LocalDate.of(2025, 12, 30), today, us))
    }

    // ---------------------------------------------------------------- the day header

    /** [older] null is an unloaded slot; absent is nothing older at all. */
    private fun day(item: CachedMessage, vararg older: CachedMessage?) =
        decorate(item, listOf(item) + older, 0, unreadBoundaryId = null, today = today, zone = jerusalem, locale = us)

    @Test
    fun `a day change against a loaded older neighbour opens the day`() {
        val d = day(
            msg("b", "2026-07-12T08:00:00Z"),
            msg("a", "2026-07-10T09:00:00Z"),
        )
        assertEquals("Today", d.dayLabel)
        assertEquals(LocalDate.of(2026, 7, 12).toEpochDay(), d.epochDay)
    }

    @Test
    fun `the same day as the loaded older neighbour carries no header`() {
        val d = day(
            msg("b", "2026-07-12T08:00:00Z"),
            msg("a", "2026-07-12T07:00:00Z"),
        )
        assertNull(d.dayLabel)
        assertFalse(d.hasHeader)
    }

    /** A header against an unknown neighbour would show a date break that vanishes on load. */
    @Test
    fun `a header waits while the older neighbour is a placeholder`() {
        val d = day(msg("b", "2026-07-12T08:00:00Z"), null)
        assertNull(d.dayLabel)
        // The day itself is still known: the sticky pill reads it.
        assertEquals(LocalDate.of(2026, 7, 12).toEpochDay(), d.epochDay)
    }

    @Test
    fun `the oldest message in the cache opens its day unconditionally`() {
        val d = day(msg("a", "2026-07-10T09:00:00Z"))
        assertEquals("Jul 10", d.dayLabel)
    }

    /** It still renders — an unreadable timestamp is not a reason to hide what somebody said. */
    @Test
    fun `an unparseable created_at carries no day header and no day`() {
        val d = day(msg("a", ""))
        assertNull(d.dayLabel)
        assertNull(d.epochDay)
    }

    @Test
    fun `an unparseable older neighbour reads as a day change`() {
        val d = day(msg("b", "2026-07-12T08:00:00Z"), msg("a", ""))
        assertEquals("Today", d.dayLabel)
    }

    /** The bucket is the reader's zone: 01:30 local belongs to the new day even at 22:30 UTC. */
    @Test
    fun `the header day is the local day`() {
        val d = day(
            msg("b", "2026-07-11T22:30:00Z"),
            msg("a", "2026-07-11T10:00:00Z"),
        )
        assertEquals("Today", d.dayLabel)
    }

    // ---------------------------------------------------------------- the unread header

    private fun unread(item: CachedMessage, boundary: Int?) =
        decorate(item, listOf(item, null), 0, boundary, today, jerusalem, us)

    @Test
    fun `only the boundary message carries the unread band`() {
        val first = msg("new1", "2026-07-12T08:10:00Z", serverId = 30)
        val second = msg("new2", "2026-07-12T08:15:00Z", serverId = 40)
        assertTrue(unread(first, 30).unreadHeader)
        assertFalse(unread(second, 30).unreadHeader)
        assertFalse(unread(first, null).unreadHeader)
    }

    /** Waiting on the older neighbour is for the day header; the band names a message already. */
    @Test
    fun `the unread band does not wait for a placeholder neighbour`() {
        assertTrue(unread(msg("new", "2026-07-12T08:10:00Z", serverId = 30), 30).unreadHeader)
    }

    @Test
    fun `when the first unread opens a new day both headers ride on it, day first`() {
        val new = msg("new", "2026-07-12T08:00:00Z", serverId = 20)
        val d = decorate(
            new, listOf(new, msg("read", "2026-07-11T08:00:00Z", serverId = 10)), 0,
            unreadBoundaryId = 20, today = today, zone = jerusalem, locale = us,
        )
        assertEquals("Today", d.dayLabel)
        assertTrue(d.unreadHeader)
    }

    // ---------------------------------------------------------------- where the band goes

    private fun boundary(snapshot: Int?, vararg newestFirst: CachedMessage) =
        unreadBoundaryId(newestFirst.toList(), snapshot)

    @Test
    fun `the band goes on the oldest message newer than the snapshot`() {
        val id = boundary(
            20,
            msg("new2", "2026-07-12T08:15:00Z", serverId = 40),
            msg("new1", "2026-07-12T08:10:00Z", serverId = 30),
            msg("read2", "2026-07-12T08:05:00Z", serverId = 20),
            msg("read1", "2026-07-12T08:00:00Z", serverId = 10),
        )
        assertEquals(30, id)
    }

    @Test
    fun `no band when every message is at or below the snapshot`() {
        assertNull(
            boundary(
                20,
                msg("b", "2026-07-12T08:05:00Z", serverId = 20),
                msg("a", "2026-07-12T08:00:00Z", serverId = 10),
            ),
        )
    }

    @Test
    fun `a null snapshot yields no band`() {
        assertNull(boundary(null, msg("a", "2026-07-12T08:00:00Z", serverId = 10)))
    }

    /** Unsent rows carry no serverId, are never "unread", and never take the band. */
    @Test
    fun `the band lands on the first synced unread, never on a newer unsent row`() {
        val id = boundary(
            10,
            msg("unsent", "2026-07-12T08:10:00Z", serverId = null),
            msg("new", "2026-07-12T08:05:00Z", serverId = 20),
            msg("read", "2026-07-12T08:00:00Z", serverId = 10),
        )
        assertEquals(20, id)
    }

    /** Only a received message can be unread: the user's own newer message never takes the band. */
    @Test
    fun `the band never lands on the user's own newer message`() {
        val id = boundary(
            10,
            msg("reply", "2026-07-12T08:10:00Z", role = "assistant", serverId = 30),
            msg("mine", "2026-07-12T08:05:00Z", role = "user", serverId = 20),
            msg("read", "2026-07-12T08:00:00Z", serverId = 10),
        )
        assertEquals(30, id)
    }

    /**
     * Far behind: the snapshot is older than the oldest loaded row, so the true first-unread has
     * not been paged in yet. Withhold the band rather than pin it to the oldest loaded message,
     * where it would jump upward as backfill arrives.
     */
    @Test
    fun `no band until the read mark is loaded - an all-unread window is withheld`() {
        assertNull(
            boundary(
                5,
                msg("b", "2026-07-12T08:05:00Z", serverId = 20),
                msg("a", "2026-07-12T08:00:00Z", serverId = 10),
            ),
        )
    }

    @Test
    fun `an unloaded slot carries no header`() {
        assertFalse(headerAt(listOf(msg("a", "2026-07-12T08:00:00Z"), null), 1, null, today, jerusalem))
        assertTrue(headerAt(listOf(msg("a", "2026-07-12T08:00:00Z")), 0, null, today, jerusalem))
    }

    // ---------------------------------------------------------------- selection runs

    private fun selected(id: Long, serverId: Int) = CachedMessage(
        localId = id, serverId = serverId, clientMsgId = null, role = "assistant", text = "m$id",
        createdAt = "2026-07-12T08:00:00Z", sendState = SendState.SENT.name,
    )

    @Test
    fun `adjacent selected messages bridge into one run`() {
        val items = listOf(selected(3, 103), selected(2, 102), selected(1, 101))
        val edges = runEdges(items, setOf(1L, 2L, 3L)) { false }
        assertEquals(RunEdges(mergeAbove = true, mergeBelow = false), edges[3L])
        assertEquals(RunEdges(mergeAbove = true, mergeBelow = true), edges[2L])
        assertEquals(RunEdges(mergeAbove = false, mergeBelow = true), edges[1L])
    }

    /** The header of message 2 sits between 2 and its older neighbour 1. */
    @Test
    fun `a header between two selected messages breaks the run`() {
        val items = listOf(selected(3, 103), selected(2, 102), selected(1, 101))
        val edges = runEdges(items, setOf(1L, 2L, 3L)) { index -> index == 1 }
        assertEquals(RunEdges(mergeAbove = true, mergeBelow = false), edges[3L])
        assertEquals(RunEdges(mergeAbove = false, mergeBelow = true), edges[2L])
        assertEquals(RunEdges(mergeAbove = false, mergeBelow = false), edges[1L])
    }

    @Test
    fun `an unloaded slot breaks the run on both sides`() {
        val items = listOf(selected(3, 103), null, selected(1, 101))
        val edges = runEdges(items, setOf(1L, 3L)) { false }
        assertEquals(RunEdges(mergeAbove = false, mergeBelow = false), edges[3L])
        assertEquals(RunEdges(mergeAbove = false, mergeBelow = false), edges[1L])
    }

    @Test
    fun `no selection has no edges`() {
        assertEquals(emptyMap<Long, RunEdges>(), runEdges(listOf(selected(1, 101)), emptySet()) { false })
    }

    // ---------------------------------------------------------------- the landing's wait

    /** After a walk the cache holds the target before the list has grown to cover it; a
     * position past the list's end must read as "not yet", or the landing settles on the old,
     * shorter list and scrolls to its end. */
    @Test
    fun `a position the list does not yet cover is not loaded`() {
        val target = msg("target", "2025-12-21T12:30:00Z", serverId = 1000)
        assertNull(loadedSlot(listOf(msg("a", "2026-01-01T00:00:00Z", serverId = 2000)), 3))
        assertNull(loadedSlot(listOf(null, null, null, null), 3))
        assertEquals(target, loadedSlot(listOf(null, null, null, target), 3))
    }
}
