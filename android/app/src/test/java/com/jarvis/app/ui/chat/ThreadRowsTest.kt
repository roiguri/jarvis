package com.jarvis.app.ui.chat

import com.jarvis.app.data.cache.CachedMessage
import com.jarvis.app.data.cache.SendState
import org.junit.Assert.assertEquals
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

    private fun labels(rows: List<ThreadRow>) =
        rows.filterIsInstance<ThreadRow.DayDivider>().map { it.label }

    private fun kinds(rows: List<ThreadRow>) = rows.map {
        when (it) {
            is ThreadRow.DayDivider -> "day:${it.label}"
            is ThreadRow.UnreadDivider -> "unread(${it.count})"
            is ThreadRow.Message -> "msg:${it.message.text}"
        }
    }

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

    @Test
    fun `today, yesterday, then dates`() {
        assertEquals("Today", dayLabel(LocalDate.of(2026, 7, 12), today, us))
        assertEquals("Yesterday", dayLabel(LocalDate.of(2026, 7, 11), today, us))
        assertEquals("Jul 10", dayLabel(LocalDate.of(2026, 7, 10), today, us))
        assertEquals("Mar 15", dayLabel(LocalDate.of(2026, 3, 15), today, us))
    }

    /** No weekday tier, on purpose: "Wednesday" cannot say whether it means 3 days or 10. */
    @Test
    fun `a day earlier this week is a date, not a weekday name`() {
        assertEquals("Jul 8", dayLabel(LocalDate.of(2026, 7, 8), today, us))
    }

    @Test
    fun `a previous year carries its year`() {
        assertEquals("Mar 15, 2025", dayLabel(LocalDate.of(2025, 3, 15), today, us))
    }

    /** The year is dropped for the CURRENT year only — never merely because it repeats. */
    @Test
    fun `december and january across a new year are told apart`() {
        val jan = LocalDate.of(2026, 1, 5)
        val dec = LocalDate.of(2025, 12, 30)
        assertEquals("Jan 5", dayLabel(jan, today, us))
        assertEquals("Dec 30, 2025", dayLabel(dec, today, us))
    }

    // ---------------------------------------------------------------- the rows

    @Test
    fun `a divider is inserted above the first message of each day`() {
        val rows = buildThreadRows(
            listOf(
                msg("a", "2026-07-10T09:00:00Z"),
                msg("b", "2026-07-10T10:00:00Z"),
                msg("c", "2026-07-12T08:00:00Z"),
            ),
            today, jerusalem, us,
        )

        assertEquals(
            listOf("day", "msg:a", "msg:b", "day", "msg:c"),
            rows.map { if (it is ThreadRow.DayDivider) "day" else "msg:${(it as ThreadRow.Message).message.text}" },
        )
        assertEquals(listOf("Jul 10", "Today"), labels(rows))
    }

    /** Natural order, oldest first. The screen reverses the whole list exactly once. */
    @Test
    fun `rows are built oldest-first, so the divider PRECEDES its day`() {
        val rows = buildThreadRows(listOf(msg("a", "2026-07-12T08:00:00Z")), today, jerusalem, us)
        assertEquals(ThreadRow.DayDivider(LocalDate.of(2026, 7, 12).toEpochDay(), "Today"), rows[0])
        assertEquals("a", (rows[1] as ThreadRow.Message).message.text)
    }

    @Test
    fun `one day of messages gets exactly one divider`() {
        val rows = buildThreadRows(
            (1..5).map { msg("m$it", "2026-07-12T0$it:00:00Z") },
            today, jerusalem, us,
        )
        assertEquals(1, rows.filterIsInstance<ThreadRow.DayDivider>().size)
    }

    /**
     * A message whose time we cannot read still RENDERS — it just gets no divider. An
     * unparseable timestamp is not a reason to hide what somebody said.
     */
    @Test
    fun `an unparseable created_at yields a message with no divider`() {
        val rows = buildThreadRows(listOf(msg("a", "")), today, jerusalem, us)
        assertEquals(1, rows.size)
        assertEquals("a", (rows[0] as ThreadRow.Message).message.text)
    }

    @Test
    fun `an empty thread has no rows at all`() {
        assertEquals(emptyList<ThreadRow>(), buildThreadRows(emptyList(), today, jerusalem, us))
    }

    // ---------------------------------------------------------------- the unread divider

    @Test
    fun `the unread divider sits above the first message newer than the snapshot`() {
        val rows = buildThreadRows(
            listOf(
                msg("read1", "2026-07-12T08:00:00Z", serverId = 10),
                msg("read2", "2026-07-12T08:05:00Z", serverId = 20),
                msg("new1", "2026-07-12T08:10:00Z", serverId = 30),
                msg("new2", "2026-07-12T08:15:00Z", serverId = 40),
            ),
            today, jerusalem, us, readSnapshot = 20,
        )
        assertEquals(
            listOf("day:Today", "msg:read1", "msg:read2", "unread(2)", "msg:new1", "msg:new2"),
            kinds(rows),
        )
    }

    @Test
    fun `no unread divider when every message is at or below the snapshot`() {
        val rows = buildThreadRows(
            listOf(
                msg("a", "2026-07-12T08:00:00Z", serverId = 10),
                msg("b", "2026-07-12T08:05:00Z", serverId = 20),
            ),
            today, jerusalem, us, readSnapshot = 20,
        )
        assertEquals(0, rows.filterIsInstance<ThreadRow.UnreadDivider>().size)
    }

    @Test
    fun `a null snapshot yields no unread divider`() {
        val rows = buildThreadRows(
            listOf(msg("a", "2026-07-12T08:00:00Z", serverId = 10)),
            today, jerusalem, us,
        )
        assertEquals(0, rows.filterIsInstance<ThreadRow.UnreadDivider>().size)
    }

    /** Day boundary above (older), unread boundary directly above the first unread message. */
    @Test
    fun `when the first unread opens a new day, the day divider sits above the unread divider`() {
        val rows = buildThreadRows(
            listOf(
                msg("read", "2026-07-11T08:00:00Z", serverId = 10), // Yesterday, read
                msg("new", "2026-07-12T08:00:00Z", serverId = 20),  // Today, first unread
            ),
            today, jerusalem, us, readSnapshot = 10,
        )
        assertEquals(
            listOf("day:Yesterday", "msg:read", "day:Today", "unread(1)", "msg:new"),
            kinds(rows),
        )
    }

    /** Unsent rows carry no serverId, are never "unread", and never take the divider above them. */
    @Test
    fun `the divider lands above the first synced unread, never above a newer unsent row`() {
        val rows = buildThreadRows(
            listOf(
                msg("read", "2026-07-12T08:00:00Z", serverId = 10),
                msg("new", "2026-07-12T08:05:00Z", serverId = 20),
                msg("unsent", "2026-07-12T08:10:00Z", serverId = null),
            ),
            today, jerusalem, us, readSnapshot = 10,
        )
        assertEquals(
            listOf("day:Today", "msg:read", "unread(1)", "msg:new", "msg:unsent"),
            kinds(rows),
        )
    }

    /**
     * The user's own message, acked with a serverId newer than the snapshot, must not pull the
     * divider above it — only a received message can be unread. It renders on the READ side,
     * above the divider, and the divider sits above the first message actually received.
     */
    @Test
    fun `the divider never lands above the user's own newer message`() {
        val rows = buildThreadRows(
            listOf(
                msg("read", "2026-07-12T08:00:00Z", serverId = 10),
                msg("mine", "2026-07-12T08:05:00Z", role = "user", serverId = 20),
                msg("reply", "2026-07-12T08:10:00Z", role = "assistant", serverId = 30),
            ),
            today, jerusalem, us, readSnapshot = 10,
        )
        assertEquals(
            listOf("day:Today", "msg:read", "msg:mine", "unread(1)", "msg:reply"),
            kinds(rows),
        )
    }

    /**
     * Far behind: the snapshot is older than the oldest loaded row, so the true first-unread has
     * not been paged in yet. Suppress the divider rather than pin it to the top of the window,
     * where it would jump upward as backfill arrives.
     */
    @Test
    fun `no divider until the read mark is loaded — an all-unread window is suppressed`() {
        val rows = buildThreadRows(
            listOf(
                msg("a", "2026-07-12T08:00:00Z", serverId = 10),
                msg("b", "2026-07-12T08:05:00Z", serverId = 20),
            ),
            today, jerusalem, us, readSnapshot = 5,
        )
        assertEquals(0, rows.filterIsInstance<ThreadRow.UnreadDivider>().size)
    }
}
