package com.jarvis.app.ui.apps.collections

import com.jarvis.app.data.apps.CollectionItemDto
import com.jarvis.app.data.apps.ItemDeletedDto
import com.jarvis.app.data.apps.SchemaStatusDto
import com.jarvis.app.data.apps.ItemResponseDto
import com.jarvis.app.data.network.ApiError
import com.jarvis.app.data.network.NetworkOutcome
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StatusChangesTest {

    @Test
    fun `the changes are one JSON object holding only the status`() {
        assertEquals("""{"status":"done"}""", statusChanges("done"))
    }

    @Test
    fun `a state name that needs escaping is escaped, not spliced in`() {
        val encoded = statusChanges("""we"ird\state""")

        assertEquals("""we"ird\state""", Json.parseToJsonElement(encoded).jsonObject.getValue("status").jsonPrimitive.content)
        assertEquals(setOf("status"), Json.parseToJsonElement(encoded).jsonObject.keys)
    }
}

class WriteResultTest {

    private fun failure(status: Int, code: String, message: String = "m") =
        NetworkOutcome.HttpFailure(status, ApiError(code, message))

    @Test
    fun `an answer reports the status the agent says the item has`() {
        val done = NetworkOutcome.Success(ItemResponseDto(CollectionItemDto(itemId = 1, status = "done")))

        assertEquals(WriteResult.Done("done", 1), toWriteResult(done))
    }

    @Test
    fun `the agent's not_found is gone, and its invalid_request keeps its words`() {
        assertEquals(WriteResult.Gone, toWriteResult(failure(404, "not_found")))
        assertEquals(
            WriteResult.Rejected("Unknown status."),
            toWriteResult(failure(422, "invalid_request", "Unknown status.")),
        )
    }

    @Test
    fun `the hub's own refusals are not a gone item or a refused edit`() {
        assertEquals(
            WriteResult.Failed("No such entry."),
            toWriteResult(failure(404, "unknown_entry", "No such entry.")),
        )
        assertEquals(
            WriteResult.Failed("Bad param."),
            toWriteResult(failure(422, "validation_error", "Bad param.")),
        )
    }

    @Test
    fun `silence, offline and the rest are failures with a reason`() {
        assertEquals(WriteResult.Failed("Jarvis didn't answer in time."), toWriteResult(NetworkOutcome.Timeout))
        assertEquals(
            WriteResult.Failed("Jarvis didn't answer in time."),
            toWriteResult(failure(504, "agent_timeout")),
        )
        assertEquals(WriteResult.Failed("You are offline."), toWriteResult(NetworkOutcome.Offline))
        assertEquals(WriteResult.Failed("Jarvis is unreachable."), toWriteResult(NetworkOutcome.Unreachable))
        assertEquals(
            WriteResult.Failed("Jarvis sent something this app could not read."),
            toWriteResult(NetworkOutcome.UnexpectedBody),
        )
        assertEquals(WriteResult.Failed("something went wrong."), toWriteResult(NetworkOutcome.HttpFailure(500, null)))
    }

    @Test
    fun `each result has the words the toast says`() {
        assertNull(failureMessage(WriteResult.Done("done", 1)))
        assertEquals("That item is gone.", failureMessage(WriteResult.Gone))
        assertEquals("Not a status.", failureMessage(WriteResult.Rejected("Not a status.")))
        assertEquals("Couldn't save — You are offline.", failureMessage(WriteResult.Failed("You are offline.")))
    }
}

class CheckboxModeTest {

    private val openDone = SchemaStatusDto(listOf("open", "done"), listOf("done"))

    @Test
    fun `a two-state list has a working checkbox`() {
        assertEquals(CheckboxMode.Enabled, checkboxMode(openDone, archived = false))
        assertEquals(CheckboxMode.Enabled, checkboxMode(SchemaStatusDto(listOf("unread", "read"), listOf("read")), archived = false))
        assertEquals(CheckboxMode.Enabled, checkboxMode(SchemaStatusDto(listOf("todo", "done"), listOf("done")), archived = false))
    }

    @Test
    fun `an archived one draws it and it does nothing`() {
        assertEquals(CheckboxMode.Disabled, checkboxMode(openDone, archived = true))
        assertEquals(CheckboxMode.Disabled, checkboxMode(SchemaStatusDto(listOf("unread", "read"), listOf("read")), archived = true))
    }

    @Test
    fun `any other status, or none, has no checkbox at all`() {
        val several = SchemaStatusDto(listOf("considering", "bought", "dropped"), listOf("bought", "dropped"))
        val manyOpen = SchemaStatusDto(listOf("a", "b", "done"), listOf("done"))

        assertEquals(CheckboxMode.None, checkboxMode(several, archived = false))
        assertEquals(CheckboxMode.None, checkboxMode(manyOpen, archived = false))
        assertEquals(CheckboxMode.None, checkboxMode(several, archived = true))
        assertEquals(CheckboxMode.None, checkboxMode(null, archived = false))
        assertEquals(CheckboxMode.None, checkboxMode(SchemaStatusDto(listOf("open", "done"), emptyList()), archived = false))
    }
}

class UndoCanActTest {

    @Test
    fun `an undo acts while its collection is open and its item is idle`() {
        assertEquals(true, undoCanAct(undoItem = 1, writing = emptySet(), collectionOpen = true))
        assertEquals(true, undoCanAct(undoItem = 1, writing = setOf(2), collectionOpen = true))
    }

    @Test
    fun `it is taken down once the collection is left`() {
        assertEquals(false, undoCanAct(undoItem = 1, writing = emptySet(), collectionOpen = false))
    }

    @Test
    fun `it is taken down while its item is being deleted, and once it is gone`() {
        assertEquals(false, undoCanAct(1, emptySet(), collectionOpen = true, deleting = setOf(1)))
        assertEquals(false, undoCanAct(1, emptySet(), collectionOpen = true, gone = setOf(1)))
        assertEquals(true, undoCanAct(1, emptySet(), collectionOpen = true, deleting = setOf(2), gone = setOf(3)))
    }

    @Test
    fun `it is taken down while its own item has a write in flight`() {
        assertEquals(false, undoCanAct(undoItem = 1, writing = setOf(1), collectionOpen = true))
    }
}

class DeleteMessagesTest {

    private fun failure(code: String, message: String = "m") =
        NetworkOutcome.HttpFailure(if (code == "not_found") 404 else 422, ApiError(code, message))

    @Test
    fun `a delete answer is the id that is gone`() {
        assertEquals(WriteResult.Done("", 7), toDeleteResult(NetworkOutcome.Success(ItemDeletedDto(7))))
    }

    @Test
    fun `not_found and invalid_request map as they do for any write`() {
        assertEquals(WriteResult.Gone, toDeleteResult(failure("not_found")))
        assertEquals(WriteResult.Rejected("Archived."), toDeleteResult(failure("invalid_request", "Archived.")))
        assertEquals(WriteResult.Failed("You are offline."), toDeleteResult(NetworkOutcome.Offline))
    }

    @Test
    fun `each result has the words a delete toast says`() {
        assertNull(deleteFailureMessage(WriteResult.Done("", 1)))
        assertEquals("That item was already deleted.", deleteFailureMessage(WriteResult.Gone))
        assertEquals("Archived.", deleteFailureMessage(WriteResult.Rejected("Archived.")))
        assertEquals("Couldn't delete — You are offline.", deleteFailureMessage(WriteResult.Failed("You are offline.")))
    }

    @Test
    fun `the question names the item and where it lives, and says it cannot be undone`() {
        assertEquals(
            "Delete “Passport” from Packing List? This can't be undone.",
            deleteQuestion("Passport", "Packing List"),
        )
        assertEquals(
            "Delete “כורסה” from רשימת קניות? This can't be undone.",
            deleteQuestion("כורסה", "רשימת קניות"),
        )
    }
}
