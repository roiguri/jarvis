package com.jarvis.app.data.chat

import androidx.paging.ExperimentalPagingApi
import androidx.paging.LoadType
import androidx.paging.PagingState
import androidx.paging.RemoteMediator
import com.jarvis.app.data.cache.CachedMessage
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.SessionRepository

/** A history fetch did not succeed; surfaced to the UI as a paging error state. */
class HistoryLoadException(val status: Int? = null) :
    Exception("history load failed" + (status?.let { " ($it)" } ?: ""))

/**
 * Fills the cache from `GET /v1/messages` when Paging needs data at an edge.
 *
 * **REFRESH-only.** REFRESH brings the cache level with the hub: a forward walk from the
 * newest id we hold (`since_id`), continuing while `has_more`; on an empty cache, the
 * newest page. A `400` on the anchor means the hub's history no longer contains it — a
 * rebuilt box, not an error — so the cache drops its history (keeping the unsent rows,
 * which exist nowhere else) and reloads from scratch, silently: the user's history is
 * intact on the hub and about to be back on their phone.
 *
 * PREPEND and APPEND report `endOfPaginationReached`. Scroll-back (`before_id`) backfill
 * is a later concern, and the live tail arrives over SSE, not by paging — so the mediator
 * has nothing to fetch at either edge yet. The full cached thread still scrolls; the
 * `PagingSource` serves it straight from SQLite.
 */
@OptIn(ExperimentalPagingApi::class)
class MessageRemoteMediator(
    private val cache: MessageCache,
    private val history: HistoryApi,
    private val session: SessionRepository,
) : RemoteMediator<Int, CachedMessage>() {

    override suspend fun load(
        loadType: LoadType,
        state: PagingState<Int, CachedMessage>,
    ): MediatorResult {
        if (loadType != LoadType.REFRESH) {
            return MediatorResult.Success(endOfPaginationReached = true)
        }

        val active = session.currentSession()
            ?: return MediatorResult.Success(endOfPaginationReached = true)
        val baseUrl = active.connection.baseUrl
        val token = active.token

        return try {
            val anchor = cache.syncAnchor()
            if (anchor == null) loadNewest(baseUrl, token) else catchUp(baseUrl, token, from = anchor)
        } catch (e: Exception) {
            MediatorResult.Error(e)
        }
    }

    /** Walk forward from [from] until the cache is level with the hub. */
    private suspend fun catchUp(baseUrl: String, token: String, from: Int): MediatorResult {
        var cursor = from
        while (true) {
            when (val outcome = history.page(baseUrl, token, sinceId = cursor)) {
                is NetworkOutcome.Success -> {
                    val page = outcome.body
                    if (page.messages.isEmpty()) return done()
                    cache.merge(page.messages)
                    if (!page.hasMore) return done()
                    // has_more on a since_id page means "still behind", not "more below it".
                    cursor = page.messages.last().id
                }
                is NetworkOutcome.HttpFailure ->
                    if (outcome.status == 400) return recover(baseUrl, token)
                    else return MediatorResult.Error(HistoryLoadException(outcome.status))
                else -> return MediatorResult.Error(HistoryLoadException())
            }
        }
    }

    private suspend fun recover(baseUrl: String, token: String): MediatorResult {
        cache.resetHistory()
        return loadNewest(baseUrl, token)
    }

    private suspend fun loadNewest(baseUrl: String, token: String): MediatorResult =
        when (val outcome = history.page(baseUrl, token)) {
            is NetworkOutcome.Success -> {
                cache.merge(outcome.body.messages)
                done()
            }
            is NetworkOutcome.HttpFailure -> MediatorResult.Error(HistoryLoadException(outcome.status))
            else -> MediatorResult.Error(HistoryLoadException())
        }

    private fun done() = MediatorResult.Success(endOfPaginationReached = true)
}
