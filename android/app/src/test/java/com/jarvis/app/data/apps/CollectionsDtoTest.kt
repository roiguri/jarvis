package com.jarvis.app.data.apps

import com.jarvis.app.data.model.protocolJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import kotlinx.serialization.json.JsonPrimitive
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

private const val SHOPPING_JSON = """
{"collection": {
   "collection_id": 1, "name": "Shopping", "archived": false, "has_status": true,
   "open_count": 1, "item_count": 2, "updated_at": "2026-10-04T22:05:40Z",
   "schema": {
     "fields": [{"name": "url", "type": "url"}, {"name": "price", "type": "money"}],
     "status": {"states": ["considering", "bought", "dropped"], "closed": ["bought", "dropped"]},
     "sections": true}},
 "items": [
   {"item_id": 1, "title": "כורסה (Armchair) - Patton \"Suits\"",
    "notes": "Color: Olive Green (ירוק-זית)\nMeasurements: 74.5W x 77D x 74.5H cm",
    "section": "Furniture & Home", "status": "considering", "closed": false,
    "fields": {"url": "https://patton.co.il/products/suits",
               "price": {"amount": 3400, "currency": "ILS"}},
    "position": 1, "created_at": "2026-10-04T22:05:40Z", "updated_at": "2026-10-04T22:05:40Z"},
   {"item_id": 2, "title": "Desk lamp", "notes": null, "section": null,
    "status": "bought", "closed": true,
    "fields": {"price": {"amount": 45, "currency": "USD"}},
    "position": 2, "created_at": "2026-10-04T22:05:40Z", "updated_at": "2026-10-04T22:05:40Z"}
 ]}
"""

private const val WINE_JSON = """
{"collection": {
   "collection_id": 3, "name": "Wine Log", "archived": true, "has_status": false,
   "open_count": null, "item_count": 1, "updated_at": "2026-10-04T22:05:40Z",
   "schema": {"fields": [{"name": "rating", "type": "rating"},
     {"name": "colour", "type": "choice", "options": ["red", "white", "rosé", "orange"]},
     {"name": "tags", "type": "tags"}, {"name": "tasted_on", "type": "date"}],
     "status": null, "sections": false}},
 "items": [
   {"item_id": 3, "title": "2019 Rioja Reserva", "notes": null, "section": null,
    "status": null, "closed": null,
    "fields": {"rating": 4, "colour": "red", "tags": ["spanish", "oak"], "tasted_on": "2026-10-01"}}
 ]}
"""

class CollectionDetailDtoTest {

    private fun decode(json: String) =
        protocolJson.decodeFromString(CollectionDetailDto.serializer(), json)

    @Test
    fun `a status collection reaches its header, schema and items`() {
        val detail = decode(SHOPPING_JSON)
        val header = detail.collection

        assertEquals("Shopping", header.name)
        assertFalse(header.archived)
        assertEquals(1, header.openCount)
        assertEquals(2, header.itemCount)
        assertEquals("2026-10-04T22:05:40Z", header.updatedAt)
        assertEquals(listOf("url" to "url", "price" to "money"), header.schema.fields.map { it.name to it.type })
        assertEquals(listOf("considering", "bought", "dropped"), header.schema.status?.states)
        assertEquals(listOf("bought", "dropped"), header.schema.status?.closed)
        assertTrue(header.schema.sections)

        val first = detail.items[0]
        assertEquals(1, first.itemId)
        assertEquals("כורסה (Armchair) - Patton \"Suits\"", first.title)
        assertEquals("Furniture & Home", first.section)
        assertEquals("considering", first.status)
        assertEquals(false, first.closed)
        assertEquals(JsonPrimitive("https://patton.co.il/products/suits"), first.fields["url"])
        assertEquals("Color: Olive Green (ירוק-זית)\nMeasurements: 74.5W x 77D x 74.5H cm", first.notes)
        assertEquals("2026-10-04T22:05:40Z", first.createdAt)
        assertEquals("2026-10-04T22:05:40Z", first.updatedAt)
        assertNull(detail.items[1].section)
        assertNull(detail.items[1].notes)
        assertEquals(true, detail.items[1].closed)
    }

    @Test
    fun `a collection with no status has a null status and null flags on every item`() {
        val detail = decode(WINE_JSON)

        assertTrue(detail.collection.archived)
        assertNull(detail.collection.openCount)
        assertNull(detail.collection.schema.status)
        assertFalse(detail.collection.schema.sections)
        assertNull(detail.items.single().status)
        assertNull(detail.items.single().closed)
        assertEquals(4, detail.items.single().fields.size)
    }

    @Test
    fun `an unknown field type decodes and is left for the row to skip`() {
        val json = SHOPPING_JSON.replace("\"type\": \"url\"", "\"type\": \"hologram\"")

        assertEquals("hologram", decode(json).collection.schema.fields[0].type)
    }
}
