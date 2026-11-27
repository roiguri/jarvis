package com.jarvis.app.data.linkpreview

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import java.util.Collections

/** Where the composer and the bubble get a link's preview. Null means there is none to show. */
fun interface LinkPreviewSource {
    suspend fun preview(url: String): LinkPreview?

    /** A preview already in memory, without suspending — what a bubble draws on its first frame,
     * so a card the composer just fetched, or one seen earlier this run, is there at once. After a
     * restart the first sight of a card still comes from disk a moment late, and the bubble grows
     * when it lands — accepted, since reserving the height would mean a blank card for links that
     * turn out to have none. */
    fun cached(url: String): LinkPreview? = null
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
    // Bounded: a long thread full of links would otherwise keep every card it ever drew for the
    // life of the process. Disk keeps them all; this only spares the first frame a disk read.
    private val memory: MutableMap<String, LinkPreview> = Collections.synchronizedMap(
        object : LinkedHashMap<String, LinkPreview>(MEMORY_ENTRIES, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LinkPreview>?) = size > MEMORY_ENTRIES
        },
    )

    override fun cached(url: String): LinkPreview? = memory[url]

    override suspend fun preview(url: String): LinkPreview? {
        memory[url]?.let { return it }
        // A cache that cannot be read is no cache, not a reason to fail the caller.
        val stored = try {
            dao.get(url)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        stored?.let { memory[url] = it; return it }
        val mine = CompletableDeferred<LinkPreview?>()
        val shared = synchronized(lock) {
            if (url in failed) return null
            inFlight[url] ?: run { inFlight[url] = mine; null }
        }
        if (shared != null) return shared.await()
        val result = try {
            fetch(url)?.let { LinkPreview(url, it.title, it.site, it.imageUrl, nowMs()) }
                ?.also { dao.put(it); memory[url] = it }
        } catch (e: CancellationException) {
            synchronized(lock) { inFlight.remove(url) }
            mine.completeExceptionally(e)
            throw e
        } catch (_: Exception) {
            // Anything else a fetch or the cache throws is a failed preview like any other.
            null
        }
        synchronized(lock) {
            inFlight.remove(url)
            if (result == null) failed += url
        }
        mine.complete(result)
        return result
    }
}

private const val MEMORY_ENTRIES = 200
