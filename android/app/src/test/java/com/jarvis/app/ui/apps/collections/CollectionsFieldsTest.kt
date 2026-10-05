package com.jarvis.app.ui.apps.collections

import com.jarvis.app.data.apps.CollectionItemDto
import com.jarvis.app.data.apps.CollectionSchemaDto
import com.jarvis.app.data.apps.SchemaFieldDto
import com.jarvis.app.data.apps.SchemaStatusDto
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

private fun json(text: String): JsonElement = Json.parseToJsonElement(text)

class DecodeFieldValueTest {

    @Test
    fun `each type reads the shape the contract gives it`() {
        assertEquals(FieldValue.Text("hi"), decodeFieldValue("text", json("\"hi\"")))
        assertEquals(FieldValue.Number(12.5), decodeFieldValue("number", json("12.5")))
        assertEquals(
            FieldValue.Money(3400.0, "ILS"),
            decodeFieldValue("money", json("""{"amount": 3400, "currency": "ILS"}""")),
        )
        assertEquals(
            FieldValue.Date(LocalDate.of(2026, 10, 1)),
            decodeFieldValue("date", json("\"2026-10-01\"")),
        )
        assertEquals(FieldValue.Rating(4), decodeFieldValue("rating", json("4")))
        assertEquals(FieldValue.Choice("rosé"), decodeFieldValue("choice", json("\"rosé\"")))
        assertEquals(
            FieldValue.Tags(listOf("spanish", "oak")),
            decodeFieldValue("tags", json("""["spanish", "oak"]""")),
        )
        assertEquals(
            FieldValue.Url("https://example.com/a"),
            decodeFieldValue("url", json("\"https://example.com/a\"")),
        )
    }

    @Test
    fun `an unknown type is dropped, not a failure`() {
        assertNull(decodeFieldValue("hologram", json("\"x\"")))
    }

    @Test
    fun `a value of the wrong shape is dropped`() {
        assertNull(decodeFieldValue("number", json("\"12\"")))
        assertNull(decodeFieldValue("text", json("12")))
        assertNull(decodeFieldValue("money", json("\"₪5\"")))
        assertNull(decodeFieldValue("money", json("""{"amount": "5", "currency": "ILS"}""")))
        assertNull(decodeFieldValue("money", json("""{"amount": 5}""")))
        assertNull(decodeFieldValue("tags", json("\"spanish\"")))
        assertNull(decodeFieldValue("rating", json("\"4\"")))
        assertNull(decodeFieldValue("choice", json("[\"red\"]")))
    }

    @Test
    fun `out of range, unparseable and empty values are dropped`() {
        assertNull(decodeFieldValue("rating", json("0")))
        assertNull(decodeFieldValue("rating", json("6")))
        assertNull(decodeFieldValue("rating", json("3.5")))
        assertNull(decodeFieldValue("date", json("\"last Tuesday\"")))
        assertNull(decodeFieldValue("date", json("\"2026-13-40\"")))
        assertNull(decodeFieldValue("text", json("\"   \"")))
        assertNull(decodeFieldValue("tags", json("[]")))
        assertNull(decodeFieldValue("tags", json("[1, 2]")))
        assertNull(decodeFieldValue("number", json("null")))
        assertNull(decodeFieldValue("text", null))
    }

    @Test
    fun `a tag list keeps its readable entries`() {
        assertEquals(
            FieldValue.Tags(listOf("a", "b")),
            decodeFieldValue("tags", json("""["a", 3, "", "b"]""")),
        )
    }

    @Test
    fun `an https link is drawn`() {
        assertEquals(
            FieldValue.Url("https://example.com/a"),
            decodeFieldValue("url", json("\"https://example.com/a\"")),
        )
    }

    @Test
    fun `an http link is drawn`() {
        assertEquals(
            FieldValue.Url("http://example.com/a"),
            decodeFieldValue("url", json("\"http://example.com/a\"")),
        )
    }

    @Test
    fun `a padded link is kept in its canonical form, with a host`() {
        val url = (decodeFieldValue("url", json("\"  https://x.com  \"")) as FieldValue.Url).url

        assertEquals("https://x.com/", url)
        assertEquals("x.com", linkDomain(url))
    }

    @Test
    fun `a link with no slashes is kept in its canonical form, with a host`() {
        val url = (decodeFieldValue("url", json("\"http:example.com\"")) as FieldValue.Url).url

        assertEquals("http://example.com/", url)
        assertEquals("example.com", linkDomain(url))
    }

    @Test
    fun `a link with backslashes is kept in its canonical form, with a host`() {
        val url = (decodeFieldValue("url", json("\"https:\\\\example.com\"")) as FieldValue.Url).url

        assertEquals("https://example.com/", url)
    }

    @Test
    fun `an uppercase scheme and host are kept lowercased`() {
        val url = (decodeFieldValue("url", json("\"HTTPS://Example.COM/x\"")) as FieldValue.Url).url

        assertEquals("https://example.com/x", url)
        assertEquals("example.com", linkDomain(url))
    }

    @Test
    fun `a file link is dropped`() {
        assertNull(decodeFieldValue("url", json("\"file:///etc/passwd\"")))
    }

    @Test
    fun `a data link is dropped`() {
        assertNull(decodeFieldValue("url", json("\"data:text/html,hi\"")))
    }

    @Test
    fun `a javascript link is dropped`() {
        assertNull(decodeFieldValue("url", json("\"javascript:alert(1)\"")))
    }

    @Test
    fun `an intent link is dropped`() {
        assertNull(decodeFieldValue("url", json("\"intent://x#Intent;end\"")))
    }

    @Test
    fun `an address that looks like a link but has no host is dropped, so it never gets a chip`() {
        assertNull(decodeFieldValue("url", json("\"https://\"")))
    }

    @Test
    fun `a link with no scheme is dropped`() {
        assertNull(decodeFieldValue("url", json("\"patton.co.il/products\"")))
    }
}

class FieldFormatTest {

    @Test
    fun `money takes the symbol of the currencies it knows`() {
        assertEquals("₪3,400", formatMoney(3400.0, "ILS"))
        assertEquals("$45", formatMoney(45.0, "USD"))
        assertEquals("€19.90", formatMoney(19.9, "EUR"))
        assertEquals("£7", formatMoney(7.0, "GBP"))
    }

    @Test
    fun `money has decimals only when the amount does`() {
        assertEquals("$45", formatMoney(45.0, "USD"))
        assertEquals("$45.50", formatMoney(45.5, "USD"))
        assertEquals("$1,234,567.25", formatMoney(1234567.25, "USD"))
    }

    @Test
    fun `an unknown currency keeps its code, and a negative amount keeps its sign`() {
        assertEquals("CHF 1,200", formatMoney(1200.0, "CHF"))
        assertEquals("-₪5", formatMoney(-5.0, "ILS"))
    }

    @Test
    fun `a date drops the year when it is this year's and keeps it otherwise`() {
        val today = LocalDate.of(2026, 10, 5)
        assertEquals("1 Oct", formatFieldDate(LocalDate.of(2026, 10, 1), today))
        assertEquals("31 Dec 2025", formatFieldDate(LocalDate.of(2025, 12, 31), today))
        assertEquals("14 Aug", formatFieldDate(LocalDate.of(2026, 8, 14), today))
    }

    @Test
    fun `a rating fills out of five`() {
        assertEquals("★★★★☆", formatRating(4))
        assertEquals("★★★★★", formatRating(5))
        assertEquals("★☆☆☆☆", formatRating(1))
    }

    @Test
    fun `a number groups thousands and drops trailing zeros`() {
        assertEquals("12", formatNumber(12.0))
        assertEquals("1,200", formatNumber(1200.0))
        assertEquals("2.5", formatNumber(2.5))
    }

    @Test
    fun `a link shows its host without www`() {
        assertEquals("patton.co.il", linkDomain("https://patton.co.il/products/suits"))
        assertEquals("example.com", linkDomain("https://www.example.com/a?b=1"))
    }

    @Test
    fun `an address java net URI rejects still gives its host`() {
        assertEquals("example.com", linkDomain("https://example.com/a path with spaces?x=a b"))
        assertEquals("example.com", linkDomain("https://example.com/a|b{c}"))
    }

    @Test
    fun `a Hebrew path still gives its host`() {
        assertEquals("example.co.il", linkDomain("https://www.example.co.il/מוצרים/כורסה נוחה"))
    }

    @Test
    fun `a port and a user are not part of the host`() {
        assertEquals("example.com", linkDomain("https://user@example.com:8443/x"))
    }

    @Test
    fun `an address with no readable host is called Link, never shown raw`() {
        assertEquals("Link", linkDomain("https://"))
        assertEquals("Link", linkDomain("not a url at all"))
        assertEquals("Link", linkDomain(""))
        assertEquals("Link", linkDomain("javascript:alert(1)"))
    }

    @Test
    fun `a field name is made readable`() {
        assertEquals("Tasted on", humanize("tasted_on"))
        assertEquals("Price", humanize("price"))
    }
}

class RowExtrasTest {

    private val today = LocalDate.of(2026, 10, 5)

    private val shopping = CollectionSchemaDto(
        fields = listOf(
            SchemaFieldDto("url", "url"),
            SchemaFieldDto("price", "money"),
            SchemaFieldDto("deposit", "money"),
        ),
        status = SchemaStatusDto(listOf("considering", "bought", "dropped"), listOf("bought", "dropped")),
        sections = true,
    )

    private fun item(status: String?, fields: Map<String, String>) = CollectionItemDto(
        itemId = 1,
        title = "t",
        status = status,
        fields = fields.mapValues { json(it.value) },
    )

    @Test
    fun `the first money field is the figure and later ones are named chips`() {
        val extras = rowExtras(
            shopping,
            item(
                "considering",
                mapOf(
                    "url" to "\"https://patton.co.il/x\"",
                    "price" to """{"amount": 3400, "currency": "ILS"}""",
                    "deposit" to """{"amount": 200, "currency": "ILS"}""",
                ),
            ),
            today,
            emptySet(),
        )

        assertEquals("₪3,400", extras.money)
        assertEquals(
            listOf(RowChip.Link("patton.co.il", "https://patton.co.il/x"), RowChip.Plain("Deposit ₪200")),
            extras.chips,
        )
    }

    @Test
    fun `only fields with a readable value draw, in schema order`() {
        val extras = rowExtras(
            shopping,
            item("considering", mapOf("price" to "\"free\"", "url" to "\"javascript:alert(1)\"")),
            today,
            emptySet(),
        )

        assertNull(extras.money)
        assertEquals(emptyList<RowChip>(), extras.chips)
    }

    @Test
    fun `a wine row reads rating, choice, tags and date in the schema's order`() {
        val schema = CollectionSchemaDto(
            fields = listOf(
                SchemaFieldDto("rating", "rating"),
                SchemaFieldDto("colour", "choice"),
                SchemaFieldDto("tags", "tags"),
                SchemaFieldDto("tasted_on", "date"),
                SchemaFieldDto("weight_kg", "number"),
                SchemaFieldDto("note", "text"),
            ),
        )
        val extras = rowExtras(
            schema,
            item(
                null,
                mapOf(
                    "rating" to "4",
                    "colour" to "\"red\"",
                    "tags" to """["spanish", "oak"]""",
                    "tasted_on" to "\"2026-10-01\"",
                    "weight_kg" to "1200",
                    "note" to "\"dry\"",
                ),
            ),
            today,
            activeTags = setOf("oak"),
        )

        assertEquals(
            listOf(
                RowChip.Rating("★★★★☆"),
                RowChip.Choice("red"),
                RowChip.Tag("spanish", active = false),
                RowChip.Tag("oak", active = true),
                RowChip.Plain("Tasted on 1 Oct"),
                RowChip.Plain("Weight kg 1,200"),
                RowChip.Plain("dry"),
            ),
            extras.chips,
        )
        assertNull(extras.state)
    }

    @Test
    fun `a state label is for lists that are not two-state`() {
        assertEquals(StateLabel("Considering", StateTone.Neutral), rowExtras(shopping, item("considering", emptyMap()), today, emptySet()).state)

        val openDone = shopping.copy(status = SchemaStatusDto(listOf("open", "done"), listOf("done")))
        assertNull(rowExtras(openDone, item("open", emptyMap()), today, emptySet()).state)
        val unreadRead = shopping.copy(status = SchemaStatusDto(listOf("unread", "read"), listOf("read")))
        assertNull(rowExtras(unreadRead, item("unread", emptyMap()), today, emptySet()).state)
    }
}

class StateToneTest {

    private val shopping = SchemaStatusDto(listOf("considering", "bought", "dropped"), listOf("bought", "dropped"))
    private val noneClosed = SchemaStatusDto(listOf("raw", "developing", "ready"), emptyList())

    @Test
    fun `a closed state is positive`() {
        assertEquals(StateTone.Positive, stateTone(shopping, "bought"))
        assertEquals(StateTone.Positive, stateTone(shopping, "dropped"))
    }

    @Test
    fun `the first state is neutral`() {
        assertEquals(StateTone.Neutral, stateTone(shopping, "considering"))
        assertEquals(StateTone.Neutral, stateTone(noneClosed, "raw"))
    }

    @Test
    fun `with nothing closed the last state is positive and the middle is in progress`() {
        assertEquals(StateTone.Positive, stateTone(noneClosed, "ready"))
        assertEquals(StateTone.Caution, stateTone(noneClosed, "developing"))
    }

    @Test
    fun `a middle state of a collection that does close things is in progress`() {
        val steps = SchemaStatusDto(listOf("idea", "building", "shipped"), listOf("shipped"))
        assertEquals(StateTone.Caution, stateTone(steps, "building"))
    }

    @Test
    fun `a status with one open and one closed state is two-state, whatever they are called`() {
        assertEquals(true, isTwoState(SchemaStatusDto(listOf("open", "done"), listOf("done"))))
        assertEquals(true, isTwoState(SchemaStatusDto(listOf("unread", "read"), listOf("read"))))
        assertEquals(true, isTwoState(SchemaStatusDto(listOf("todo", "done"), listOf("done"))))
        assertEquals(true, isTwoState(SchemaStatusDto(listOf("done", "todo"), listOf("done"))))
    }

    @Test
    fun `anything else is not two-state`() {
        assertEquals(false, isTwoState(SchemaStatusDto(listOf("open", "done", "later"), listOf("done"))))
        assertEquals(false, isTwoState(SchemaStatusDto(listOf("a", "b", "c"), listOf("b", "c"))))
        assertEquals(false, isTwoState(SchemaStatusDto(listOf("open", "done"), emptyList())))
        assertEquals(false, isTwoState(SchemaStatusDto(listOf("open", "done"), listOf("open", "done"))))
        assertEquals(false, isTwoState(SchemaStatusDto(listOf("open", "done"), listOf("gone"))))
        assertEquals(false, isTwoState(SchemaStatusDto(listOf("only"), listOf("only"))))
        assertEquals(false, isTwoState(null))
    }

    @Test
    fun `a two-state list names its open and its closed state`() {
        val read = SchemaStatusDto(listOf("read", "unread"), listOf("read"))

        assertEquals("unread", openState(read))
        assertEquals("read", closedState(read))
    }
}
