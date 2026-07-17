package com.jarvis.app.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.paging.ExperimentalPagingApi
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.jarvis.app.data.cache.CachedMessage
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.chat.HistoryApi
import com.jarvis.app.data.chat.MessageRemoteMediator
import com.jarvis.app.data.session.SessionRepository
import kotlinx.coroutines.flow.Flow

/**
 * The chat thread as a stream of [PagingData].
 *
 * The list is served from SQLite by Room's `PagingSource`; the [MessageRemoteMediator]
 * tops the cache up from the hub when Paging asks for the first page. `cachedIn` keeps the
 * paged data alive across configuration changes, so a rotate does not re-fetch the thread.
 */
@OptIn(ExperimentalPagingApi::class)
class ChatViewModel(
    cache: MessageCache,
    history: HistoryApi,
    session: SessionRepository,
) : ViewModel() {

    val messages: Flow<PagingData<CachedMessage>> = Pager(
        config = PagingConfig(pageSize = HistoryApi.PAGE_SIZE, enablePlaceholders = false),
        remoteMediator = MessageRemoteMediator(cache, history, session),
        pagingSourceFactory = { cache.pagingSource() },
    ).flow.cachedIn(viewModelScope)

    companion object {
        fun factory(
            cache: MessageCache,
            history: HistoryApi,
            session: SessionRepository,
        ) = viewModelFactory {
            initializer { ChatViewModel(cache, history, session) }
        }
    }
}
