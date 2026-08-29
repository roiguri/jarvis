package com.jarvis.app.ui.chat

import androidx.paging.PagingConfig
import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.jarvis.app.data.cache.CachedMessage
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The refresh key an anchored window answers with after an invalidation.
 *
 * The failure this pins happened on glass: landed five hundred days back, one arriving
 * message invalidated the source, and Room's own key — `anchorPosition - initialLoadSize/2`,
 * where `anchorPosition` is *window-relative* with placeholders off — pointed at the newest
 * end of the thread. The window reloaded at the present and the reader was dumped rows above
 * it. The wrapper answers in absolute terms, from the page's own `itemsBefore`.
 */
class DeepAnchoredPagingSourceTest {

    private fun row(id: Int) = CachedMessage(
        localId = id.toLong(),
        serverId = id,
        clientMsgId = null,
        role = "user",
        text = "m$id",
        createdAt = "2026-08-06T10:00:00+00:00",
        sendState = "SENT",
    )

    private val config = PagingConfig(pageSize = 50, initialLoadSize = 150, enablePlaceholders = false)

    /** A loaded window of [size] rows whose absolute start is [itemsBefore]. */
    private fun state(itemsBefore: Int, size: Int, anchorInWindow: Int?) = PagingState(
        pages = listOf(
            PagingSource.LoadResult.Page<Int, CachedMessage>(
                data = (0 until size).map { row(10_000 - itemsBefore - it) },
                prevKey = null,
                nextKey = null,
                itemsBefore = itemsBefore,
                itemsAfter = PagingSource.LoadResult.Page.COUNT_UNDEFINED,
            ),
        ),
        anchorPosition = anchorInWindow,
        config = config,
        leadingPlaceholderCount = 0,
    )

    private class InertDelegate : PagingSource<Int, CachedMessage>() {
        var refreshKeyAsked = false
        override suspend fun load(params: LoadParams<Int>): LoadResult<Int, CachedMessage> =
            LoadResult.Page(emptyList(), null, null)

        override fun getRefreshKey(state: PagingState<Int, CachedMessage>): Int? {
            refreshKeyAsked = true
            return null
        }
    }

    @Test
    fun `the key is absolute, so a deep window reloads where the reader is`() {
        // Reader at window-relative 15, window starting 1970 rows in. Room's own key would be
        // max(0, 15 - 75) = 0 — the newest end — which is the yank this exists to stop.
        val key = DeepAnchoredPagingSource(InertDelegate())
            .getRefreshKey(state(itemsBefore = 1970, size = 150, anchorInWindow = 15))

        assertEquals(1970 + 15 - 75, key)
    }

    @Test
    fun `at the bottom the absolute answer agrees with the relative one`() {
        // The window starts at zero, so the two coordinate systems coincide — the wrapper is
        // not a behaviour change for a bottom reader, only for a deep one.
        val key = DeepAnchoredPagingSource(InertDelegate())
            .getRefreshKey(state(itemsBefore = 0, size = 150, anchorInWindow = 100))

        assertEquals(100 - 75, key)
    }

    @Test
    fun `a key near the top clamps to zero rather than going negative`() {
        val key = DeepAnchoredPagingSource(InertDelegate())
            .getRefreshKey(state(itemsBefore = 10, size = 150, anchorInWindow = 5))

        assertEquals(0, key)
    }

    @Test
    fun `the key is right when the anchor sits in a LATER page of several`() {
        // Three loaded pages; the anchor indexes the loaded items ACROSS pages, so finding
        // its page means walking the earlier ones off. Each page's itemsBefore is absolute,
        // so once the right page is found no cross-page arithmetic is owed.
        val pages = listOf(
            PagingSource.LoadResult.Page<Int, CachedMessage>(
                data = (0 until 50).map { row(300 - it) },
                prevKey = null, nextKey = null,
                itemsBefore = 1900, itemsAfter = PagingSource.LoadResult.Page.COUNT_UNDEFINED,
            ),
            PagingSource.LoadResult.Page<Int, CachedMessage>(
                data = (0 until 50).map { row(250 - it) },
                prevKey = null, nextKey = null,
                itemsBefore = 1950, itemsAfter = PagingSource.LoadResult.Page.COUNT_UNDEFINED,
            ),
            PagingSource.LoadResult.Page<Int, CachedMessage>(
                data = (0 until 50).map { row(200 - it) },
                prevKey = null, nextKey = null,
                itemsBefore = 2000, itemsAfter = PagingSource.LoadResult.Page.COUNT_UNDEFINED,
            ),
        )
        // Anchor 120 across [50, 50, 50] lands in the third page at offset 20.
        val state = PagingState(pages, 120, config, 0)

        assertEquals(2000 + 20 - 75, DeepAnchoredPagingSource(InertDelegate()).getRefreshKey(state))
    }

    @Test
    fun `an anchor past every loaded row falls back to the delegate`() {
        val pages = listOf(
            PagingSource.LoadResult.Page<Int, CachedMessage>(
                data = (0 until 50).map { row(300 - it) },
                prevKey = null, nextKey = null,
                itemsBefore = 1900, itemsAfter = PagingSource.LoadResult.Page.COUNT_UNDEFINED,
            ),
        )
        val delegate = InertDelegate()

        assertNull(DeepAnchoredPagingSource(delegate).getRefreshKey(PagingState(pages, 80, config, 0)))
        assertTrue(delegate.refreshKeyAsked)
    }

    @Test
    fun `no anchor means no opinion`() {
        assertNull(
            DeepAnchoredPagingSource(InertDelegate())
                .getRefreshKey(state(itemsBefore = 1970, size = 150, anchorInWindow = null)),
        )
    }

    @Test
    fun `an undefined itemsBefore falls back to the delegate rather than guessing`() {
        val delegate = InertDelegate()
        val state = PagingState(
            pages = listOf(
                PagingSource.LoadResult.Page<Int, CachedMessage>(
                    data = (0 until 150).map { row(2000 - it) },
                    prevKey = null,
                    nextKey = null,
                ),
            ),
            anchorPosition = 15,
            config = config,
            leadingPlaceholderCount = 0,
        )

        assertNull(DeepAnchoredPagingSource(delegate).getRefreshKey(state))
        assertTrue(delegate.refreshKeyAsked)
    }

    @Test
    fun `the delegate's invalidation reaches the wrapper`() = runTest {
        // A Room write invalidates the DELEGATE; the pager watches the wrapper. Without the
        // relay the thread goes stale on the first merged message.
        val delegate = InertDelegate()
        val wrapped = DeepAnchoredPagingSource(delegate)
        assertTrue(!wrapped.invalid)

        delegate.invalidate()

        assertTrue(wrapped.invalid)
    }

    @Test
    fun `loads pass straight through`() = runTest {
        val wrapped = DeepAnchoredPagingSource(InertDelegate())
        val result = wrapped.load(
            PagingSource.LoadParams.Refresh(key = 5, loadSize = 50, placeholdersEnabled = false),
        )
        assertTrue(result is PagingSource.LoadResult.Page)
    }
}
