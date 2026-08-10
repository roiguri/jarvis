package com.jarvis.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The read policy in isolation — no Compose runtime, no Room, no Paging underneath it. Exercises
 * the three landing verdicts and the advance-on-read guard directly against plain data.
 */
class ReadSessionTest {

    // ---------------------------------------------------------------- decideLanding

    @Test
    fun `a loaded divider lands one row above it, the oldest unread`() {
        val verdict = ReadSession().decideLanding(
            dividerIndex = 5,
            caughtUp = false,
            rowsLoaded = true,
            unreadNow = 3,
            hasReadAnchor = true,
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
        )
        assertEquals(LandingVerdict.AtDivider(0), verdict)
    }

    @Test
    fun `caught up with zero unread lands at the bottom`() {
        val verdict = ReadSession().decideLanding(
            dividerIndex = -1,
            caughtUp = true,
            rowsLoaded = true,
            unreadNow = 0,
            hasReadAnchor = false,
        )
        assertEquals(LandingVerdict.AtBottom, verdict)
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
        )
        assertEquals(LandingVerdict.AtBottom, verdict)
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
}
