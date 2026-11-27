package com.jarvis.app.data.chat

import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.network.NetworkOutcome

/** What a walk back to a message ended in. */
sealed interface WalkOutcome {
    /** The target is in the cache. The thread can land on it. */
    data object Reached : WalkOutcome

    /**
     * The hub cannot get us there — the back cursor stopped moving before the target came
     * into range. Distinct from [Failed] because nothing is wrong and retrying changes
     * nothing: this is the top of history, or a message the hub no longer has.
     */
    data object OutOfReach : WalkOutcome

    /** The walk stopped on a network problem. Retrying may well work. */
    data class Failed(val message: String) : WalkOutcome
}

/**
 * Pages history backwards until a given message is cached.
 *
 * **It walks; it does not fetch a window around the target, and the reason is contiguity.**
 * The cache is one unbroken newest-first range (`docs/design/chat.md`), which is exactly what
 * lets the back cursor alone answer *"do we hold this yet"*. A window fetched around the
 * target would leave the tail, a gap, and an island — and the APPEND cursor, the day
 * dividers, the unread divider and the read cursor all assume adjacency. So the price is one
 * round trip per page, paid to keep every one of those derivations true.
 *
 * **There is one stop condition, and it is that the back cursor must move.** Not "the page
 * came back empty", which is only one of the ways a walk can fail to progress: a page holding
 * nothing older than where it started leaves the cursor exactly where it was, and looping on
 * it would ask the same question forever. Testing the cursor covers the empty page, the page
 * of already-cached rows, and any future third case, because it asks the only thing that
 * actually matters — did this trip get us closer.
 */
class HistoryWalk(
    private val cache: MessageCache,
    private val history: HistoryApi,
) {
    suspend fun ensureCached(baseUrl: String, token: String, targetId: Int): WalkOutcome {
        while (true) {
            // Null means nothing synced is held at all, so there is no cursor to page from
            // and no walk to make. The thread loads its newest page through the mediator;
            // this is not the code that starts one.
            val cursor = cache.backCursor() ?: return WalkOutcome.OutOfReach
            if (cursor <= targetId) return WalkOutcome.Reached

            when (val outcome = history.page(baseUrl, token, beforeId = cursor)) {
                is NetworkOutcome.Success -> cache.merge(outcome.body.messages)
                NetworkOutcome.Offline -> return WalkOutcome.Failed("You are offline.")
                NetworkOutcome.Timeout -> return WalkOutcome.Failed("Jarvis didn't answer.")
                NetworkOutcome.Unreachable ->
                    return WalkOutcome.Failed("Jarvis is unreachable.")
                NetworkOutcome.UnexpectedBody ->
                    return WalkOutcome.Failed("Jarvis sent something this app could not read.")
                is NetworkOutcome.HttpFailure ->
                    return WalkOutcome.Failed(
                        outcome.error?.message ?: "Jarvis could not load that far back.",
                    )
            }

            val moved = cache.backCursor()
            if (moved == null || moved >= cursor) return WalkOutcome.OutOfReach
        }
    }
}
