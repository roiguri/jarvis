package com.jarvis.app.ui.chat

/**
 * The read policy across every visit: where the chat should open, when the read cursor may
 * advance as the reader scrolls, and whether a return to the foreground is a new visit at all
 * (§6c). Plain Kotlin over plain data — no Compose runtime, no Room, no Paging, no platform clock
 * at all — so the policy stays callable from outside a composition (a notification's mark-read, a
 * jump-to-message). `ChatScreen` only reports what is loaded and what is visible; this decides
 * what that means. Owned by `ChatViewModel`, one instance for the ViewModel's whole life — a visit
 * is a boundary this session tracks internally ([onForegroundReturn]), not a reason to build a new
 * one.
 */
class ReadSession {

    /** The highest serverId this session has already advanced the read cursor to. Guards
     * [advance] against resubmitting a value the cache has already seen — the cache's own write
     * is monotonic and safe to repeat, so this only spares the redundant call, never anything the
     * write itself depends on. No real serverId is ever 0 (architecture), so the first advance
     * ever always passes. Deliberately NOT reset between visits ([onForegroundReturn]) — an older
     * visit's advance is still a write the cache has already seen, so there is nothing to spare by
     * forgetting it. It IS reset by [onHistoryRebuilt] — a rewrite is the one event that makes a
     * held ceiling actively wrong rather than merely redundant, since every id it once guarded no
     * longer exists. */
    private var advancedTo = 0

    /**
     * The open-position verdict (chat.md "Advance-on-read follows the reader down; open lands
     * the oldest unread at the bottom").
     *
     * [leftAtBottom] is checked first and decides everything else: §6c keys whether a return
     * moves the reader on where they left from, never on how long they were gone. `false` — the
     * reader left scrolled up in history — always answers [LandingVerdict.KeepPosition],
     * regardless of what the divider or the catch-up state say: there is nothing to move to, so
     * nothing below this line is worth waiting on. `true` — left from the bottom, or there is no
     * "left from" yet to honour (the very first visit, or a rebuild the caller deliberately feeds
     * `true` for — see [ForegroundReturn] and `ChatViewModel.onHistoryRebuilt`) — falls through to
     * the ordinary divider-or-bottom decision:
     *
     * Two things race at entry: Paging's own load of the cached rows, and the SSE catch-up that
     * pulls in anything newer — the unread that decide the landing usually arrive through the
     * catch-up, not Paging's load. So the verdict keys on [caughtUp] (this visit's catch-up is
     * done) and [unreadNow] — which the caller must read **fresh from the cache at decision
     * time**, never from a collected copy: a copy lags [caughtUp] by a requery hop and still
     * reads the previous visit's zero in exactly the frame a foreground return decides, which is
     * this branch's own land-at-the-bottom answer. [caughtUp] is set only after the merge
     * completes, so a read made after seeing it true is post-merge by construction. Not keyed on
     * Paging's own load state either way:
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
     * [forced] rides along into [LandingVerdict.AtBottom] only — it says nothing about whether
     * the verdict itself is reached, only what the caller must do once it is. §6c's override (a
     * notification tap) sets [leftAtBottom] to `true` regardless of where the reader actually
     * left from, which is enough on its own for [LandingVerdict.AtDivider] (it already scrolls,
     * unread or not) and for the ordinary bottom-landing callers (a fresh visit or a genuine
     * return that really did leave at the bottom, where the viewport is already there and a
     * scroll would be a no-op at best). It is NOT enough for a forced [LandingVerdict.AtBottom]
     * with the viewport left somewhere else entirely: nothing about `leftAtBottom` alone tells
     * the caller the position needs correcting rather than merely confirming. [forced] is that
     * missing bit, read only by the caller's own bottom-landing branch, and it must default to
     * `false` — an unforced landing that scrolled unconditionally could yank a reader who
     * scrolled up mid-catch-up, exactly the class of jump `M17.3` exists to prevent.
     *
     * Stateless: it is the caller's job to ask only once per visit — `ChatViewModel`'s own
     * `hasLanded` flag, reset on every genuine [onForegroundReturn] — so a verdict already acted
     * on is never reconsidered until the next visit actually begins.
     */
    fun decideLanding(
        dividerIndex: Int,
        caughtUp: Boolean,
        rowsLoaded: Boolean,
        unreadNow: Int,
        hasReadAnchor: Boolean,
        leftAtBottom: Boolean,
        forced: Boolean = false,
    ): LandingVerdict = when {
        !leftAtBottom -> LandingVerdict.KeepPosition
        dividerIndex >= 0 -> LandingVerdict.AtDivider(dividerIndex - 1)
        caughtUp && rowsLoaded && (unreadNow == 0 || !hasReadAnchor) -> LandingVerdict.AtBottom(forced)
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

    /** Where the reader was standing when the chat last left the interactive foreground for a
     * reason [onForegroundReturn] must actually honour — null while nothing has been booked yet
     * (before the very first visit, or right after a return already consumed the last booking). A
     * `Boolean`, not a timestamp: §6c keys a return on where the reader left from, never on how
     * long they were gone, so there is no elapsed time to hold here. */
    private var leftAtBottomOnPause: Boolean? = null

    /** Whether the chat has ever reached the interactive foreground at all — what makes the very
     * first [onForegroundReturn] call a visit unconditionally, there being no earlier one to
     * continue. */
    private var everForegrounded = false

    /**
     * The chat just left the interactive foreground — not yet a departure, only the start of one
     * [onForegroundReturn] will honour. [isConfigChange] is a rotation, not the reader leaving, so
     * it books nothing: a later [onForegroundReturn] must see this exactly as if the chat had
     * never paused, which is why an ordinary pause overwrites [leftAtBottomOnPause] but a
     * configuration change leaves it alone (§6c — "a configuration change... is not a departure").
     *
     * [wasAtBottom] is the follow-scroll flag's own value at the moment of leaving — `false` when
     * the reader was scrolled up in history. Elapsed time was tried as the discriminator here and
     * rejected (§6c): attaching a photo, taking a picture or opening a link parks the chat for
     * longer than any plausible threshold, and returning from something the chat itself launched
     * is not a departure, while a ten-second glance at another app genuinely is. Position answers
     * the question time only approximates.
     */
    fun onBackground(isConfigChange: Boolean, wasAtBottom: Boolean) {
        if (!isConfigChange) leftAtBottomOnPause = wasAtBottom
    }

    /**
     * The chat became interactive-foreground again. Returns [ForegroundReturn.Visit] — the caller
     * must re-snapshot the divider boundary and re-decide the landing, with
     * [ForegroundReturn.Visit.leftAtBottom] carrying where the reader left from for
     * [decideLanding] — or [ForegroundReturn.NotAVisit] when the same visit is simply continuing:
     * a configuration change, for which no pause was ever booked. The very first call is always a
     * visit — there is no earlier one to continue — and reads as having left from the bottom, the
     * same landing a cold start already gives.
     *
     * Consumes whatever was booked either way, so the next pause starts fresh rather than against
     * a booking this call already spent.
     */
    fun onForegroundReturn(): ForegroundReturn {
        val booked = leftAtBottomOnPause
        val isVisit = !everForegrounded || booked != null
        everForegrounded = true
        leftAtBottomOnPause = null
        return if (isVisit) ForegroundReturn.Visit(leftAtBottom = booked ?: true) else ForegroundReturn.NotAVisit
    }

    /**
     * The id-space this session was measuring against no longer exists — a hub rewrite, whose ids
     * restart from 1. [advance]'s own guard would otherwise never pass again: it is a ceiling left
     * over from ids that no longer mean anything, and every future id is smaller than it. Resets
     * only that guard — [onBackground]/[onForegroundReturn]'s own pause-tracking state is untouched,
     * because a rewrite is not a foreground transition and must not look like one to it.
     */
    fun onHistoryRebuilt() {
        advancedTo = 0
    }

    companion object {
        /**
         * Whether a message counts as unread against [cursor] (§6c) — newer than the read cursor,
         * and never the reader's own. The same rule the unread-count query applies in SQL; this is
         * its one Kotlin-side statement, so a live derivation off the cursor (`ChatScreen`'s own
         * oldest-unread lookup) has one place to read it from rather than a second inline copy.
         */
        fun isUnread(serverId: Int?, role: String, cursor: Int): Boolean =
            serverId != null && serverId > cursor && role != "user"
    }
}

/** [ReadSession.onForegroundReturn]'s own answer. */
sealed interface ForegroundReturn {
    /** A genuine visit — the caller must re-snapshot the divider boundary and re-decide the
     * landing. [leftAtBottom] is where the reader left from (§6c) — [ReadSession.decideLanding]'s
     * own `leftAtBottom` input. */
    data class Visit(val leftAtBottom: Boolean) : ForegroundReturn

    /** The same visit continuing — a configuration change. Nothing resets. */
    data object NotAVisit : ForegroundReturn
}

/** [ReadSession.decideLanding]'s own answer. */
sealed interface LandingVerdict {
    /** Land at [index] in the rendered (reversed) list — the oldest unread message. */
    data class AtDivider(val index: Int) : LandingVerdict

    /** Land at the bottom — nothing unread, or the boundary can never be proven from what is
     * loaded. [forced] is [ReadSession.decideLanding]'s own `forced` input, carried through
     * unchanged: `false` in every ordinary case reachable today, where the viewport is already at
     * the bottom by construction (a fresh visit's list defaults there; a genuine return that left
     * the reader at the bottom never moved the viewport away) and the caller must not scroll.
     * `true` only for §6c's override — the viewport was left somewhere else entirely, and the
     * caller must move it there itself rather than merely confirming a position already held. */
    data class AtBottom(val forced: Boolean) : LandingVerdict

    /** Hold exactly where the reader already was (§6c) — a genuine return that left the chat
     * scrolled up in history. No scroll happens; the jump-FAB's badge carries the unread count
     * from here. Nothing about this needs to wait on catch-up or a loaded divider, since nothing
     * is about to move regardless of what either says. */
    data object KeepPosition : LandingVerdict

    /** Not yet — wait for the next emission. */
    data object Wait : LandingVerdict
}
