package com.jarvis.app.data.linkpreview

import kotlinx.coroutines.CompletableDeferred

/** Where the composer and the bubble get a link's preview. Null means there is none to show. */
fun interface LinkPreviewSource {
    suspend fun preview(url: String): LinkPreview?
}

/**
 * The phone's previews: the cached one when there is one, else a fetch, kept for next time.
 *
 * A failed fetch is remembered for the process only — a page that had nothing to show a minute
 * ago is not asked again while the app runs, but gets a fresh chance on the next start rather
 * than being written off for good. Two callers asking for the same link at once share one fetch.
 */
internal class LinkPreviews(
    private val dao: LinkPreviewDao,
    private val fetch: suspend (url: String) -> PageMeta?,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : LinkPreviewSource {
    // A plain monitor, not a coroutine Mutex: every critical section is a map lookup, and the
    // cleanup below has to run even while the calling coroutine is being cancelled.
    private val lock = Any()
    private val inFlight = mutableMapOf<String, CompletableDeferred<LinkPreview?>>()
    private val failed = mutableSetOf<String>()

    override suspend fun preview(url: String): LinkPreview? {
        dao.get(url)?.let { return it }
        val mine = CompletableDeferred<LinkPreview?>()
        val shared = synchronized(lock) {
            if (url in failed) return null
            inFlight[url] ?: run { inFlight[url] = mine; null }
        }
        if (shared != null) return shared.await()
        val result = try {
            fetch(url)?.let { LinkPreview(url, it.title, it.site, it.imageUrl, nowMs()) }
                ?.also { dao.put(it) }
        } catch (e: Throwable) {
            synchronized(lock) { inFlight.remove(url) }
            mine.completeExceptionally(e)
            throw e
        }
        synchronized(lock) {
            inFlight.remove(url)
            if (result == null) failed += url
        }
        mine.complete(result)
        return result
    }
}
