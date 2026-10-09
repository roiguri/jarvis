package com.jarvis.app.ui.chat

import com.jarvis.app.data.linkpreview.LinkPreview
import com.jarvis.app.data.linkpreview.LinkPreviewSource
import com.jarvis.app.ui.richtext.liveLinks
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** What the composer's preview inset shows. */
sealed interface ComposerPreview {
    data object Hidden : ComposerPreview

    /** Fetching; the domain is known from the URL alone, so it shows at once. */
    data class Loading(val url: String, val domain: String) : ComposerPreview

    data class Ready(val url: String, val preview: LinkPreview) : ComposerPreview
}

/** The `https` links in [text] a preview could show, in order — what [liveLinks] accents, minus
 * every other scheme, since only `https` is ever fetched. */
internal fun previewableLinks(text: String): List<String> =
    liveLinks(text).map { it.destination }.filter { it.startsWith("https://", ignoreCase = true) }.distinct()

/** A link's host without its `www.`, as the inset names the site before the page answers. */
internal fun previewDomain(url: String): String =
    url.toHttpUrlOrNull()?.host?.removePrefix("www.") ?: url

/**
 * The composer's link preview: the first previewable link in the draft that has not been
 * dismissed, fetched once typing has paused for [debounceMs].
 *
 * Dismissing lasts while that link stays in the draft: the draft's next link gets its own
 * preview, and a dismissed link that is deleted and typed again later is previewed again. A link
 * that changes or leaves the draft hides the inset at once; only showing one waits for the
 * pause, so a half-typed URL is never fetched.
 *
 * Loading is shown only once a fetch has outlasted [graceMs]. A dead link fails within
 * milliseconds, and a loading inset that appears and collapses in the same breath reads as a
 * glitch; a page that answers inside the grace goes straight to its card. A failed fetch hides
 * the inset rather than drawing a stand-in.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class ComposerLinkPreview(
    scope: CoroutineScope,
    draftText: Flow<String>,
    private val source: LinkPreviewSource,
    debounceMs: Long = COMPOSER_PREVIEW_DEBOUNCE_MS,
    graceMs: Long = COMPOSER_PREVIEW_GRACE_MS,
    parseDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val dismissed = MutableStateFlow<Set<String>>(emptySet())

    val state: StateFlow<ComposerPreview> =
        draftText
            .map { previewableLinks(it) }
            .flowOn(parseDispatcher)
            .distinctUntilChanged()
            // A dismissal is forgotten once its link has left the draft.
            .onEach { links -> dismissed.update { gone -> gone.intersect(links.toSet()) } }
            .combine(dismissed) { links, gone -> links.firstOrNull { it !in gone } }
            .distinctUntilChanged()
            .transformLatest { url ->
                // A different link — or none — hides the old card straight away; only showing a
                // new one waits for the pause.
                emit(ComposerPreview.Hidden)
                if (url != null) {
                    delay(debounceMs)
                    val preview = coroutineScope {
                        val fetch = async { source.preview(url) }
                        withTimeoutOrNull(graceMs) { fetch.join() }
                        if (!fetch.isCompleted) emit(ComposerPreview.Loading(url, previewDomain(url)))
                        fetch.await()
                    }
                    emit(if (preview != null) ComposerPreview.Ready(url, preview) else ComposerPreview.Hidden)
                }
            }
            .stateIn(scope, SharingStarted.Eagerly, ComposerPreview.Hidden)

    fun dismiss(url: String) = dismissed.update { it + url }
}

internal const val COMPOSER_PREVIEW_DEBOUNCE_MS = 700L
internal const val COMPOSER_PREVIEW_GRACE_MS = 300L
