package com.jarvis.app.ui.chat

import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.jarvis.app.data.cache.CachedMessage

/**
 * Keeps an invalidation from re-windowing an anchored reader to the newest end.
 *
 * Room's generated refresh key is `anchorPosition - initialLoadSize / 2`, and with
 * placeholders off `anchorPosition` is the reader's index **inside the loaded window**, not in
 * the whole thread. At the bottom the two coincide (the window starts at zero) and the default
 * is right; anchored five hundred days back they differ by the window's own start, so the
 * first Room write after the landing — any arriving message — reloaded the window at the
 * newest end and dumped the reader rows above the present. This wrapper answers in absolute
 * terms instead: each loaded page carries `itemsBefore`, its absolute start, even with
 * placeholders off, so the reader's true offset is that plus their place within the page.
 *
 * Only the anchored pager wears it. The default is correct at the bottom, and the bottom
 * pager's dynamics (`chat.md`, the fast-fling mitigation) are tuned around it.
 */
internal class DeepAnchoredPagingSource(
    private val delegate: PagingSource<Int, CachedMessage>,
) : PagingSource<Int, CachedMessage>() {

    // A Room write invalidates the DELEGATE; the pager only watches this wrapper. Without the
    // relay the pager would never learn, and the thread would go stale on the first merge.
    init {
        delegate.registerInvalidatedCallback { invalidate() }
    }

    override val jumpingSupported: Boolean get() = delegate.jumpingSupported

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, CachedMessage> =
        delegate.load(params)

    override fun getRefreshKey(state: PagingState<Int, CachedMessage>): Int? {
        val anchor = state.anchorPosition ?: return null
        var remaining = anchor
        for (page in state.pages) {
            if (remaining < page.data.size) {
                if (page.itemsBefore == LoadResult.Page.COUNT_UNDEFINED) {
                    return delegate.getRefreshKey(state)
                }
                val absolute = page.itemsBefore + remaining
                return (absolute - state.config.initialLoadSize / 2).coerceAtLeast(0)
            }
            remaining -= page.data.size
        }
        return delegate.getRefreshKey(state)
    }
}
