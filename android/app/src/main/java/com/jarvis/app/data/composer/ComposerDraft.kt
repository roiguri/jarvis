package com.jarvis.app.data.composer

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * Keeps [DraftStore] in step with the composer without a disk write per keystroke.
 *
 * It runs on an app-wide [scope], not a screen's: a write still waiting when the user leaves the
 * chat would otherwise be cancelled with the screen, and the last words typed before opening the
 * menu would never reach disk.
 *
 * The [saveDelay] is the window a kill has to land in to lose the newest edit. Leaving the app
 * takes longer than that, and the system only reclaims a process once it is in the background,
 * so from the foreground the window cannot be hit.
 */
class ComposerDraft(
    private val store: DraftStore,
    private val scope: CoroutineScope,
    private val saveDelay: Duration = 500.milliseconds,
) {
    private val writes = Mutex()
    private val lock = Any()
    private var pending: Job? = null

    /** What was saved last — read once, when the chat's ViewModel is created. */
    suspend fun saved(): String = store.read()

    /** The draft now reads [text]. Edits inside [saveDelay] of each other collapse into one write. */
    fun edited(text: String) {
        synchronized(lock) {
            pending?.cancel()
            pending = scope.launch {
                delay(saveDelay)
                writes.withLock { store.save(text) }
            }
        }
    }

    /**
     * Forgets the draft, including an edit still waiting to be written. Without dropping that edit
     * it could land after the clear and bring back the words of an account just signed out of.
     * The write lock orders this after a write already under way, so that one cannot win either.
     */
    suspend fun clear() {
        synchronized(lock) {
            pending?.cancel()
            pending = null
        }
        writes.withLock { store.clear() }
    }

    /**
     * [clear] for a caller whose own scope may end first: the draft is dropped now, and the clear
     * runs on this class's [scope]. A send that leaves the chat at once would otherwise cancel its
     * own clear mid-write, and the sent words would come back from disk.
     */
    fun discard() {
        synchronized(lock) {
            pending?.cancel()
            pending = null
        }
        scope.launch { writes.withLock { store.clear() } }
    }
}
