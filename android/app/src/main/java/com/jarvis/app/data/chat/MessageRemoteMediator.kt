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
 * **REFRESH** brings the cache level with the hub: a forward walk from the newest id we
 * hold (`since_id`), continuing while `has_more`; on an empty cache, the newest page.
 *
 * **PREPEND** backfills older history: the page older than the oldest synced row we hold
 * (`before_id`), one page per scroll toward the top, until the hub has nothing older. The
 * cursor advances on its own — a merged page becomes the new oldest, so the next PREPEND
 * asks from further back.
 *
 * **APPEND** fetches nothing: the live tail arrives over SSE, not by paging, so there is
 * never anything below the newest row to page in.
 *
 * A `400` on either cursor means the hub's history no longer contains it — a rebuilt box,
 * not an error — so the cache drops its history (keeping the unsent rows, which exist
 * nowhere else) and reloads from scratch, silently: the user's history is intact on the
 * hub and about to be back on their phone.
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
        val active = session.currentSession()
            ?: return MediatorResult.Success(endOfPaginationReached = true)
        val baseUrl = active.connection.baseUrl
        val token = active.token

        return try {
            when (loadType) {
                LoadType.REFRESH -> {
                    val anchor = cache.syncAnchor()
                    if (anchor == null) loadNewest(baseUrl, token)
                    else catchUp(baseUrl, token, from = anchor)
                }
                LoadType.PREPEND -> backfill(baseUrl, token)
                // The live tail arrives over SSE, not by paging.
                LoadType.APPEND -> MediatorResult.Success(endOfPaginationReached = true)
            }
        } catch (e: Exception) {
            MediatorResult.Error(e)
        }
    }

    /** Page the history older than the oldest synced row we hold. */
    private suspend fun backfill(baseUrl: String, token: String): MediatorResult {
        // An empty cache has nothing to page back from — the newest page is REFRESH's job.
        val cursor = cache.backCursor()
            ?: return MediatorResult.Success(endOfPaginationReached = true)
        return when (val outcome = history.page(baseUrl, token, beforeId = cursor)) {
            is NetworkOutcome.Success -> {
                cache.merge(outcome.body.messages)
                // The top of history is reached when the hub has no page older than this.
                MediatorResult.Success(
                    endOfPaginationReached = outcome.body.messages.isEmpty() || !outcome.body.hasMore,
                )
            }
            is NetworkOutcome.HttpFailure ->
                if (outcome.status == 400) recover(baseUrl, token)
                else MediatorResult.Error(HistoryLoadException(outcome.status))
            else -> MediatorResult.Error(HistoryLoadException())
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
