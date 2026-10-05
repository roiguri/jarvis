package com.jarvis.app.data.apps

import com.jarvis.app.data.model.protocolJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * **A real response, copied from the agent's own handoff — not a sketch.** Held as raw JSON
 * rather than built with the DTO constructors, because the failure this exists for is a wire
 * name that does not match its field (`open_count` against `openCount`), and a test that
 * constructs the object never sees the wire name at all.
 */
private const val HOME_JSON = """
{"collections": [
  {"collection_id": 3, "name": "Gift Ideas", "archived": false, "has_status": false,
   "open_count": null, "item_count": 1, "updated_at": "2026-10-04T22:05:40Z"},
  {"collection_id": 1, "name": "Shopping", "archived": false, "has_status": true,
   "open_count": 1, "item_count": 2, "updated_at": "2026-10-04T22:05:40Z"}
]}
"""

class CollectionsHomeDtoTest {

    private val home = protocolJson.decodeFromString(CollectionsHomeDto.serializer(), HOME_JSON)

    @Test
    fun `a has_status key on the wire is ignored, not a parse failure`() {
        // The sample carries it and the DTO does not: the client's Json ignores unknown keys.
        assertEquals(2, home.collections.size)
    }

    @Test
    fun `every snake_case field reaches its camelCase name`() {
        val shopping = home.collections[1]

        assertEquals(1, shopping.collectionId)
        assertEquals("Shopping", shopping.name)
        assertFalse(shopping.archived)
        assertEquals(1, shopping.openCount)
        assertEquals(2, shopping.itemCount)
        assertEquals("2026-10-04T22:05:40Z", shopping.updatedAt)
    }

    @Test
    fun `a collection with no status has a null open count, not zero`() {
        val gifts = home.collections[0]

        assertNull(gifts.openCount)
        assertEquals(1, gifts.itemCount)
    }

    @Test
    fun `the payload's order is kept as it arrives`() {
        // The agent sorts by name; this sample is deliberately not in id order, so a decode
        // that re-keyed by id would show up here.
        assertEquals(listOf(3, 1), home.collections.map { it.collectionId })
    }
}
