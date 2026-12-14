package com.jarvis.app.ui.apps.collections

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.jarvis.app.data.apps.AppQueryClient
import com.jarvis.app.data.apps.CollectionDetailDto
import com.jarvis.app.data.apps.CollectionItemDto
import com.jarvis.app.data.apps.CollectionsHomeDto
import com.jarvis.app.data.apps.ItemDeletedDto
import com.jarvis.app.data.apps.ItemResponseDto
import com.jarvis.app.data.apps.ResolvedFileDto
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.ui.apps.appRefreshErrorMessage
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.time.Instant

/**
 * What the home list is showing, or why it is not.
 *
 * The failure cases are kept apart for the same reason the other apps keep them apart: an
 * agent that never answered is not the same news as one that answered with an error, and
 * folding a silent agent into [Loaded] with nothing in it would read as "you have no
 * collections".
 */
sealed interface CollectionsUiState {
    data object Loading : CollectionsUiState

    data class Loaded(val home: CollectionsHome) : CollectionsUiState

    /** The agent never answered. Distinct from [Failed] so the screen can say which. */
    data object TimedOut : CollectionsUiState

    data class Failed(val message: String) : CollectionsUiState
}

/** What one opened collection is showing, or why it is not. */
sealed interface CollectionUiState {
    data object Loading : CollectionUiState

    data class Loaded(val detail: CollectionDetailDto) : CollectionUiState

    /** The agent never answered. Distinct from [Failed] so the screen can say which. */
    data object TimedOut : CollectionUiState

    data class Failed(val message: String) : CollectionUiState

    /**
     * The agent answered that this collection no longer exists — deleted in chat while the
     * home list on screen was stale. Not a failure: retrying can never bring it back.
     */
    data object Gone : CollectionUiState
}

/** An item the agent has just created, by id: what the screen scrolls to and flashes. */
data class AddedItem(
    val itemId: Int,
    val collectionId: Int,
    /** False when the add landed but the list could not be re-read, so the item is not on screen to find. */
    val listRefreshed: Boolean,
)

/** An added item is for the collection it was added to: one that arrives after leaving it is not. */
fun addedAppliesTo(event: AddedItem, openCollectionId: Int): Boolean = event.collectionId == openCollectionId

/**
 * The collection being looked at. [name] is what home already knew it as, so the header can
 * name it while its own answer is still on the way. [itemId] is the item whose sheet is open,
 * if any: the id and not the item, so the sheet always draws what the latest answer says.
 * [filters] are what the reader has narrowed it by; they live and die with the open collection,
 * so leaving it clears them.
 */
data class OpenCollection(
    val id: Int,
    val name: String,
    val state: CollectionUiState,
    val itemId: Int? = null,
    val filters: CollectionFilters = CollectionFilters(),
    /** Whether the open item's sheet is asking "delete this?". Belongs to that item, and to no other. */
    val confirmingDelete: Boolean = false,
)

/** Which level of the collections app failed a background refresh. */
enum class CollectionsRefreshTarget { HOME, COLLECTION }

/** Resolution state for one agent `file:…` id via `GET collections/file`. */
sealed interface FileResolution {
    data object Loading : FileResolution
    data class Ready(val attachment: Attachment) : FileResolution
    data class Failed(val message: String) : FileResolution
}

/** A non-fatal background refresh failure while cached content remains visible. */
data class CollectionsRefreshError(
    val message: String,
    val target: CollectionsRefreshTarget,
)

/**
 * The collections app's two levels: the home list, and one collection opened from it.
 *
 * **One instance spans both**, the way memory's spans its folders: the home list stays loaded
 * underneath an opened collection, so walking back out costs no wait. Which collection is open
 * is query state — opening one issues a load — so it lives here, and the screen replays it
 * across process death.
 */
class CollectionsViewModel(
    private val sessionRepository: SessionRepository,
    private val queryClient: AppQueryClient,
    private val ns: String,
    private val now: () -> Instant = Instant::now,
) : ViewModel() {

    private val _state = MutableStateFlow<CollectionsUiState>(CollectionsUiState.Loading)
    val state: StateFlow<CollectionsUiState> = _state.asStateFlow()

    private val _open = MutableStateFlow<OpenCollection?>(null)
    val open: StateFlow<OpenCollection?> = _open.asStateFlow()

    private val _refreshingHome = MutableStateFlow(false)
    val refreshingHome: StateFlow<Boolean> = _refreshingHome.asStateFlow()

    private val _refreshingCollection = MutableStateFlow(false)
    val refreshingCollection: StateFlow<Boolean> = _refreshingCollection.asStateFlow()

    private val _refreshErrors = Channel<CollectionsRefreshError>(Channel.BUFFERED)
    val refreshErrors: Flow<CollectionsRefreshError> = _refreshErrors.receiveAsFlow()

    /**
     * The status each recently written item should be drawn in, over the loaded answer and never
     * into it. An entry is put there when a write starts. **If the write fails the entry goes back
     * to what it was before that write** — gone, or an earlier landed write's state — and nothing
     * else needs undoing, since the answer underneath was never touched. **If
     * it lands, it stays until a fresh answer for the collection arrives** — the re-read after the
     * write, or any later load or retry — because until then the loaded answer still describes
     * the old state, and dropping the entry on a failed re-read would show the item back where it
     * was while a toast says it moved. Leaving the collection drops it too.
     */
    private val _pending = MutableStateFlow<Map<Int, String>>(emptyMap())
    val pending: StateFlow<Map<Int, String>> = _pending.asStateFlow()

    /**
     * Items with a write in flight, which take no second write. A landed write that is still
     * waiting for its re-read is in [pending] but no longer here, so it can be written again.
     */
    private val _writing = MutableStateFlow<Set<Int>>(emptySet())
    val writing: StateFlow<Set<Int>> = _writing.asStateFlow()

    /**
     * Items a checkbox has just moved, by whether they were closed beforehand, held in the tab
     * they left for [LINGER_MILLIS] so a tick does not read as a row vanishing.
     */
    private val _lingering = MutableStateFlow<Map<Int, Boolean>>(emptyMap())
    val lingering: StateFlow<Map<Int, Boolean>> = _lingering.asStateFlow()

    private val _messages = Channel<WriteMessage>(Channel.BUFFERED)

    /** What to tell the reader about writes that landed. Failures are told through [errors]. */
    val messages: Flow<WriteMessage> = _messages.receiveAsFlow()

    private val _errors = Channel<String>(Channel.BUFFERED)

    /** What to tell the reader about writes that did not land. */
    val errors: Flow<String> = _errors.receiveAsFlow()

    private val _deleting = MutableStateFlow<Set<Int>>(emptySet())

    /** Items with a delete in flight; the sheet disables both its buttons for them. */
    val deleting: StateFlow<Set<Int>> = _deleting.asStateFlow()

    private val _gone = MutableStateFlow<Set<Int>>(emptySet())

    /**
     * Items the agent has deleted that the loaded answer may still list, because the re-read after
     * the delete has not landed. The screen leaves them out; a fresh answer clears this.
     */
    val gone: StateFlow<Set<Int>> = _gone.asStateFlow()

    private val _adding = MutableStateFlow(false)

    /** Whether an add is in flight. Another add is ignored until it answers. */
    val adding: StateFlow<Boolean> = _adding.asStateFlow()

    private val _added = Channel<AddedItem>(Channel.BUFFERED)

    /** An item the agent has just created, said once its collection has been re-read. */
    val added: Flow<AddedItem> = _added.receiveAsFlow()

    private val _resolvedFiles = MutableStateFlow<Map<String, FileResolution>>(emptyMap())

    /** Agent `file:…` ids resolved to hub [Attachment]s through `GET collections/file`. */
    val resolvedFiles: StateFlow<Map<String, FileResolution>> = _resolvedFiles.asStateFlow()

    private val _baseUrl = MutableStateFlow<String?>(null)

    /** Active hub base URL for forming `/v1/attachments/{id}` URLs. */
    val baseUrl: StateFlow<String?> = _baseUrl.asStateFlow()

    // Bound concurrent thumbnail/file resolves so scrolling never crowds the hub's app-query park cap.
    private val fileResolveSemaphore = Semaphore(permits = MAX_CONCURRENT_FILE_RESOLVES)

    private var inFlight: Job? = null
    private var collectionJob: Job? = null
    private var refreshJob: Job? = null
    private val lingerJobs = mutableMapOf<Int, Job>()

    private var homeFetchedAtMs: Long? = null
    private val collectionFetchedAtMs = mutableMapOf<Int, Long>()
    private var homeDirty = false

    /** Orders re-reads of the open collection, so an older answer never lands over a newer one. */
    private var fetchSeq = 0L
    private var appliedSeq = 0L

    /**
     * When each landed write or delete took effect, as the [fetchSeq] then current. An overlay is
     * only redundant once an answer from a re-read that **started after** that moment is applied:
     * a re-read already in flight when the write landed can still describe the old state, and
     * letting it clear the overlay would put the item back where it was — for good if the write's
     * own re-read then fails.
     */
    private val landedAt = mutableMapOf<Int, Long>()

    init {
        queryClient.peekMemory(
            ns = ns,
            entryId = ENTRY_HOME,
            params = emptyMap(),
            deserializer = CollectionsHomeDto.serializer(),
        )?.let { cached ->
            _state.value = toCollectionsUiState(NetworkOutcome.Success(cached.value))
            homeFetchedAtMs = cached.fetchedAtMs
            _refreshingHome.value = true
        }
        load()
    }

    /** Opens [id], called [name] on the list it was tapped from. */
    fun openCollection(id: Int, name: String) {
        loadCollection(id, name)
    }

    /** Opens [itemId]'s sheet over the collection, when the collection is loaded and has it. */
    fun openItem(itemId: Int) {
        val current = _open.value ?: return
        val loaded = current.state as? CollectionUiState.Loaded ?: return
        if (loaded.detail.items.none { it.itemId == itemId }) return
        // A confirmation is for the item it was asked about: another item starts with none.
        _open.value = current.copy(itemId = itemId, confirmingDelete = false)
    }

    /** Picks one section ([NO_SECTION_KEY] for the items with none), or every section for null. */
    fun pickSection(key: String?) {
        updateFilters { it.copy(section = key) }
    }

    /** Adds [tag] to the chosen tags, or takes it off if it is already there. */
    fun toggleTag(tag: String) {
        updateFilters { it.copy(tags = if (tag in it.tags) it.tags - tag else it.tags + tag) }
    }

    fun clearTags() {
        updateFilters { it.copy(tags = emptyList()) }
    }

    fun clearFilters() {
        updateFilters { CollectionFilters() }
    }

    private fun updateFilters(change: (CollectionFilters) -> CollectionFilters) {
        val current = _open.value ?: return
        _open.value = current.copy(filters = change(current.filters))
    }

    /** The checkbox on a row of a two-state list: a closed item goes back to open, any other closes. */
    fun toggleItem(itemId: Int) {
        val item = loadedItem(itemId) ?: return
        val status = (_open.value?.state as? CollectionUiState.Loaded)?.detail?.collection?.schema?.status
        if (!isTwoState(status) || status == null) return
        // From what is drawn, which can be a landed write the loaded answer has not caught up with.
        val shown = _pending.value[itemId] ?: item.status
        val closing = shown !in status.closed
        writeStatus(itemId, if (closing) closedState(status) else openState(status), WriteKind.Check, closing)
    }

    /** One of the sheet's state buttons. */
    fun setStatus(itemId: Int, status: String) {
        writeStatus(itemId, status, WriteKind.Sheet, closing = false)
    }

    /**
     * Takes a status write back, from the item and status the toast captured. **It does not
     * consult the loaded list**: the list can have moved on, or been left, since the toast was
     * shown, and an undo that quietly did nothing would be worse than one that says the item is
     * gone. Says nothing when it works — the list moving is the answer — and takes no second
     * write for an item that has one in flight.
     */
    fun undo(undo: UndoStatus) {
        if (undo.itemId in _writing.value) return
        startWrite(
            itemId = undo.itemId,
            status = undo.status,
            kind = WriteKind.Undo,
            previous = null,
            closing = false,
            collectionId = _open.value?.id,
            wasClosed = null,
        )
    }

    private enum class WriteKind { Check, Sheet, Undo }

    private fun loadedItem(itemId: Int): CollectionItemDto? =
        ((_open.value?.state as? CollectionUiState.Loaded)?.detail?.items)?.firstOrNull { it.itemId == itemId }

    /**
     * **One write per item at a time.** A tap on an item that has one in flight is ignored, not
     * queued: queued, a fast second tap would send "open" behind "done" and leave the item in a
     * state the reader saw flicker through but never chose; ignored, the first tap simply
     * finishes and the next one is a fresh decision. Different items write independently.
     *
     * **Nothing is shown as changed until the agent has said so**, then the open collection is
     * re-read rather than patched from the reply: the agent owns an item's closed flag, its
     * place in the order and the counts, and rebuilding any of them here would be a second,
     * drifting copy of its rules.
     */
    private fun writeStatus(itemId: Int, status: String, kind: WriteKind, closing: Boolean) {
        val current = _open.value ?: return
        val loaded = current.state as? CollectionUiState.Loaded ?: return
        if (loaded.detail.collection.archived) return
        val item = loadedItem(itemId) ?: return
        val previous = _pending.value[itemId] ?: item.status ?: return
        if (previous == status || busyWith(itemId) || itemId in _gone.value) return
        startWrite(
            itemId = itemId,
            status = status,
            kind = kind,
            previous = previous,
            closing = closing,
            collectionId = current.id,
            wasClosed = if (kind == WriteKind.Check) !closing else null,
        )
    }

    private fun startWrite(
        itemId: Int,
        status: String,
        kind: WriteKind,
        previous: String?,
        closing: Boolean,
        collectionId: Int?,
        wasClosed: Boolean?,
    ) {
        // What was drawn before this write, which a failure puts back: an earlier write that has
        // landed and is waiting for its re-read is still the truth, and erasing it would show the
        // row reverting against that write's toast.
        val before = _pending.value[itemId]
        _writing.value = _writing.value + itemId
        _pending.value = _pending.value + (itemId to status)
        if (wasClosed != null) startLinger(itemId, wasClosed)

        viewModelScope.launch {
            try {
                when (val result = sendStatus(itemId, status)) {
                    is WriteResult.Done -> {
                        // The write has landed, so the item takes another; its overlay stays in
                        // [pending] until the re-read below, or a later one, shows the new state.
                        _writing.value = _writing.value - itemId
                        landedAt[itemId] = fetchSeq
                        if (collectionId != null) refetchOpen(collectionId)
                        onWriteLanded()
                        if (kind != WriteKind.Undo && previous != null) {
                            _messages.trySend(
                                WriteMessage(
                                    text = successText(kind, status, result.status, closing),
                                    undo = UndoStatus(itemId, previous),
                                ),
                            )
                        }
                    }
                    WriteResult.Gone -> {
                        dropWrite(itemId, before)
                        if (collectionId != null) refetchOpen(collectionId)
                        onWriteLanded()
                        failureMessage(result)?.let { _errors.trySend(it) }
                    }
                    else -> {
                        dropWrite(itemId, before)
                        failureMessage(result)?.let { _errors.trySend(it) }
                    }
                }
            } finally {
                _writing.value = _writing.value - itemId
            }
        }
    }

    /**
     * A write that did not land: nothing was changed, so its linger goes and the overlay returns to
     * what it was before the write, which is nothing unless an earlier write is still waiting.
     */
    private fun dropWrite(itemId: Int, before: String?) {
        _writing.value = _writing.value - itemId
        _pending.value = if (before == null) _pending.value - itemId else _pending.value + (itemId to before)
        endLinger(itemId)
    }

    /**
     * A fresh answer for the collection has been applied. [answerSeq] is when its read started: an
     * overlay is dropped only if its write landed before that. Null, for leaving the collection,
     * drops every one that is not still in flight.
     */
    private fun clearLanded(answerSeq: Long?) {
        fun covered(id: Int) = answerSeq == null || (landedAt[id] ?: Long.MIN_VALUE) < answerSeq
        _pending.value = _pending.value.filterKeys { it in _writing.value || !covered(it) }
        _gone.value = _gone.value.filterTo(mutableSetOf()) { !covered(it) }
        landedAt.keys.removeAll { covered(it) && it !in _pending.value && it !in _gone.value }
    }

    /**
     * Adds an item to the open collection. [section] is sent only when one is chosen **and** the
     * collection has sections: the agent refuses a section on one that does not, so the check is
     * here as well as in the picker. Nothing is inserted locally: the collection is re-read, and
     * the new item arrives with the agent's own position, status and times.
     *
     * One add at a time — a second submit while one is in flight is ignored, since a repeated
     * Enter would otherwise create the same item twice. A failure says why and leaves the draft
     * with the caller; only a success is announced through [added], which is when it should clear.
     *
     * The confirmation carries no Undo: taking an add back is a delete, and that is its own
     * confirmed action, not one tap on a toast.
     */
    fun addItem(title: String, section: String?) {
        val current = _open.value ?: return
        val loaded = current.state as? CollectionUiState.Loaded ?: return
        if (loaded.detail.collection.archived) return
        val trimmed = title.trim()
        if (trimmed.isEmpty() || _adding.value) return
        val sent = section?.takeIf { it.isNotBlank() && loaded.detail.collection.schema.sections }
        val collectionId = current.id
        val collectionName = loaded.detail.collection.name.ifEmpty { current.name }

        _adding.value = true
        viewModelScope.launch {
            try {
                when (val result = sendAdd(collectionId, trimmed, sent)) {
                    is WriteResult.Done -> {
                        // The add has landed, so a retype would make a duplicate: whatever happens
                        // to the re-read, the draft clears and the reader is told it went in.
                        val refreshed = refetchOpen(collectionId) || refetchOpen(collectionId)
                        onWriteLanded()
                        if (refreshed) showNewItem(collectionId, sent)
                        _added.trySend(AddedItem(result.itemId, collectionId, refreshed))
                        val where = sent ?: collectionName
                        _messages.trySend(
                            WriteMessage(if (refreshed) "Added to $where" else "Added to $where — couldn't refresh the list"),
                        )
                    }
                    WriteResult.Gone -> {
                        refetchOpen(collectionId)
                        onWriteLanded()
                        failureMessage(result, gone = "collection")?.let { _errors.trySend(it) }
                    }
                    else -> failureMessage(result, gone = "collection")?.let { _errors.trySend(it) }
                }
            } finally {
                _adding.value = false
            }
        }
    }

    /**
     * Takes off any filter the new item would not pass, so that adding never ends with the item
     * hidden: a new item carries no tags, and sits in [section] (or none).
     */
    private fun showNewItem(collectionId: Int, section: String?) {
        val current = _open.value?.takeIf { it.id == collectionId } ?: return
        val where = section ?: NO_SECTION_KEY
        val filters = current.filters
        _open.value = current.copy(
            filters = CollectionFilters(
                section = filters.section?.takeIf { it == where },
                tags = emptyList(),
            ),
        )
    }

    private suspend fun sendAdd(collectionId: Int, title: String, section: String?): WriteResult {
        val session = sessionRepository.currentSession() ?: return WriteResult.Failed("You are not signed in.")
        val outcome = queryClient.post(
            baseUrl = session.connection.baseUrl,
            token = session.token,
            ns = ns,
            entryId = ENTRY_QUICK_ADD,
            params = buildMap {
                put(PARAM_COLLECTION_ID, collectionId.toString())
                put(PARAM_TITLE, title)
                if (section != null) put(PARAM_SECTION, section)
            },
            deserializer = ItemResponseDto.serializer(),
        )
        return toWriteResult(outcome)
    }

    private fun successText(kind: WriteKind, asked: String, answered: String, closing: Boolean): String = when (kind) {
        // The agent's own words for the states, so the toast names where the item went.
        WriteKind.Check -> if (closing) "Marked $asked" else "Moved back to $asked"
        else -> "Moved to ${answered.ifEmpty { asked }.replaceFirstChar { it.uppercase() }}"
    }

    private suspend fun sendStatus(itemId: Int, status: String): WriteResult {
        val session = sessionRepository.currentSession() ?: return WriteResult.Failed("You are not signed in.")
        val outcome = queryClient.post(
            baseUrl = session.connection.baseUrl,
            token = session.token,
            ns = ns,
            entryId = ENTRY_UPDATE_ITEM,
            params = mapOf(
                PARAM_ITEM_ID to itemId.toString(),
                PARAM_CHANGES to statusChanges(status),
            ),
            deserializer = ItemResponseDto.serializer(),
        )
        return toWriteResult(outcome)
    }

    private fun startLinger(itemId: Int, wasClosed: Boolean) {
        _lingering.value = _lingering.value + (itemId to wasClosed)
        lingerJobs.remove(itemId)?.cancel()
        lingerJobs[itemId] = viewModelScope.launch {
            delay(LINGER_MILLIS)
            _lingering.value = _lingering.value - itemId
        }
    }

    private fun endLinger(itemId: Int) {
        lingerJobs.remove(itemId)?.cancel()
        _lingering.value = _lingering.value - itemId
    }

    /**
     * Re-reads the open collection **without blanking it**. Only an answer changes anything: a
     * failed re-read leaves what is on screen, the same call [refreshHome] makes. Returns whether
     * an answer arrived.
     */
    private suspend fun refetchOpen(id: Int): Boolean {
        val session = sessionRepository.currentSession() ?: return false
        val seq = ++fetchSeq
        val outcome = queryClient.get(
            baseUrl = session.connection.baseUrl,
            token = session.token,
            ns = ns,
            entryId = ENTRY_COLLECTION,
            params = collectionParams(id),
            deserializer = CollectionDetailDto.serializer(),
        )
        val next = toCollectionUiState(outcome)
        if (next is CollectionUiState.Gone) evictCollection(id)
        if (next !is CollectionUiState.Loaded && next !is CollectionUiState.Gone) return false
        if (next is CollectionUiState.Loaded) {
            collectionFetchedAtMs[id] = now().toEpochMilli()
        }
        // An answer was had, which is all a caller asking "did the re-read work" needs — even if
        // the collection was left, or a newer answer got there first, and this one is not applied.
        val current = _open.value ?: return true
        if (current.id != id || seq < appliedSeq) return true
        appliedSeq = seq
        clearLanded(seq)
        _open.value = when (next) {
            is CollectionUiState.Loaded -> current.withDetail(next.detail)
            CollectionUiState.Gone -> current.copy(state = CollectionUiState.Gone, itemId = null, confirmingDelete = false)
        }
        return true
    }

    fun closeItem() {
        _open.value = _open.value?.copy(itemId = null, confirmingDelete = false)
    }

    /** The sheet's Delete item: asks for confirmation, when this item can be deleted now. */
    fun askDelete() {
        val current = _open.value ?: return
        val itemId = current.itemId ?: return
        val loaded = current.state as? CollectionUiState.Loaded ?: return
        if (loaded.detail.collection.archived || busyWith(itemId)) return
        _open.value = current.copy(confirmingDelete = true)
    }

    /** Keep: back to the plain footer, nothing deleted. */
    fun keepItem() {
        _open.value = _open.value?.copy(confirmingDelete = false)
    }

    /** An item with a status write or a delete in flight takes no other write — see [deleteItem]. */
    private fun busyWith(itemId: Int): Boolean = itemId in _writing.value || itemId in _deleting.value

    /**
     * The sheet's confirmed Delete. **One write per item, whichever kind**: a delete in flight
     * blocks status taps on that item and the status write in flight blocks the delete, rather
     * than racing — a status landing on an item the same moment it is deleted would answer
     * `not_found` for a write the reader thought they had made.
     *
     * Nothing is hidden until the agent says the item is gone. Then it is **hidden by an overlay
     * until a fresh answer arrives**, so a failed re-read never leaves something the agent has
     * deleted on screen, and — the other half — a delete that failed hides nothing that still
     * exists. A landed delete says what went and carries no Undo: `quick_add` takes a title and a
     * section and nothing else, so it could not give the item back with its notes, fields and
     * status, and an Undo that restored something different would be worse than none.
     *
     * `not_found` means the item was already gone (deleted in chat), which is what the reader
     * wanted: it closes and hides the same way and says so. Any other failure keeps the sheet open
     * with the confirmation reset, so it can be tried again.
     */
    fun confirmDelete() {
        val current = _open.value ?: return
        val itemId = current.itemId ?: return
        if (!current.confirmingDelete || busyWith(itemId)) return
        val loaded = current.state as? CollectionUiState.Loaded ?: return
        if (loaded.detail.collection.archived) return
        val title = loadedItem(itemId)?.title ?: return
        val collectionId = current.id

        _deleting.value = _deleting.value + itemId
        viewModelScope.launch {
            try {
                when (val result = sendDelete(itemId)) {
                    is WriteResult.Done, WriteResult.Gone -> {
                        _deleting.value = _deleting.value - itemId
                        _gone.value = _gone.value + itemId
                        landedAt[itemId] = fetchSeq
                        closeItem()
                        refetchOpen(collectionId)
                        onWriteLanded()
                        if (result is WriteResult.Done) {
                            _messages.trySend(WriteMessage("Deleted “$title”"))
                        } else {
                            deleteFailureMessage(result)?.let { _errors.trySend(it) }
                        }
                    }
                    else -> {
                        keepItem()
                        deleteFailureMessage(result)?.let { _errors.trySend(it) }
                    }
                }
            } finally {
                _deleting.value = _deleting.value - itemId
            }
        }
    }

    private suspend fun sendDelete(itemId: Int): WriteResult {
        val session = sessionRepository.currentSession() ?: return WriteResult.Failed("You are not signed in.")
        val outcome = queryClient.post(
            baseUrl = session.connection.baseUrl,
            token = session.token,
            ns = ns,
            entryId = ENTRY_DELETE_ITEM,
            params = mapOf(PARAM_ITEM_ID to itemId.toString()),
            deserializer = ItemDeletedDto.serializer(),
        )
        return toDeleteResult(outcome)
    }

    /**
     * One step back: the sheet if one is open, otherwise the collection. A no-op when neither
     * is, so the caller can leave the gesture to the platform.
     */
    fun back() {
        if (_open.value?.itemId != null) closeItem() else closeCollection()
    }

    /** Back to the list. A no-op when nothing is open. */
    fun closeCollection() {
        if (_open.value == null) return
        collectionJob?.cancel()
        _refreshingCollection.value = false
        _open.value = null
        // The overlay belongs to the collection on screen and does not outlive it.
        clearLanded(null)
        if (_state.value is CollectionsUiState.Loaded) {
            homeDirty = false
            refreshHome()
        } else if (homeDirty) {
            homeDirty = false
            if (_state.value !is CollectionsUiState.Loading) _state.value = CollectionsUiState.Loading
            load()
        }
    }

    fun retryCollection() {
        val current = _open.value ?: return
        if (_refreshingCollection.value || current.state is CollectionUiState.Loading) return
        loadCollection(
            id = current.id,
            name = current.name,
            itemId = current.itemId,
            filters = current.filters,
            preserveLoaded = current.state is CollectionUiState.Loaded,
        )
    }

    /** Re-enters a collection, and the sheet over it, that the screen remembered across process death. */
    fun restore(id: Int, itemId: Int?) {
        if (_open.value?.id != id) loadCollection(id, name = "", itemId = itemId)
    }

    fun retry() {
        if (_refreshingHome.value || _state.value is CollectionsUiState.Loading) return
        if (_state.value !is CollectionsUiState.Loaded) {
            _state.value = CollectionsUiState.Loading
        }
        load()
    }

    private fun load() {
        inFlight?.cancel()
        refreshJob?.cancel()
        inFlight = viewModelScope.launch {
            if (_state.value !is CollectionsUiState.Loaded) {
                _refreshingHome.value = false
                queryClient.peek(
                    ns = ns,
                    entryId = ENTRY_HOME,
                    params = emptyMap(),
                    deserializer = CollectionsHomeDto.serializer(),
                )?.let { cached ->
                    _state.value = toCollectionsUiState(NetworkOutcome.Success(cached.value))
                    homeFetchedAtMs = cached.fetchedAtMs
                    _refreshingHome.value = true
                }
            } else {
                _refreshingHome.value = true
            }

            val session = sessionRepository.currentSession()
            if (session == null) {
                _refreshingHome.value = false
                if (_state.value !is CollectionsUiState.Loaded) {
                    _state.value = CollectionsUiState.Failed("You are not signed in.")
                }
                return@launch
            }
            val outcome = queryClient.get(
                baseUrl = session.connection.baseUrl,
                token = session.token,
                ns = ns,
                entryId = ENTRY_HOME,
                params = emptyMap(),
                deserializer = CollectionsHomeDto.serializer(),
            )
            _refreshingHome.value = false
            when (outcome) {
                is NetworkOutcome.Success -> {
                    homeFetchedAtMs = now().toEpochMilli()
                    homeDirty = false
                    _state.value = toCollectionsUiState(outcome)
                }
                else -> {
                    if (_state.value is CollectionsUiState.Loaded) {
                        _refreshErrors.trySend(
                            CollectionsRefreshError(
                                message = appRefreshErrorMessage(outcome, homeFetchedAtMs, now()),
                                target = CollectionsRefreshTarget.HOME,
                            ),
                        )
                    } else {
                        _state.value = toCollectionsUiState(outcome)
                    }
                }
            }
        }
    }

    private fun loadCollection(
        id: Int,
        name: String,
        itemId: Int? = null,
        filters: CollectionFilters = CollectionFilters(),
        preserveLoaded: Boolean = false,
    ) {
        collectionJob?.cancel()
        // Any silent re-read started before this one is older than what is about to be asked.
        val loadSeq = ++fetchSeq
        appliedSeq = loadSeq
        val params = collectionParams(id)

        if (preserveLoaded && _open.value?.let { it.id == id && it.state is CollectionUiState.Loaded } == true) {
            _refreshingCollection.value = true
        } else {
            val cached = queryClient.peekMemory(
                ns = ns,
                entryId = ENTRY_COLLECTION,
                params = params,
                deserializer = CollectionDetailDto.serializer(),
            )
            if (cached != null) {
                // Cached reads are older than any landed write overlay, so they must never clear overlays.
                _open.value = OpenCollection(id, name, CollectionUiState.Loading, itemId, filters)
                    .withDetail(cached.value)
                collectionFetchedAtMs[id] = cached.fetchedAtMs
                _refreshingCollection.value = true
            } else {
                _open.value = OpenCollection(id, name, CollectionUiState.Loading, itemId, filters)
                _refreshingCollection.value = false
            }
        }

        collectionJob = viewModelScope.launch {
            if (_open.value?.state !is CollectionUiState.Loaded) {
                queryClient.peek(
                    ns = ns,
                    entryId = ENTRY_COLLECTION,
                    params = params,
                    deserializer = CollectionDetailDto.serializer(),
                )?.let { cached ->
                    val current = _open.value
                    if (current != null && current.id == id && appliedSeq == loadSeq) {
                        // Cached reads must never clear landed write overlays.
                        _open.value = current.withDetail(cached.value)
                        collectionFetchedAtMs[id] = cached.fetchedAtMs
                        _refreshingCollection.value = true
                    }
                }
            } else {
                _refreshingCollection.value = true
            }

            val session = sessionRepository.currentSession()
            if (session == null) {
                _refreshingCollection.value = false
                val current = _open.value
                if (current != null && current.id == id && loadSeq >= appliedSeq && current.state !is CollectionUiState.Loaded) {
                    _open.value = current.copy(state = CollectionUiState.Failed("You are not signed in."))
                }
                return@launch
            }
            val outcome = queryClient.get(
                baseUrl = session.connection.baseUrl,
                token = session.token,
                ns = ns,
                entryId = ENTRY_COLLECTION,
                params = params,
                deserializer = CollectionDetailDto.serializer(),
            )
            _refreshingCollection.value = false

            val current = _open.value ?: return@launch
            if (current.id != id || loadSeq < appliedSeq) return@launch
            val next = toCollectionUiState(outcome)
            when (next) {
                is CollectionUiState.Loaded -> {
                    appliedSeq = loadSeq
                    clearLanded(loadSeq)
                    collectionFetchedAtMs[id] = now().toEpochMilli()
                    // A sheet closes only once an answer arrives that no longer has its item.
                    _open.value = current.withDetail(next.detail)
                }
                CollectionUiState.Gone -> {
                    evictCollection(id)
                    appliedSeq = loadSeq
                    clearLanded(loadSeq)
                    _open.value = current.copy(state = CollectionUiState.Gone, itemId = null, confirmingDelete = false)
                    // The list on screen behind it is what sent us here and it is now known to be stale.
                    refreshHome()
                }
                else -> {
                    if (current.state is CollectionUiState.Loaded) {
                        _refreshErrors.trySend(
                            CollectionsRefreshError(
                                message = appRefreshErrorMessage(outcome, collectionFetchedAtMs[id], now()),
                                target = CollectionsRefreshTarget.COLLECTION,
                            ),
                        )
                    } else {
                        _open.value = current.copy(state = next)
                    }
                }
            }
        }
    }

    /**
     * Item writes inside an open collection defer home refresh until [closeCollection] so edits
     * spend one relay query instead of two; writes landed outside an open collection refresh at once.
     */
    private fun onWriteLanded() {
        homeDirty = true
        if (_open.value == null) refreshHome()
    }

    private fun collectionParams(id: Int): Map<String, String> = mapOf(PARAM_COLLECTION_ID to id.toString())

    private fun OpenCollection.withDetail(detail: CollectionDetailDto): OpenCollection {
        val keep = itemId?.takeIf { shown -> detail.items.any { it.itemId == shown } }
        return copy(
            state = CollectionUiState.Loaded(detail),
            itemId = keep,
            confirmingDelete = if (keep != null) confirmingDelete else false,
        )
    }

    private suspend fun evictCollection(id: Int) {
        queryClient.evict(ns, ENTRY_COLLECTION, collectionParams(id))
        collectionFetchedAtMs.remove(id)
    }

    /**
     * Re-reads home **without ever blanking it**: the loaded list stays on screen while the
     * answer is on the way, and a refresh that fails changes nothing. The list was true a
     * moment ago and a failed re-read does not make it false, so replacing it with an error
     * would be the screen reporting less than it knows.
     */
    private fun refreshHome() {
        if (_state.value !is CollectionsUiState.Loaded) return
        // An earlier initial/retry load would otherwise risk landing over this fresher refresh.
        inFlight?.cancel()
        _refreshingHome.value = false
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            val session = sessionRepository.currentSession() ?: return@launch
            val outcome = queryClient.get(
                baseUrl = session.connection.baseUrl,
                token = session.token,
                ns = ns,
                entryId = ENTRY_HOME,
                params = emptyMap(),
                deserializer = CollectionsHomeDto.serializer(),
            )
            if (outcome is NetworkOutcome.Success) {
                homeFetchedAtMs = now().toEpochMilli()
                homeDirty = false
                _state.value = toCollectionsUiState(outcome)
            }
        }
    }

    /**
     * Ensures [fileId] is resolved to a hub [Attachment] via `GET collections/file`.
     * Idempotent while loading or already ready; bounded to [MAX_CONCURRENT_FILE_RESOLVES] in flight.
     */
    fun ensureFileResolved(fileId: String, forceRetry: Boolean = false) {
        val current = _resolvedFiles.value[fileId]
        if (!forceRetry && (current is FileResolution.Ready || current is FileResolution.Loading)) {
            return
        }
        val cached = queryClient.peekMemory(
            ns = ns,
            entryId = ENTRY_FILE,
            params = mapOf(PARAM_FILE_ID to fileId),
            deserializer = ResolvedFileDto.serializer(),
        )
        if (cached != null) {
            _resolvedFiles.value = _resolvedFiles.value + (fileId to FileResolution.Ready(cached.value.toAttachment()))
            if (_baseUrl.value == null) {
                viewModelScope.launch {
                    _baseUrl.value = sessionRepository.currentSession()?.connection?.baseUrl
                }
            }
            return
        }
        _resolvedFiles.value = _resolvedFiles.value + (fileId to FileResolution.Loading)
        viewModelScope.launch {
            fileResolveSemaphore.withPermit {
                fetchFile(fileId)
            }
        }
    }

    /** Resolves [fileId] immediately for a user tap (e.g. opening a gallery or document). */
    suspend fun resolveFileNow(fileId: String): Attachment? {
        (_resolvedFiles.value[fileId] as? FileResolution.Ready)?.let { return it.attachment }
        _resolvedFiles.value = _resolvedFiles.value + (fileId to FileResolution.Loading)
        return fetchFile(fileId)
    }

    private suspend fun fetchFile(fileId: String): Attachment? {
        val session = sessionRepository.currentSession()
        if (session == null) {
            _resolvedFiles.value = _resolvedFiles.value + (fileId to FileResolution.Failed("Not signed in."))
            return null
        }
        _baseUrl.value = session.connection.baseUrl
        val outcome = queryClient.get(
            baseUrl = session.connection.baseUrl,
            token = session.token,
            ns = ns,
            entryId = ENTRY_FILE,
            params = mapOf(PARAM_FILE_ID to fileId),
            deserializer = ResolvedFileDto.serializer(),
        )
        return when (outcome) {
            is NetworkOutcome.Success -> {
                val attachment = outcome.body.toAttachment()
                _resolvedFiles.value = _resolvedFiles.value + (fileId to FileResolution.Ready(attachment))
                attachment
            }
            NetworkOutcome.Timeout -> {
                _resolvedFiles.value = _resolvedFiles.value + (fileId to FileResolution.Failed("Timed out"))
                null
            }
            NetworkOutcome.Offline -> {
                _resolvedFiles.value = _resolvedFiles.value + (fileId to FileResolution.Failed("Offline"))
                null
            }
            is NetworkOutcome.HttpFailure -> {
                val msg = outcome.error?.message ?: "Couldn't load file"
                _resolvedFiles.value = _resolvedFiles.value + (fileId to FileResolution.Failed(msg))
                null
            }
            NetworkOutcome.Unreachable -> {
                _resolvedFiles.value = _resolvedFiles.value + (fileId to FileResolution.Failed("Unreachable"))
                null
            }
            NetworkOutcome.UnexpectedBody -> {
                _resolvedFiles.value = _resolvedFiles.value + (fileId to FileResolution.Failed("Unreadable file response"))
                null
            }
        }
    }

    companion object {
        const val ENTRY_HOME = "home"
        const val ENTRY_COLLECTION = "collection"
        const val ENTRY_FILE = "file"
        const val ENTRY_UPDATE_ITEM = "update_item"
        const val ENTRY_QUICK_ADD = "quick_add"
        const val ENTRY_DELETE_ITEM = "delete_item"
        const val PARAM_TITLE = "title"
        const val PARAM_SECTION = "section"
        const val PARAM_COLLECTION_ID = "collection_id"
        const val PARAM_ITEM_ID = "item_id"
        const val PARAM_CHANGES = "changes"
        const val PARAM_FILE_ID = "file_id"
        private const val MAX_CONCURRENT_FILE_RESOLVES = 2

        /** How long a ticked row stays where it was before it moves tabs. */
        const val LINGER_MILLIS = 1_300L

        fun factory(
            sessionRepository: SessionRepository,
            queryClient: AppQueryClient,
            ns: String,
        ) = viewModelFactory {
            initializer { CollectionsViewModel(sessionRepository, queryClient, ns) }
        }
    }
}

private const val CODE_AGENT_TIMEOUT = "agent_timeout"
private const val CODE_NOT_FOUND = "not_found"

/** Maps one relayed `collection` answer onto what its screen shows. A pure function, like the home one. */
fun toCollectionUiState(outcome: NetworkOutcome<CollectionDetailDto>): CollectionUiState =
    when (outcome) {
        is NetworkOutcome.Success -> CollectionUiState.Loaded(outcome.body)
        NetworkOutcome.Timeout -> CollectionUiState.TimedOut
        is NetworkOutcome.HttpFailure -> when (outcome.error?.code) {
            CODE_AGENT_TIMEOUT -> CollectionUiState.TimedOut
            // Matched on the agent's code rather than the 404 status: the hub answers 404 for
            // its own unknown app and entry too, and those are not a deleted collection.
            CODE_NOT_FOUND -> CollectionUiState.Gone
            else -> CollectionUiState.Failed(
                outcome.error?.message ?: "Jarvis could not read this collection.",
            )
        }
        NetworkOutcome.Offline -> CollectionUiState.Failed("You are offline.")
        NetworkOutcome.Unreachable -> CollectionUiState.Failed("Jarvis is unreachable.")
        NetworkOutcome.UnexpectedBody ->
            CollectionUiState.Failed("Jarvis sent something this app could not read.")
    }

/**
 * Maps one relayed answer onto what the screen shows. A pure function, not a method, so it
 * is testable with no [CollectionsViewModel] and no session to fake.
 */
fun toCollectionsUiState(outcome: NetworkOutcome<CollectionsHomeDto>): CollectionsUiState =
    when (outcome) {
        is NetworkOutcome.Success -> CollectionsUiState.Loaded(groupHome(outcome.body.collections))
        // The hub's own timeout and the socket's are the same news to a reader: the agent did
        // not answer. They differ only in whose patience ran out first.
        NetworkOutcome.Timeout -> CollectionsUiState.TimedOut
        is NetworkOutcome.HttpFailure ->
            if (outcome.error?.code == CODE_AGENT_TIMEOUT) {
                CollectionsUiState.TimedOut
            } else {
                CollectionsUiState.Failed(outcome.error?.message ?: "Jarvis could not read your collections.")
            }
        NetworkOutcome.Offline -> CollectionsUiState.Failed("You are offline.")
        NetworkOutcome.Unreachable -> CollectionsUiState.Failed("Jarvis is unreachable.")
        NetworkOutcome.UnexpectedBody ->
            CollectionsUiState.Failed("Jarvis sent something this app could not read.")
    }
