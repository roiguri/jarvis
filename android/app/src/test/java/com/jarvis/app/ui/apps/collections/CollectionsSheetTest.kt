package com.jarvis.app.ui.apps.collections

import com.jarvis.app.data.apps.CollectionHeaderDto
import com.jarvis.app.data.apps.CollectionItemDto
import com.jarvis.app.data.apps.CollectionSchemaDto
import com.jarvis.app.data.apps.SchemaFieldDto
import com.jarvis.app.data.apps.SchemaStatusDto
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

private val NOW: Instant = Instant.parse("2026-10-05T12:00:00Z")
private val TODAY: LocalDate = LocalDate.of(2026, 10, 5)

private fun item(
    section: String? = null,
    status: String? = null,
    notes: String? = null,
    createdAt: String? = "2026-10-05T09:00:00Z",
    updatedAt: String? = "2026-10-05T09:00:00Z",
    fields: Map<String, String> = emptyMap(),
) = CollectionItemDto(
    itemId = 1,
    title = "Armchair",
    notes = notes,
    section = section,
    status = status,
    fields = fields.mapValues { Json.parseToJsonElement(it.value) },
    createdAt = createdAt,
    updatedAt = updatedAt,
)

private fun header(
    fields: List<SchemaFieldDto> = emptyList(),
    status: SchemaStatusDto? = null,
    sections: Boolean = false,
    archived: Boolean = false,
) = CollectionHeaderDto(
    name = "Shopping",
    archived = archived,
    schema = CollectionSchemaDto(fields = fields, status = status, sections = sections),
)

class ItemKickerTest {

    @Test
    fun `a sectioned collection names the section after itself`() {
        assertEquals("Shopping · Furniture & Home", itemKicker("Shopping", true, "Furniture & Home"))
    }

    @Test
    fun `an item with no section is just the collection`() {
        assertEquals("Shopping", itemKicker("Shopping", true, null))
        assertEquals("Shopping", itemKicker("Shopping", true, "  "))
    }

    @Test
    fun `a collection without sections never names one`() {
        assertEquals("Shopping", itemKicker("Shopping", false, "Leftover"))
    }
}

class ItemMetaTest {

    @Test
    fun `an item nobody has edited says only when it was added`() {
        assertEquals("Added 3 h ago", itemMeta(item(), NOW))
    }

    @Test
    fun `an edit is added when it differs from the add`() {
        val edited = item(createdAt = "2026-10-01T09:00:00Z", updatedAt = "2026-10-05T10:00:00Z")

        assertEquals("Added 4 days ago · edited 2 h ago", itemMeta(edited, NOW))
    }

    @Test
    fun `a time that cannot be read is left out rather than the whole line`() {
        assertEquals("", itemMeta(item(createdAt = null, updatedAt = null), NOW))
        assertEquals("Added 3 h ago", itemMeta(item(updatedAt = "someday"), NOW))
    }
}

class ItemSheetTest {

    @Test
    fun `the title and kicker come from the item and its collection`() {
        val sheet = itemSheet(header(sections = true), item(section = "Sport"), NOW, TODAY)

        assertEquals("Armchair", sheet.title)
        assertEquals("Shopping · Sport", sheet.kicker)
    }

    @Test
    fun `notes are carried whole with their newlines, and absent when blank`() {
        val long = "Line one\nשורה שנייה\n\nLine four"

        assertEquals(long, itemSheet(header(), item(notes = long), NOW, TODAY).notes)
        assertNull(itemSheet(header(), item(notes = null), NOW, TODAY).notes)
        assertNull(itemSheet(header(), item(notes = "  \n "), NOW, TODAY).notes)
    }

    private val openDone = SchemaStatusDto(listOf("open", "done"), listOf("done"))
    private val shopping = SchemaStatusDto(listOf("considering", "bought", "dropped"), listOf("bought", "dropped"))

    @Test
    fun `a live collection with a status gets a button per state, the current one marked`() {
        val sheet = itemSheet(header(status = shopping), item(status = "bought"), NOW, TODAY)

        assertNull(sheet.status)
        assertEquals(
            listOf(
                StateOption("considering", "Considering", false),
                StateOption("bought", "Bought", true),
                StateOption("dropped", "Dropped", false),
            ),
            sheet.editor?.states,
        )
    }

    @Test
    fun `a write still on its way is drawn as the current state`() {
        val sheet = itemSheet(header(status = openDone), item(status = "open"), NOW, TODAY, pendingStatus = "done")

        assertEquals(listOf("Open" to false, "Done" to true), sheet.editor?.states?.map { it.label to it.current })
    }

    @Test
    fun `the hint names the closed states and the tab they leave`() {
        assertEquals(
            "Bought / Dropped moves it out of Considering.",
            itemSheet(header(status = shopping), item(status = "bought"), NOW, TODAY).editor?.hint,
        )
        assertEquals(
            "Done moves it out of Open.",
            itemSheet(header(status = openDone), item(status = "open"), NOW, TODAY).editor?.hint,
        )
        val unread = SchemaStatusDto(listOf("unread", "read"), listOf("read"))
        assertEquals(
            "Read moves it out of Unread.",
            itemSheet(header(status = unread), item(status = "unread"), NOW, TODAY).editor?.hint,
        )
    }

    @Test
    fun `no hint when nothing closes`() {
        val none = SchemaStatusDto(listOf("raw", "ready"), emptyList())

        assertNull(itemSheet(header(status = none), item(status = "raw"), NOW, TODAY).editor?.hint)
    }

    @Test
    fun `an archived collection keeps the read-only chip and has no buttons`() {
        val sheet = itemSheet(header(status = openDone, archived = true), item(status = "done"), NOW, TODAY)

        assertNull(sheet.editor)
        assertEquals(StateLabel("Done", StateTone.Positive), sheet.status)
    }

    @Test
    fun `a live collection offers delete with a question naming the item and the collection`() {
        val sheet = itemSheet(header(status = openDone), item(), NOW, TODAY)

        assertEquals("Delete “Armchair” from Shopping? This can't be undone.", sheet.deleteQuestion)
    }

    @Test
    fun `an archived collection offers no delete`() {
        assertNull(itemSheet(header(status = openDone, archived = true), item(), NOW, TODAY).deleteQuestion)
    }

    @Test
    fun `no status means neither buttons nor a chip`() {
        val sheet = itemSheet(header(status = null), item(), NOW, TODAY)

        assertNull(sheet.editor)
        assertNull(sheet.status)
    }

    @Test
    fun `the footer says status is editable here only where it is`() {
        val live = itemSheet(header(status = openDone), item(status = "open"), NOW, TODAY)
        val archived = itemSheet(header(status = openDone, archived = true), item(status = "open"), NOW, TODAY)
        val plain = itemSheet(header(status = null), item(), NOW, TODAY)

        assertEquals("Fields, notes and section are edited in chat — just tell Jarvis.", sheetEditHint(live))
        assertEquals("Edits happen in chat — just tell Jarvis.", sheetEditHint(archived))
        assertEquals("Edits happen in chat — just tell Jarvis.", sheetEditHint(plain))
    }

    @Test
    fun `the archived note is carried for an archived collection only`() {
        assertEquals(true, itemSheet(header(archived = true), item(), NOW, TODAY).archived)
        assertEquals(false, itemSheet(header(archived = false), item(), NOW, TODAY).archived)
        assertEquals("Archived collection · read-only", SHEET_ARCHIVED_NOTE)
        assertEquals("Edits happen in chat — just tell Jarvis.", SHEET_EDIT_HINT)
    }

    @Test
    fun `every field type reads as the sheet draws it, in schema order`() {
        val schema = listOf(
            SchemaFieldDto("price", "money"),
            SchemaFieldDto("rating", "rating"),
            SchemaFieldDto("colour", "choice"),
            SchemaFieldDto("tasted_on", "date"),
            SchemaFieldDto("weight_kg", "number"),
            SchemaFieldDto("note", "text"),
            SchemaFieldDto("tags", "tags"),
            SchemaFieldDto("url", "url"),
        )
        val values = mapOf(
            "price" to """{"amount": 3400, "currency": "ILS"}""",
            "rating" to "4",
            "colour" to "\"red\"",
            "tasted_on" to "\"2026-08-14\"",
            "weight_kg" to "1200",
            "note" to "\"dry\"",
            "tags" to """["spanish", "oak"]""",
            "url" to "\"https://www.patton.co.il/x\"",
        )

        val fields = itemSheet(header(fields = schema), item(fields = values), NOW, TODAY).fields

        assertEquals(
            listOf(
                SheetField("Price", SheetValue.Money("₪3,400")),
                SheetField("Rating", SheetValue.Rating("★★★★☆")),
                SheetField("Colour", SheetValue.Choice("red")),
                SheetField("Tasted on", SheetValue.Plain("14 August 2026")),
                SheetField("Weight kg", SheetValue.Plain("1,200")),
                SheetField("Note", SheetValue.Plain("dry")),
                SheetField("Tags", SheetValue.Tags(listOf("spanish", "oak"))),
                SheetField("Url", SheetValue.Link("patton.co.il", "https://www.patton.co.il/x")),
            ),
            fields,
        )
    }

    @Test
    fun `a date always carries its year in the sheet`() {
        val schema = listOf(SchemaFieldDto("on", "date"))

        val fields = itemSheet(header(fields = schema), item(fields = mapOf("on" to "\"2026-10-01\"")), NOW, TODAY).fields

        assertEquals(SheetValue.Plain("1 October 2026"), fields.single().value)
    }

    @Test
    fun `an http link is drawn, an https link is drawn, and any other scheme is not`() {
        val schema = listOf(SchemaFieldDto("url", "url"))
        fun links(url: String) =
            itemSheet(header(fields = schema), item(fields = mapOf("url" to "\"$url\"")), NOW, TODAY).fields

        assertEquals(SheetValue.Link("example.com", "http://example.com/a"), links("http://example.com/a").single().value)
        assertEquals(SheetValue.Link("example.com", "https://example.com/a"), links("https://example.com/a").single().value)
        assertEquals(emptyList<SheetField>(), links("javascript:alert(1)"))
        assertEquals(emptyList<SheetField>(), links("intent://x#Intent;end"))
        assertEquals(emptyList<SheetField>(), links("example.com/a"))
    }

    @Test
    fun `fields with nothing readable are left out`() {
        val schema = listOf(SchemaFieldDto("price", "money"), SchemaFieldDto("rating", "rating"))

        val fields = itemSheet(header(fields = schema), item(fields = mapOf("rating" to "9")), NOW, TODAY).fields

        assertEquals(emptyList<SheetField>(), fields)
    }
}
