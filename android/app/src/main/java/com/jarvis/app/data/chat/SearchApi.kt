package com.jarvis.app.data.chat

import com.jarvis.app.data.model.Message
import com.jarvis.app.data.network.JsonHttp
import com.jarvis.app.data.network.NetworkOutcome
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

/** The wire shape of `GET /v1/search` — the same page envelope history returns. */
@Serializable
private data class SearchPageDto(
    val items: List<MessageDto>,
    @SerialName("has_more") val hasMore: Boolean,
)

/**
 * A page of results, newest-first.
 *
 * [hasMore] means *at least one more*, never a total — the hub counts nothing, so neither can
 * anything reading this.
 */
data class SearchPage(val messages: List<Message>, val hasMore: Boolean)

/**
 * Server-side search over the whole thread.
 *
 * Offset-paged, unlike [HistoryApi]'s cursors: a cursor answers "what is next to this row",
 * and a result set only makes sense as a whole, re-asked for at a further offset. The term is
 * the entire state of the query, so there is nothing else for a page to be anchored on.
 */
interface SearchApi {
    suspend fun search(
        baseUrl: String,
        token: String,
        term: String,
        limit: Int = PAGE_SIZE,
        offset: Int = 0,
    ): NetworkOutcome<SearchPage>

    companion object {
        /** The hub's own default, and its page size for history too. */
        const val PAGE_SIZE = 50
    }
}

class SearchApiImpl(private val http: JsonHttp) : SearchApi {

    override suspend fun search(
        baseUrl: String,
        token: String,
        term: String,
        limit: Int,
        offset: Int,
    ): NetworkOutcome<SearchPage> {
        val url = (baseUrl.trimEnd('/') + "/v1/search").toHttpUrl().newBuilder()
            .addQueryParameter("q", term)
            .addQueryParameter("limit", limit.toString())
            .addQueryParameter("offset", offset.toString())
            .build()

        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
            .build()

        return when (val outcome = http.send(request, SearchPageDto.serializer())) {
            is NetworkOutcome.Success -> NetworkOutcome.Success(
                SearchPage(
                    messages = outcome.body.items.map { it.toMessage() },
                    hasMore = outcome.body.hasMore,
                ),
            )
            is NetworkOutcome.HttpFailure -> outcome
            NetworkOutcome.Offline -> NetworkOutcome.Offline
            NetworkOutcome.Timeout -> NetworkOutcome.Timeout
            NetworkOutcome.Unreachable -> NetworkOutcome.Unreachable
            NetworkOutcome.UnexpectedBody -> NetworkOutcome.UnexpectedBody
        }
    }
}
