package com.jarvis.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The read policy in isolation — no Compose runtime, no Room, no Paging, no platform clock
 * underneath it. Exercises the four landing verdicts, the advance-on-read guard, the
 * foreground-return visit gate (and the position it carries) and the unread predicate directly
 * against plain data.
 */
class ReadSessionTest {

    // ---------------------------------------------------------------- decideLanding

    @Test
    fun `left scrolled up in history keeps position, regardless of the divider or unread state`() {
        val verdict = ReadSession().decideLanding(
            dividerIndex = 3,
            caughtUp = true,
            rowsLoaded = true,
            unreadNow = 5,
            hasReadAnchor = true,
            leftAtBottom = false,
        )
        assertEquals(LandingVerdict.KeepPosition, verdict)
    }

    /** The position check wins even over a decided divider — there is nothing to move to once
     * the reader left scrolled up, so nothing else here is worth waiting on either. */
    @Test
    fun `left scrolled up in history keeps position even before catch-up or rows are loaded`() {
        val verdict = ReadSession().decideLanding(
            dividerIndex = -1,
            caughtUp = false,
            rowsLoaded = false,
            unreadNow = 0,
            hasReadAnchor = false,
            leftAtBottom = false,
        )
        assertEquals(LandingVerdict.KeepPosition, verdict)
    }

    @Test
    fun `a loaded divider lands one row above it, the oldest unread`() {
        val verdict = ReadSession().decideLanding(
            dividerIndex = 5,
            caughtUp = false,
            rowsLoaded = true,
            unreadNow = 3,
            hasReadAnchor = true,
            leftAtBottom = true,
        )
        assertEquals(LandingVerdict.AtDivider(4), verdict)
    }

    /**
     * The divider takes priority over every other input — it means the merge and Paging have
     * both already caught up, so there is nothing left to wait on. `dividerIndex = 1` here, not
     * 0: `buildThreadRows` only ever places the divider directly above a first-unread message, so
     * a present divider is never the very first row — see [ReadSession.decideLanding]'s own doc.
     */
    @Test
    fun `a loaded divider wins regardless of caughtUp or unread`() {
        val verdict = ReadSession().decideLanding(
            dividerIndex = 1,
            caughtUp = false,
            rowsLoaded = true,
            unreadNow = 0,
            hasReadAnchor = false,
            leftAtBottom = true,
        )
        assertEquals(LandingVerdict.AtDivider(0), verdict)
    }

    @Test
    fun `caught up with zero unread lands at the bottom, unforced by default`() {
        val verdict = ReadSession().decideLanding(
            dividerIndex = -1,
            caughtUp = true,
            rowsLoaded = true,
            unreadNow = 0,
            hasReadAnchor = false,
            leftAtBottom = true,
        )
        assertEquals(LandingVerdict.AtBottom(forced = false), verdict)
    }

    /** A fresh account: unread is genuinely present, but no read anchor is loaded to prove the
     * boundary, so `buildThreadRows` suppresses the divider forever. There is no history above
     * the unread run to land on top of, so the bottom is the only sane spot. */
    @Test
    fun `caught up with unread but no read anchor still lands at the bottom`() {
        val verdict = ReadSession().decideLanding(
            dividerIndex = -1,
            caughtUp = true,
            rowsLoaded = true,
            unreadNow = 4,
            hasReadAnchor = false,
            leftAtBottom = true,
        )
        assertEquals(LandingVerdict.AtBottom(forced = false), verdict)
    }

    /** §6c's override (a notification tap): the caller passes `forced = true`, and it rides
     * straight through into the verdict — this is the bit `ChatScreen`'s own AtBottom branch
     * reads to decide whether the viewport needs moving, not merely confirming. */
    @Test
    fun `a forced landing at the bottom carries the forced flag through`() {
        val verdict = ReadSession().decideLanding(
            dividerIndex = -1,
            caughtUp = true,
            rowsLoaded = true,
            unreadNow = 0,
            hasReadAnchor = false,
            leftAtBottom = true,
            forced = true,
        )
        assertEquals(LandingVerdict.AtBottom(forced = true), verdict)
    }

    /** `forced` only ever reaches [LandingVerdict.AtBottom] — a loaded divider wins regardless,
     * and `AtDivider` already scrolls on its own, so nothing here needs to know it was forced. */
    @Test
    fun `forced has no effect once a divider is loaded`() {
        val verdict = ReadSession().decideLanding(
            dividerIndex = 5,
            caughtUp = true,
            rowsLoaded = true,
            unreadNow = 3,
            hasReadAnchor = true,
            leftAtBottom = true,
            forced = true,
        )
        assertEquals(LandingVerdict.AtDivider(4), verdict)
    }

    /** Caught up, unread present, AND a read anchor is loaded — the boundary is provable but
     * Paging has not rebuilt the divider row into the snapshot yet. Waiting is correct here: it
     * cannot strand forever, because a read anchor loaded means the divider WILL appear. */
    @Test
    fun `caught up with unread and a read anchor loaded waits for the divider row`() {
        val verdict = ReadSession().decideLanding(
            dividerIndex = -1,
            caughtUp = true,
            rowsLoaded = true,
            unreadNow = 4,
            hasReadAnchor = true,
            leftAtBottom = true,
        )
        assertEquals(LandingVerdict.Wait, verdict)
    }

    @Test
    fun `not yet caught up waits`() {
        val verdict = ReadSession().decideLanding(
            dividerIndex = -1,
            caughtUp = false,
            rowsLoaded = true,
            unreadNow = 0,
            hasReadAnchor = false,
            leftAtBottom = true,
        )
        assertEquals(LandingVerdict.Wait, verdict)
    }

    @Test
    fun `no rows loaded waits even once caught up`() {
        val verdict = ReadSession().decideLanding(
            dividerIndex = -1,
            caughtUp = true,
            rowsLoaded = false,
            unreadNow = 0,
            hasReadAnchor = false,
            leftAtBottom = true,
        )
        assertEquals(LandingVerdict.Wait, verdict)
    }

    // ---------------------------------------------------------------- advance

    @Test
    fun `the first real id always advances`() {
        assertEquals(10, ReadSession().advance(10))
    }

    @Test
    fun `null never advances`() {
        assertNull(ReadSession().advance(null))
    }

    @Test
    fun `a strictly greater id advances again`() {
        val session = ReadSession()
        session.advance(10)
        assertEquals(20, session.advance(20))
    }

    /** The cache's own write is already monotonic and safe to repeat — this guard exists only to
     * spare the redundant call, not to protect correctness. */
    @Test
    fun `a repeated id does not re-advance`() {
        val session = ReadSession()
        session.advance(10)
        assertNull(session.advance(10))
    }

    @Test
    fun `a smaller id — a scroll back up — does not rewind the guard`() {
        val session = ReadSession()
        session.advance(20)
        assertNull(session.advance(10))
        // The guard still remembers 20 — a later id greater than 20 still advances.
        assertEquals(21, session.advance(21))
    }

    // ---------------------------------------------------------------- onForegroundReturn

    @Test
    fun `the very first foregrounding is always a visit, reading as left from the bottom`() {
        val verdict = ReadSession().onForegroundReturn()
        assertEquals(ForegroundReturn.Visit(leftAtBottom = true), verdict)
    }

    /** No elapsed time is measured any more (§6c) — any real pause, however brief, is a genuine
     * return. Only a configuration change ([onBackground]'s own `isConfigChange`) is not. */
    @Test
    fun `a real pause is always a visit, however brief`() {
        val session = ReadSession()
        session.onForegroundReturn() // consumes the first-ever visit
        session.onBackground(isConfigChange = false, wasAtBottom = true)
        assertEquals(ForegroundReturn.Visit(leftAtBottom = true), session.onForegroundReturn())
    }

    /** A configuration change books no pause at all — the next foreground holds position
     * regardless of anything else, since nothing here can tell it apart from the same visit
     * still going. */
    @Test
    fun `a configuration change is never a visit`() {
        val session = ReadSession()
        session.onForegroundReturn()
        session.onBackground(isConfigChange = true, wasAtBottom = false)
        assertEquals(ForegroundReturn.NotAVisit, session.onForegroundReturn())
    }

    @Test
    fun `a visit left from the bottom carries true`() {
        val session = ReadSession()
        session.onForegroundReturn()
        session.onBackground(isConfigChange = false, wasAtBottom = true)
        assertEquals(ForegroundReturn.Visit(leftAtBottom = true), session.onForegroundReturn())
    }

    @Test
    fun `a visit left scrolled up in history carries false`() {
        val session = ReadSession()
        session.onForegroundReturn()
        session.onBackground(isConfigChange = false, wasAtBottom = false)
        assertEquals(ForegroundReturn.Visit(leftAtBottom = false), session.onForegroundReturn())
    }

    /** A real background sitting BEFORE an unrelated later configuration change must still be
     * honoured by the NEXT genuine return — the config change must not erase it, or smuggle its
     * own (irrelevant) position in either. Not a sequence `ChatScreen` produces today (a rotation
     * is not preceded by an un-consumed real pause), but the guard is worth pinning down directly
     * rather than trusting it falls out of the others. */
    @Test
    fun `a real pause's position still counts after a later configuration change`() {
        val session = ReadSession()
        session.onForegroundReturn()
        session.onBackground(isConfigChange = false, wasAtBottom = false)
        session.onBackground(isConfigChange = true, wasAtBottom = true)
        assertEquals(ForegroundReturn.Visit(leftAtBottom = false), session.onForegroundReturn())
    }

    /** Each visit books its own position independently — an earlier visit's booking never
     * survives into the next one's own [onBackground] call. */
    @Test
    fun `consecutive visits each carry their own booked position`() {
        val session = ReadSession()
        session.onForegroundReturn()
        session.onBackground(isConfigChange = false, wasAtBottom = false)
        assertEquals(ForegroundReturn.Visit(leftAtBottom = false), session.onForegroundReturn())
        session.onBackground(isConfigChange = false, wasAtBottom = true)
        assertEquals(ForegroundReturn.Visit(leftAtBottom = true), session.onForegroundReturn())
    }

    // ---------------------------------------------------------------- onHistoryRebuilt

    /** The guard the rebuild resets is the one [advance] itself calls "spared", not "protected" —
     * see that guard's own doc — but a rewrite makes it actively wrong: every id it held a ceiling
     * against no longer exists once ids restart from 1. */
    @Test
    fun `a rebuild lets a smaller id advance again`() {
        val session = ReadSession()
        session.advance(500) // a pre-rebuild high-water mark
        session.onHistoryRebuilt()
        assertEquals(1, session.advance(1))
    }

    /** [onHistoryRebuilt] touches only the advance guard — the pause/return tracking is a
     * foreground-lifecycle concern a rewrite has nothing to do with, and must not be disturbed by
     * one arriving mid-visit. */
    @Test
    fun `a rebuild does not disturb the foreground-return gate`() {
        val session = ReadSession()
        session.onForegroundReturn() // consumes the first-ever visit
        session.onHistoryRebuilt()
        session.onBackground(isConfigChange = true, wasAtBottom = false)
        assertEquals(ForegroundReturn.NotAVisit, session.onForegroundReturn())
    }

    // ---------------------------------------------------------------- isUnread

    @Test
    fun `newer than the cursor and not the reader's own is unread`() {
        assertTrue(ReadSession.isUnread(serverId = 5, role = "assistant", cursor = 4))
    }

    @Test
    fun `at or below the cursor is not unread`() {
        assertFalse(ReadSession.isUnread(serverId = 4, role = "assistant", cursor = 4))
        assertFalse(ReadSession.isUnread(serverId = 3, role = "assistant", cursor = 4))
    }

    @Test
    fun `the reader's own row is never unread, however new`() {
        assertFalse(ReadSession.isUnread(serverId = 5, role = "user", cursor = 4))
    }

    @Test
    fun `an unsent row — no serverId — is never unread`() {
        assertFalse(ReadSession.isUnread(serverId = null, role = "assistant", cursor = 4))
    }
}
