package com.jarvis.app.data.composer

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update

/**
 * The one way a request reaches the composer. It lives outside the Compose tree because it has
 * to outlive whatever was on screen when the request arrived: a share can land while the app is
 * showing another destination, or while there is no signed-in destination to show at all.
 *
 * A request is an event, not state. [consume] takes it atomically and leaves nothing behind, so
 * two collectors racing the same value cannot both apply it, and a screen recreated by a rotation
 * cannot apply one that has already landed.
 *
 * A second request arriving before the first is claimed is **merged**, not dropped: both are the
 * user's own content, and the composer's own append rule already knows how to hold two pieces of
 * text at once, so there is no case where the newer one silently erases the older.
 */
class ComposerRequests {

    private val pendingFlow = MutableStateFlow<ComposerRequest?>(null)

    /** Signals that something is waiting. The value is claimed through [consume], never read here. */
    val pending: StateFlow<ComposerRequest?> = pendingFlow.asStateFlow()

    fun submit(request: ComposerRequest) {
        pendingFlow.update { waiting ->
            if (waiting == null) request else ComposerRequest(appendedDraft(waiting.text, request.text))
        }
    }

    /** The pending request, if there is one — and it is gone from here by the time this returns. */
    fun consume(): ComposerRequest? = pendingFlow.getAndUpdate { null }
}
