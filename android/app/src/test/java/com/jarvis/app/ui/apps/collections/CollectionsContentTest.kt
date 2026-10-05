package com.jarvis.app.ui.apps.collections

import com.jarvis.app.data.apps.CollectionDetailDto
import com.jarvis.app.data.apps.CollectionHeaderDto
import com.jarvis.app.data.apps.CollectionItemDto
import com.jarvis.app.data.apps.CollectionSchemaDto
import com.jarvis.app.data.apps.SchemaFieldDto
import com.jarvis.app.data.apps.SchemaStatusDto
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

private val OPEN_DONE = SchemaStatusDto(listOf("open", "done"), listOf("done"))
private val TAGS = listOf(SchemaFieldDto("tags", "tags"))

private fun item(
    id: Int,
    closed: Boolean? = false,
    section: String? = null,
    tags: List<String>? = null,
) = CollectionItemDto(
    itemId = id,
    title = "item $id",
    section = section,
    status = closed?.let { if (it) "done" else "open" },
    closed = closed,
    fields = if (tags == null) emptyMap() else mapOf("tags" to JsonArray(tags.map(::JsonPrimitive))),
)

private fun detail(
    items: List<CollectionItemDto>,
    status: SchemaStatusDto? = OPEN_DONE,
    fields: List<SchemaFieldDto> = emptyList(),
    sections: Boolean = false,
    archived: Boolean = false,
) = CollectionDetailDto(
    collection = CollectionHeaderDto(
        name = "C",
        archived = archived,
        openCount = if (status == null) null else items.count { it.closed != true },
        itemCount = items.size,
        updatedAt = "2026-10-05T09:00:00Z",
        schema = CollectionSchemaDto(fields = fields, status = status, sections = sections),
    ),
    items = items,
)

class TabVisibilityTest {

    @Test
    fun `no status means no tabs, and every item shows`() {
        val content = buildContent(detail(listOf(item(1, null), item(2, null)), status = null), CollectionTab.Closed, null)

        assertNull(content.openLabel)
        assertNull(content.closedLabel)
        assertEquals(CollectionTab.All, content.tab)
        assertEquals(2, content.groups.single().items.size)
    }

    @Test
    fun `a status that closes nothing means no tabs`() {
        val status = SchemaStatusDto(listOf("raw", "ready"), emptyList())
        val content = buildContent(detail(listOf(item(1), item(2)), status = status), CollectionTab.Closed, null)

        assertNull(content.openLabel)
        assertEquals(CollectionTab.All, content.tab)
        assertEquals(2, content.groups.single().items.size)
    }

    @Test
    fun `a status that closes something gets tabs with counts, from the agent's own flag`() {
        val items = listOf(item(1, false), item(2, true), item(3, true))
        val open = buildContent(detail(items), CollectionTab.Open, null)

        assertEquals("Open · 1", open.openLabel)
        assertEquals("Done · 2", open.closedLabel)
        assertEquals(listOf(1), open.groups.single().items.map { it.itemId })

        val closed = buildContent(detail(items), CollectionTab.Closed, null)
        assertEquals(listOf(2, 3), closed.groups.single().items.map { it.itemId })
    }

    @Test
    fun `the open tab is named for the single state that is not closed`() {
        val readUnread = SchemaStatusDto(listOf("unread", "read"), listOf("read"))
        val content = buildContent(detail(listOf(item(1, false), item(2, true)), status = readUnread), CollectionTab.Open, null)

        assertEquals("Unread · 1", content.openLabel)
        assertEquals("Read · 1", content.closedLabel)
    }

    @Test
    fun `open and done keep their plain names`() {
        val content = buildContent(detail(listOf(item(1, false), item(2, true))), CollectionTab.Open, null)

        assertEquals("Open · 1", content.openLabel)
        assertEquals("Done · 1", content.closedLabel)
    }

    @Test
    fun `several open states are called Open`() {
        val status = SchemaStatusDto(listOf("considering", "maybe", "bought"), listOf("bought"))
        val content = buildContent(detail(listOf(item(1, false), item(2, true)), status = status), CollectionTab.Open, null)

        assertEquals("Open · 1", content.openLabel)
        assertEquals("Bought · 1", content.closedLabel)
        assertEquals("Open", openLabel(detail(emptyList(), status = status)))
    }

    @Test
    fun `the tab is named for the single closed state, or Closed when there are several`() {
        val several = SchemaStatusDto(listOf("considering", "bought", "dropped"), listOf("bought", "dropped"))
        val content = buildContent(detail(listOf(item(1, true)), status = several), CollectionTab.Open, null)

        assertEquals("Closed · 1", content.closedLabel)
        assertEquals("Done", closedLabel(detail(emptyList())))
        assertEquals("Closed", closedLabel(detail(emptyList(), status = several)))
    }

    @Test
    fun `the closed flag is trusted over the status name`() {
        // Status says "done" but the agent flagged it open: the flag is what counts.
        val odd = CollectionItemDto(itemId = 1, title = "x", status = "done", closed = false)
        val content = buildContent(detail(listOf(odd)), CollectionTab.Open, null)

        assertEquals(listOf(1), content.groups.single().items.map { it.itemId })
    }
}

class TagFilterTest {

    private val items = listOf(
        item(1, false, tags = listOf("b", "a")),
        item(2, false, tags = listOf("b")),
        item(3, false, tags = listOf("c", "b")),
        item(4, true, tags = listOf("z", "z", "a")),
    )
    private val tagged = detail(items, fields = TAGS)

    @Test
    fun `tags are counted in the current tab, most first, ties alphabetical`() {
        val open = buildContent(tagged, CollectionTab.Open, null).tagFilters

        assertEquals(listOf(null, "b", "a", "c"), open.map { it.tag })
        assertEquals("All", open.first().label)
        assertEquals(true, open.first().selected)
    }

    @Test
    fun `the other tab counts its own tags`() {
        val closed = buildContent(tagged, CollectionTab.Closed, null).tagFilters

        // "z" appears twice on one item and still counts once; it ties "a" and sorts after it.
        assertEquals(listOf(null, "a", "z"), closed.map { it.tag })
    }

    @Test
    fun `choosing a tag filters the rows and marks it`() {
        val content = buildContent(tagged, CollectionTab.Open, "a")

        assertEquals(listOf(1), content.groups.single().items.map { it.itemId })
        assertEquals(listOf("a"), content.tagFilters.filter { it.selected }.map { it.tag })
    }

    @Test
    fun `the active tag stays in the row even when the tab has none of it`() {
        val content = buildContent(tagged, CollectionTab.Open, "z")

        assertEquals(listOf(null, "z", "b", "a", "c"), content.tagFilters.map { it.tag })
        assertEquals(emptyList<CollectionGroup>(), content.groups)
    }

    @Test
    fun `no tags field and no tags means no row`() {
        assertEquals(emptyList<TagFilter>(), buildContent(detail(items), CollectionTab.Open, null).tagFilters)
        val noTagsHere = detail(listOf(item(1), item(2)), fields = TAGS)
        assertEquals(emptyList<TagFilter>(), buildContent(noTagsHere, CollectionTab.Open, null).tagFilters)
    }

    @Test
    fun `a tag does nothing in a collection that has no tags field`() {
        val content = buildContent(detail(items), CollectionTab.Open, "a")

        assertEquals(listOf(1, 2, 3), content.groups.single().items.map { it.itemId })
    }
}

class GroupingTest {

    @Test
    fun `without sections there is one group and no heading`() {
        val groups = buildContent(detail(listOf(item(1), item(2))), CollectionTab.Open, null).groups

        assertEquals(1, groups.size)
        assertNull(groups.single().heading)
    }

    @Test
    fun `consecutive items share a heading and arrival order is kept`() {
        val items = listOf(
            item(1, section = "Zeta"),
            item(2, section = "Zeta"),
            item(3, section = "Alpha"),
            item(4, section = "Zeta"),
        )
        val groups = buildContent(detail(items, sections = true), CollectionTab.Open, null).groups

        // Never sorted and never merged: Zeta returns after Alpha as a group of its own.
        assertEquals(listOf("Zeta", "Alpha", "Zeta"), groups.map { it.heading })
        assertEquals(listOf(listOf(1, 2), listOf(3), listOf(4)), groups.map { g -> g.items.map { it.itemId } })
    }

    @Test
    fun `items with no section are grouped under No section, in place`() {
        val items = listOf(item(1, section = "Docs"), item(2), item(3, section = " "))
        val groups = buildContent(detail(items, sections = true), CollectionTab.Open, null).groups

        assertEquals(listOf("Docs", "No section"), groups.map { it.heading })
        assertEquals(listOf(2, 3), groups.last().items.map { it.itemId })
    }

    @Test
    fun `sections are ignored when the schema says there are none`() {
        val groups = buildContent(detail(listOf(item(1, section = "A"), item(2, section = "B"))), CollectionTab.Open, null).groups

        assertEquals(1, groups.size)
        assertNull(groups.single().heading)
    }

    @Test
    fun `a group only holds what the tab and tag let through`() {
        val items = listOf(item(1, false, "A"), item(2, true, "A"), item(3, true, "B"))
        val groups = buildContent(detail(items, sections = true), CollectionTab.Closed, null).groups

        assertEquals(listOf("A", "B"), groups.map { it.heading })
        assertEquals(listOf(2), groups.first().items.map { it.itemId })
    }
}

class EmptyTextTest {

    private fun text(
        items: List<CollectionItemDto>,
        tab: CollectionTab = CollectionTab.Open,
        tag: String? = null,
        status: SchemaStatusDto? = OPEN_DONE,
        archived: Boolean = false,
        fields: List<SchemaFieldDto> = emptyList(),
    ) = buildContent(detail(items, status = status, fields = fields, archived = archived), tab, tag).emptyText

    @Test
    fun `rows to show means no empty text`() {
        assertNull(text(listOf(item(1))))
    }

    @Test
    fun `an empty tag filter says so`() {
        assertEquals(
            "Nothing tagged “x” here.",
            text(listOf(item(1, tags = listOf("a"))), tag = "x", fields = TAGS),
        )
    }

    @Test
    fun `an empty closed tab names the closed state`() {
        assertEquals("Nothing done yet.", text(listOf(item(1, false)), tab = CollectionTab.Closed))
        val several = SchemaStatusDto(listOf("a", "b", "c"), listOf("b", "c"))
        assertEquals("Nothing closed yet.", text(listOf(item(1, false)), CollectionTab.Closed, status = several))
    }

    @Test
    fun `an open tab with nothing left says everything is closed`() {
        assertEquals("All clear — everything here is done.", text(listOf(item(1, true))))
    }

    @Test
    fun `a collection with nothing in it asks for the first one in chat`() {
        assertEquals("Nothing here yet. Ask Jarvis in chat to add the first one.", text(emptyList()))
        assertEquals(
            "Nothing here yet. Ask Jarvis in chat to add the first one.",
            text(emptyList(), status = null),
        )
    }

    @Test
    fun `an archived collection with nothing in it says it is empty`() {
        assertEquals("This collection is empty.", text(emptyList(), archived = true))
        assertEquals("This collection is empty.", text(emptyList(), status = null, archived = true))
    }
}

class CollectionSubtitleTest {

    private val now: Instant = Instant.parse("2026-10-05T12:00:00Z")

    private fun header(openCount: Int?, itemCount: Int, archived: Boolean = false, updatedAt: String? = "2026-10-05T09:00:00Z") =
        CollectionHeaderDto(name = "C", archived = archived, openCount = openCount, itemCount = itemCount, updatedAt = updatedAt)

    @Test
    fun `a status collection reads open of total`() {
        assertEquals("3 open of 5 · updated 3 h ago", collectionSubtitle(header(3, 5), now))
    }

    @Test
    fun `a collection with no status reads its item count, singular at one`() {
        assertEquals("4 items · updated 3 h ago", collectionSubtitle(header(null, 4), now))
        assertEquals("1 item · updated 3 h ago", collectionSubtitle(header(null, 1), now))
    }

    @Test
    fun `an archived one is prefixed`() {
        assertEquals("Archived · 0 open of 2 · updated 3 h ago", collectionSubtitle(header(0, 2, archived = true), now))
    }

    @Test
    fun `an unreadable time drops the updated part rather than the whole line`() {
        assertEquals("2 items", collectionSubtitle(header(null, 2, updatedAt = "someday"), now))
    }
}
