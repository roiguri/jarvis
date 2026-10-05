package com.jarvis.app.ui.apps.collections

import com.jarvis.app.data.apps.ItemDeletedDto
import com.jarvis.app.data.apps.ItemResponseDto
import com.jarvis.app.data.model.protocolJson
import com.jarvis.app.data.network.NetworkOutcome
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The `changes` param of `update_item` for a status change: one JSON object in one string.
 * Built with the JSON encoder, never by joining strings, so a state name with a quote or a
 * backslash in it is escaped rather than corrupting the object.
 */
fun statusChanges(status: String): String =
    protocolJson.encodeToString(JsonObject.serializer(), JsonObject(mapOf("status" to JsonPrimitive(status))))

/** What one `update_item` answer means for the screen. */
sealed interface WriteResult {
    /** The agent made the change; [status] is what it says the item now is, [itemId] which item. */
    data class Done(val status: String, val itemId: Int) : WriteResult

    /** The item, or its collection, no longer exists — deleted in chat since the list was read. */
    data object Gone : WriteResult

    /** The agent refused the change and said why in words meant to be read. */
    data class Rejected(val message: String) : WriteResult

    /** Nothing is known to have changed: the agent did not answer, or the call did not get through. */
    data class Failed(val reason: String) : WriteResult
}

private const val CODE_NOT_FOUND = "not_found"
private const val CODE_INVALID_REQUEST = "invalid_request"
private const val CODE_AGENT_TIMEOUT = "agent_timeout"

/**
 * Maps one relayed `update_item` answer. A pure function, like the read mappings.
 *
 * `not_found` and `invalid_request` are the agent's own words about the write and are matched on
 * its code rather than the HTTP status, since the hub answers 404 and 422 for its own
 * unknown-entry and validation refusals too, and those are not a deleted item or a refused edit.
 */
fun toWriteResult(outcome: NetworkOutcome<ItemResponseDto>): WriteResult =
    mapWrite(outcome) { WriteResult.Done(it.item.status.orEmpty(), it.item.itemId) }

/** The same mapping for `delete_item`, whose answer is only the id that is gone. */
fun toDeleteResult(outcome: NetworkOutcome<ItemDeletedDto>): WriteResult =
    mapWrite(outcome) { WriteResult.Done(status = "", itemId = it.deleted) }

private fun <T> mapWrite(outcome: NetworkOutcome<T>, done: (T) -> WriteResult): WriteResult = when (outcome) {
    is NetworkOutcome.Success -> done(outcome.body)
    NetworkOutcome.Timeout -> WriteResult.Failed("Jarvis didn't answer in time.")
    is NetworkOutcome.HttpFailure -> {
        val error = outcome.error
        when (error?.code) {
            CODE_NOT_FOUND -> WriteResult.Gone
            CODE_INVALID_REQUEST -> WriteResult.Rejected(error.message)
            CODE_AGENT_TIMEOUT -> WriteResult.Failed("Jarvis didn't answer in time.")
            else -> WriteResult.Failed(error?.message ?: "something went wrong.")
        }
    }
    NetworkOutcome.Offline -> WriteResult.Failed("You are offline.")
    NetworkOutcome.Unreachable -> WriteResult.Failed("Jarvis is unreachable.")
    NetworkOutcome.UnexpectedBody -> WriteResult.Failed("Jarvis sent something this app could not read.")
}

/**
 * What a toast says about a delete that did not land. `not_found` here is not a failure to
 * report so much as the answer the reader wanted — the item is gone — said in those words.
 */
fun deleteFailureMessage(result: WriteResult): String? = when (result) {
    is WriteResult.Done -> null
    WriteResult.Gone -> "That item was already deleted."
    is WriteResult.Rejected -> result.message
    is WriteResult.Failed -> "Couldn't delete — ${result.reason}"
}

/**
 * What a toast says about a write that did not land. [gone] names what `not_found` means for
 * the write: the item for an edit, the collection for an add.
 */
fun failureMessage(result: WriteResult, gone: String = "item"): String? = when (result) {
    is WriteResult.Done -> null
    WriteResult.Gone -> "That $gone is gone."
    is WriteResult.Rejected -> result.message
    is WriteResult.Failed -> "Couldn't save — ${result.reason}"
}

/**
 * Said after a status write that landed, with how to take it back. [undo] is the status the
 * item had before, or null when this message is itself the answer to an undo.
 */
data class WriteMessage(val text: String, val undo: UndoStatus? = null)

/** Putting [status] back on [itemId]. */
data class UndoStatus(val itemId: Int, val status: String)

/**
 * Whether the Undo on a toast can still do something. It cannot once the collection it belongs
 * to is left, and it would be ignored while its item has another write in flight — or is being
 * deleted, or already is: there is nothing left to put back — so the button is taken down in all cases rather than left on screen doing nothing.
 */
fun undoCanAct(
    undoItem: Int?,
    writing: Set<Int>,
    collectionOpen: Boolean,
    deleting: Set<Int> = emptySet(),
    gone: Set<Int> = emptySet(),
): Boolean =
    collectionOpen && undoItem !in writing && undoItem !in deleting && undoItem !in gone
