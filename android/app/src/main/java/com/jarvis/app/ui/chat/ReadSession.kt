package com.jarvis.app.ui.chat

/**
 * The read policy for one visit: where the chat should open, and when the read cursor may
 * advance as the reader scrolls. Plain Kotlin over plain data — no Compose runtime, no Room, no
 * Paging — so the policy stays callable from outside a composition (a notification's mark-read,
 * a jump-to-message). `ChatScreen` only reports what is loaded and what is visible; this decides
 * what that means. Owned by `ChatViewModel`, one instance per visit.
 */
class ReadSession {

    /** The highest serverId this visit has already advanced the read cursor to. Guards
     * [advance] against resubmitting a value the cache has already seen — the cache's own write
     * is monotonic and safe to repeat, so this only spares the redundant call, never anything the
     * write itself depends on. No real serverId is ever 0 (architecture), so a fresh visit's
     * first advance always passes. */
    private var advancedTo = 0

    /**
     * The open-position verdict (chat.md "Advance-on-read follows the reader down; open lands
     * the oldest unread at the bottom").
     *
     * Two things race at entry: Paging's own load of the cached rows, and the SSE catch-up that
     * pulls in anything newer — the unread that decide the landing usually arrive through the
     * catch-up, not Paging's load. So the verdict keys on [caughtUp] (this visit's catch-up is
     * done) and [unreadNow] (the Room-backed count, which the catch-up's merge updates ahead of
     * Paging's reload), not on Paging's own load state:
     *
     * - [dividerIndex] (the unread divider's row index in the rendered list, or -1 if it is not
     *   loaded) present → land at the row directly above it, the oldest unread message — the
     *   merge and Paging have both caught up. `buildThreadRows` only ever places the divider
     *   directly above a first-unread message, so a present [dividerIndex] is always >= 1 in the
     *   reversed list — `AtDivider.index` never goes negative.
     * - caught up, [rowsLoaded], and either [unreadNow] is 0 or no read anchor is loaded to prove
     *   the boundary ([hasReadAnchor] mirrors `buildThreadRows`'s own suppression rule — e.g. a
     *   fresh account where the snapshot is 0 and nothing can ever be "<= 0") → land at the
     *   bottom. A suppressed divider with unread genuinely present is not a reason to wait
     *   forever: there is no history above the unread run to land on top of, so the bottom is the
     *   only sane spot, same as the true zero-unread case.
     * - otherwise → wait. Paging is still rebuilding the divider row, or the catch-up has not
     *   landed yet — waiting forever here would be wrong only in the suppressed-divider case
     *   above, which is exactly why that case is carved out rather than folded into "wait".
     *
     * Stateless: it is the caller's job to ask only once per visit — `ChatScreen`'s own
     * `hasLanded` gate — so a verdict already acted on is never reconsidered.
     */
    fun decideLanding(
        dividerIndex: Int,
        caughtUp: Boolean,
        rowsLoaded: Boolean,
        unreadNow: Int,
        hasReadAnchor: Boolean,
    ): LandingVerdict = when {
        dividerIndex >= 0 -> LandingVerdict.AtDivider(dividerIndex - 1)
        caughtUp && rowsLoaded && (unreadNow == 0 || !hasReadAnchor) -> LandingVerdict.AtBottom
        else -> LandingVerdict.Wait
    }

    /**
     * The advance-on-read guard (§6c). [serverId] is the newest-visible message's own id that the
     * hub has seen — the caller has already filtered out unsent rows, which are never unread and
     * can never be a read-cursor value — or null while nothing visible qualifies yet.
     *
     * Returns [serverId] back only the first time it strictly exceeds what this visit has already
     * advanced to; a caller writes the cursor only on a non-null result. A repeat of the same
     * value, or a smaller one from a scroll back up, both return null — the cache's own monotonic
     * write would refuse a smaller value anyway, but this spares the call (and the read-state
     * churn) a decrease would otherwise fire on every notch.
     */
    fun advance(serverId: Int?): Int? {
        if (serverId == null || serverId <= advancedTo) return null
        advancedTo = serverId
        return serverId
    }
}

/** [ReadSession.decideLanding]'s own answer. */
sealed interface LandingVerdict {
    /** Land at [index] in the rendered (reversed) list — the oldest unread message. */
    data class AtDivider(val index: Int) : LandingVerdict

    /** Land at the bottom — nothing unread, or the boundary can never be proven from what is
     * loaded. */
    data object AtBottom : LandingVerdict

    /** Not yet — wait for the next emission. */
    data object Wait : LandingVerdict
}
