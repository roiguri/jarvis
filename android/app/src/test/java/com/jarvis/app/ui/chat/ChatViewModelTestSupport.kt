package com.jarvis.app.ui.chat

import com.jarvis.app.data.composer.ComposerDraft
import com.jarvis.app.data.composer.DraftStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay

/** A [DraftStore] held in memory, recording what reached it. */
internal class InMemoryDraftStore(var value: String = "") : DraftStore {
    val saves = mutableListOf<String>()
    var clears = 0
        private set

    /** Held by a test to keep the restore's read in flight. */
    var readGate: CompletableDeferred<Unit>? = null

    /** A read is never instantaneous: the ViewModel starts it at construction, and without this
     * pause it would finish before a test's first line could seed [value] or set [readGate]. */
    override suspend fun read(): String {
        delay(1)
        readGate?.await()
        return value
    }

    override suspend fun save(text: String) {
        saves += text
        value = text
    }

    override suspend fun clear() {
        clears++
        value = ""
    }
}

/**
 * The [ComposerDraft] every `ChatViewModel*Test` hands its ViewModel. It saves on [dispatcher] —
 * the suite's own main dispatcher — so the batched write runs in the virtual time the test drives.
 */
internal fun testComposerDraft(
    dispatcher: CoroutineDispatcher,
    store: DraftStore = InMemoryDraftStore(),
): ComposerDraft = ComposerDraft(store, CoroutineScope(SupervisorJob() + dispatcher))
