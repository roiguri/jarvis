package com.jarvis.app.data.chat

import com.jarvis.app.data.model.Message
import com.jarvis.app.data.network.JsonHttp
import com.jarvis.app.data.network.NetworkOutcome
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

/** The wire shape of `GET /v1/messages`: a page of items and which way `has_more` points. */
@Serializable
private data class MessagesPageDto(
    val items: List<MessageDto>,
    @SerialName("has_more") val hasMore: Boolean,
)

/** A page of history, decoded and oldest-first. */
data class HistoryPage(val messages: List<Message>, val hasMore: Boolean)

/**
 * History fetches — how the client *catches up*, as opposed to how it speaks.
 *
 * Cursors are message ids (plain integers), and at most one is passed:
 *  - neither → the newest page (a cold start);
 *  - `beforeId` → the page older than it (scrolling back);
 *  - `sinceId`  → the messages newer than it (catching up).
 *
 * **A `400` means the cursor is meaningless**, not that the request was malformed — the
 * hub's history no longer contains the message we anchored to (a rebuilt box). The
 * mediator treats that as a silent full reload, never an error (see [MessageRemoteMediator]).
 */
interface HistoryApi {
    suspend fun page(
        baseUrl: String,
        token: String,
        sinceId: Int? = null,
        beforeId: Int? = null,
        limit: Int = PAGE_SIZE,
    ): NetworkOutcome<HistoryPage>

    companion object {
        /** The hub's own default. Its hard ceiling is 200. */
        const val PAGE_SIZE = 50
    }
}

class HistoryApiImpl(private val http: JsonHttp) : HistoryApi {

    override suspend fun page(
        baseUrl: String,
        token: String,
        sinceId: Int?,
        beforeId: Int?,
        limit: Int,
    ): NetworkOutcome<HistoryPage> {
        val url = (baseUrl.trimEnd('/') + "/v1/messages").toHttpUrl().newBuilder()
            .addQueryParameter("limit", limit.toString())
            .apply {
                sinceId?.let { addQueryParameter("since_id", it.toString()) }
                beforeId?.let { addQueryParameter("before_id", it.toString()) }
            }
            .build()

        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
            .build()

        return when (val outcome = http.send(request, MessagesPageDto.serializer())) {
            is NetworkOutcome.Success -> NetworkOutcome.Success(
                HistoryPage(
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
