package com.jarvis.app.data.composer

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update

/**
 * The composer's inbox: content waiting to be composed, and anything that could not come with it.
 *
 * It lives outside the Compose tree because both have to outlive whatever was on screen when they
 * arrived — a share can land while the app is showing another destination, or while there is no
 * signed-in destination to show at all.
 *
 * Both slots are **claimed atomically** and leave nothing behind, so two collectors racing the
 * same value cannot both apply it, and a screen recreated by a rotation cannot replay one that
 * has already landed.
 *
 * Claim-once does not make [pending] an *event*, though. For routing purposes it is a **level**
 * ("is there content waiting") — read directly by whoever routes on it (`JarvisNavHost`), never
 * through `NavigationIntents`, because it has to stay re-checkable against whatever destination
 * the user is on for as long as it goes unclaimed. See `navigation.md` for why folding it into a
 * one-shot navigation intent lost the wrong thing.
 */
class ComposerRequests {

    private val pendingFlow = MutableStateFlow<ComposerRequest?>(null)
    private val noticesFlow = MutableStateFlow<List<String>>(emptyList())

    /** Signals that content is waiting. The value is claimed through [consume], never read here. */
    val pending: StateFlow<ComposerRequest?> = pendingFlow.asStateFlow()

    /** Signals that something needs saying. Claimed through [consumeNotices], never read here. */
    val notices: StateFlow<List<String>> = noticesFlow.asStateFlow()

    /**
     * A second request arriving before the first is claimed is **merged**, never dropped: both are
     * the user's own content, and nothing about arriving second makes the earlier one less wanted.
     * [mergedRequest] is what merging means per field.
     */
    fun submit(request: ComposerRequest) {
        pendingFlow.update { waiting -> if (waiting == null) request else mergedRequest(waiting, request) }
    }

    /** The pending request, if there is one — and it is gone from here by the time this returns. */
    fun consume(): ComposerRequest? = pendingFlow.getAndUpdate { null }

    /**
     * Queues what a producer must say out loud (§7b). Messages accumulate rather than replace, for
     * the same reason requests merge: whoever speaks them says all of them, or the refusal is only
     * half honest.
     */
    fun notify(messages: List<String>) {
        if (messages.isEmpty()) return
        noticesFlow.update { it + messages }
    }

    /** Everything queued to say — and it is gone from here by the time this returns. */
    fun consumeNotices(): List<String> = noticesFlow.getAndUpdate { emptyList() }
}

/**
 * How two unclaimed requests fold into one. Text goes through the composer's own append rule;
 * attachments accumulate in arrival order.
 *
 * **The landing is re-derived from the combined attachments, never inherited from either side.**
 * Merging can produce a bundle neither request was: a file share waiting for the chat and a photo
 * share arriving behind it become one request holding both, and taking the newer request's landing
 * would send that PDF into an image carousel — which draws a non-image as a blank tile with no
 * error, so the file would vanish without a word. Asking [shareLanding] the same question it
 * answers for a single share is what keeps the merged bundle on a surface that can draw it.
 *
 * With nothing attached there is nothing to re-derive from, so the waiting request keeps its own
 * landing: text arriving behind a staged bundle must not re-route that bundle to the draft.
 */
internal fun mergedRequest(waiting: ComposerRequest, arriving: ComposerRequest): ComposerRequest {
    val attachments = waiting.attachments + arriving.attachments
    return ComposerRequest(
        text = appendedDraft(waiting.text, arriving.text),
        attachments = attachments,
        landing = if (attachments.isEmpty()) waiting.landing else shareLanding(attachments),
    )
}
