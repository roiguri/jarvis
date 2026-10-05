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
        val content = buildContent(detail(listOf(item(1, null), item(2, null)), status = null), CollectionTab.Closed, CollectionFilters())

        assertNull(content.openLabel)
        assertNull(content.closedLabel)
        assertEquals(CollectionTab.All, content.tab)
        assertEquals(2, content.groups.single().items.size)
    }

    @Test
    fun `a status that closes nothing means no tabs`() {
        val status = SchemaStatusDto(listOf("raw", "ready"), emptyList())
        val content = buildContent(detail(listOf(item(1), item(2)), status = status), CollectionTab.Closed, CollectionFilters())

        assertNull(content.openLabel)
        assertEquals(CollectionTab.All, content.tab)
        assertEquals(2, content.groups.single().items.size)
    }

    @Test
    fun `a status that closes something gets tabs with counts, from the agent's own flag`() {
        val items = listOf(item(1, false), item(2, true), item(3, true))
        val open = buildContent(detail(items), CollectionTab.Open, CollectionFilters())

        assertEquals("Open · 1", open.openLabel)
        assertEquals("Done · 2", open.closedLabel)
        assertEquals(listOf(1), open.groups.single().items.map { it.itemId })

        val closed = buildContent(detail(items), CollectionTab.Closed, CollectionFilters())
        assertEquals(listOf(2, 3), closed.groups.single().items.map { it.itemId })
    }

    @Test
    fun `the open tab is named for the single state that is not closed`() {
        val readUnread = SchemaStatusDto(listOf("unread", "read"), listOf("read"))
        val content = buildContent(detail(listOf(item(1, false), item(2, true)), status = readUnread), CollectionTab.Open, CollectionFilters())

        assertEquals("Unread · 1", content.openLabel)
        assertEquals("Read · 1", content.closedLabel)
    }

    @Test
    fun `open and done keep their plain names`() {
        val content = buildContent(detail(listOf(item(1, false), item(2, true))), CollectionTab.Open, CollectionFilters())

        assertEquals("Open · 1", content.openLabel)
        assertEquals("Done · 1", content.closedLabel)
    }

    @Test
    fun `several open states are called Open`() {
        val status = SchemaStatusDto(listOf("considering", "maybe", "bought"), listOf("bought"))
        val content = buildContent(detail(listOf(item(1, false), item(2, true)), status = status), CollectionTab.Open, CollectionFilters())

        assertEquals("Open · 1", content.openLabel)
        assertEquals("Bought · 1", content.closedLabel)
        assertEquals("Open", openLabel(detail(emptyList(), status = status)))
    }

    @Test
    fun `the tab is named for the single closed state, or Closed when there are several`() {
        val several = SchemaStatusDto(listOf("considering", "bought", "dropped"), listOf("bought", "dropped"))
        val content = buildContent(detail(listOf(item(1, true)), status = several), CollectionTab.Open, CollectionFilters())

        assertEquals("Closed · 1", content.closedLabel)
        assertEquals("Done", closedLabel(detail(emptyList())))
        assertEquals("Closed", closedLabel(detail(emptyList(), status = several)))
    }

    @Test
    fun `the closed flag is trusted over the status name`() {
        // Status says "done" but the agent flagged it open: the flag is what counts.
        val odd = CollectionItemDto(itemId = 1, title = "x", status = "done", closed = false)
        val content = buildContent(detail(listOf(odd)), CollectionTab.Open, CollectionFilters())

        assertEquals(listOf(1), content.groups.single().items.map { it.itemId })
    }
}

private val NONE = CollectionFilters()

private fun tags(vararg tag: String) = CollectionFilters(tags = tag.toList())

private val PACKING = detail(
    items = listOf(
        item(1, false, section = "Docs", tags = listOf("essential", "docs")),
        item(2, true, section = "Docs", tags = listOf("docs")),
        item(3, false, section = "Docs", tags = listOf("docs", "essential")),
        item(4, false, section = "Clothes", tags = listOf("weather", "clothes")),
        item(5, false, section = "Clothes", tags = listOf("clothes")),
        item(6, false, tags = listOf("tech", "essential")),
        item(7, true, tags = listOf("tech")),
    ),
    fields = TAGS,
    sections = true,
)

class SectionFilterTest {

    private fun keys(content: CollectionContent) = content.sectionFilters.map { it.key }

    @Test
    fun `no sections means no row, however many items`() {
        val content = buildContent(detail(listOf(item(1, section = "A"), item(2, section = "B"))), CollectionTab.Open, NONE)

        assertEquals(emptyList<SectionFilter>(), content.sectionFilters)
    }

    @Test
    fun `a single group means no row`() {
        val content = buildContent(detail(listOf(item(1, section = "A"), item(2, section = "A")), sections = true), CollectionTab.Open, NONE)

        assertEquals(emptyList<SectionFilter>(), content.sectionFilters)
    }

    @Test
    fun `several groups give All, the sections in arrival order, then No section last`() {
        val items = listOf(item(1, section = "Zeta"), item(2), item(3, section = "Alpha"), item(4, section = "Zeta"))
        val content = buildContent(detail(items, sections = true), CollectionTab.Open, NONE)

        assertEquals(listOf(null, "Zeta", "Alpha", NO_SECTION_KEY), keys(content))
        assertEquals(listOf("All", "Zeta", "Alpha", "No section"), content.sectionFilters.map { it.label })
        assertEquals(listOf(true, false, false, false), content.sectionFilters.map { it.selected })
    }

    @Test
    fun `No section is left out when every item has a section`() {
        val items = listOf(item(1, section = "A"), item(2, section = "B"))

        assertEquals(listOf(null, "A", "B"), keys(buildContent(detail(items, sections = true), CollectionTab.Open, NONE)))
    }

    @Test
    fun `the row follows the tab`() {
        // Open holds Docs and Clothes and none; Closed holds only Docs and none.
        val open = buildContent(PACKING, CollectionTab.Open, NONE)
        val closed = buildContent(PACKING, CollectionTab.Closed, NONE)

        assertEquals(listOf(null, "Docs", "Clothes", NO_SECTION_KEY), keys(open))
        assertEquals(listOf(null, "Docs", NO_SECTION_KEY), keys(closed))
    }

    @Test
    fun `picking one section keeps only its items and hides its heading`() {
        val content = buildContent(PACKING, CollectionTab.Open, CollectionFilters(section = "Clothes"))

        assertEquals(listOf(4, 5), content.groups.single().items.map { it.itemId })
        assertNull(content.groups.single().heading)
        assertEquals(listOf("Clothes"), content.sectionFilters.filter { it.selected }.map { it.key })
    }

    @Test
    fun `headings stay for All`() {
        val groups = buildContent(PACKING, CollectionTab.Open, NONE).groups

        assertEquals(listOf("Docs", "Clothes", "No section"), groups.map { it.heading })
    }

    @Test
    fun `picking No section shows the items that have none`() {
        val content = buildContent(PACKING, CollectionTab.Open, CollectionFilters(section = NO_SECTION_KEY))

        assertEquals(listOf(6), content.groups.single().items.map { it.itemId })
        assertNull(content.groups.single().heading)
    }

    @Test
    fun `a picked section this tab does not have stays in the row so it can be taken back`() {
        val picked = CollectionFilters(section = "Clothes")
        val content = buildContent(PACKING, CollectionTab.Closed, picked)

        assertEquals(listOf(null, "Docs", "Clothes", NO_SECTION_KEY), keys(content))
        assertEquals("Nothing matches these filters.", content.emptyText)
    }

    @Test
    fun `a section is ignored by a collection that has no sections`() {
        val content = buildContent(detail(listOf(item(1), item(2))), CollectionTab.Open, CollectionFilters(section = "A"))

        assertEquals(2, content.groups.single().items.size)
        assertEquals(false, content.hasActiveFilters)
    }
}

class TagOptionsTest {

    private fun options(filters: CollectionFilters, tab: CollectionTab = CollectionTab.Open, d: CollectionDetailDto = PACKING) =
        buildContent(d, tab, filters).tagOptions

    private fun CollectionContent.shown() = groups.flatMap { it.items }.map { it.itemId }

    @Test
    fun `counts are per tab, most first and ties alphabetical`() {
        val open = options(NONE)

        // Open items: essential x3 (1,3,6), docs x2 (1,3), clothes x2 (4,5), weather x1, tech x1.
        assertEquals(
            listOf("essential" to 3, "clothes" to 2, "docs" to 2, "tech" to 1, "weather" to 1),
            open.map { it.tag to it.count },
        )
        assertEquals(true, open.all { it.enabled && !it.chosen })
    }

    @Test
    fun `the other tab counts its own`() {
        assertEquals(listOf("docs" to 1, "tech" to 1), options(NONE, CollectionTab.Closed).map { it.tag to it.count })
    }

    @Test
    fun `counts follow the picked section`() {
        val inDocs = options(CollectionFilters(section = "Docs"))

        assertEquals(listOf("docs" to 2, "essential" to 2), inDocs.map { it.tag to it.count })
    }

    @Test
    fun `an item must carry every chosen tag`() {
        val content = buildContent(PACKING, CollectionTab.Open, tags("docs", "essential"))

        assertEquals(listOf(1, 3), content.shown())
        assertEquals(listOf(1, 3), buildContent(PACKING, CollectionTab.Open, tags("essential")).shown().filter { it != 6 })
    }

    @Test
    fun `a count is what would remain with that tag added to the chosen ones`() {
        val options = options(tags("essential"))

        assertEquals(3, options.single { it.tag == "essential" }.count)
        assertEquals(2, options.single { it.tag == "docs" }.count)
        assertEquals(1, options.single { it.tag == "tech" }.count)
    }

    @Test
    fun `a tag that would leave nothing is disabled, and a chosen one never is`() {
        val options = options(tags("docs"))

        val weather = options.single { it.tag == "weather" }
        assertEquals(0, weather.count)
        assertEquals(false, weather.enabled)
        assertEquals(false, options.single { it.tag == "tech" }.enabled)
        val docs = options.single { it.tag == "docs" }
        assertEquals(true, docs.chosen)
        assertEquals(true, docs.enabled)
    }

    @Test
    fun `a chosen tag that matches nothing in this tab stays listed and can be removed`() {
        val options = options(tags("weather"), CollectionTab.Closed)

        val weather = options.single { it.tag == "weather" }
        assertEquals(true, weather.chosen)
        assertEquals(0, weather.count)
        assertEquals(true, weather.enabled)
    }

    @Test
    fun `no tags field means no options and chosen tags are ignored`() {
        val plain = detail(listOf(item(1), item(2)))
        val content = buildContent(plain, CollectionTab.Open, tags("a"))

        assertEquals(emptyList<TagOption>(), content.tagOptions)
        assertNull(content.tagsLabel)
        assertEquals(2, content.shown().size)
    }
}

class TagsLabelTest {

    @Test
    fun `the pill says Tags, then Tags and how many are active`() {
        assertEquals("Tags", buildContent(PACKING, CollectionTab.Open, NONE).tagsLabel)
        assertEquals("Tags · 1", buildContent(PACKING, CollectionTab.Open, tags("docs")).tagsLabel)
        assertEquals("Tags · 2", buildContent(PACKING, CollectionTab.Open, tags("docs", "essential")).tagsLabel)
    }

    @Test
    fun `no pill when the tab and section carry no tags`() {
        val untagged = detail(listOf(item(1), item(2)), fields = TAGS)

        assertNull(buildContent(untagged, CollectionTab.Open, NONE).tagsLabel)
    }

    @Test
    fun `an active tag keeps the pill even where nothing carries it`() {
        val untagged = detail(listOf(item(1), item(2)), fields = TAGS)

        assertEquals("Tags · 1", buildContent(untagged, CollectionTab.Open, tags("x")).tagsLabel)
    }
}

class FilterPersistenceTest {

    @Test
    fun `the same filters apply on either tab`() {
        val filters = CollectionFilters(section = "Docs", tags = listOf("docs"))

        val open = buildContent(PACKING, CollectionTab.Open, filters)
        val closed = buildContent(PACKING, CollectionTab.Closed, filters)

        assertEquals(listOf(1, 3), open.groups.flatMap { it.items }.map { it.itemId })
        assertEquals(listOf(2), closed.groups.flatMap { it.items }.map { it.itemId })
        assertEquals("Tags · 1", closed.tagsLabel)
    }

    @Test
    fun `a chosen tag reaching zero on the other tab stays chosen and shows the empty state`() {
        val closed = buildContent(PACKING, CollectionTab.Closed, tags("weather"))

        assertEquals("Nothing matches these filters.", closed.emptyText)
        assertEquals(true, closed.hasActiveFilters)
        assertEquals("Tags · 1", closed.tagsLabel)
        assertEquals(true, closed.tagOptions.single { it.tag == "weather" }.chosen)
    }
}

class GroupingTest {

    @Test
    fun `without sections there is one group and no heading`() {
        val groups = buildContent(detail(listOf(item(1), item(2))), CollectionTab.Open, CollectionFilters()).groups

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
        val groups = buildContent(detail(items, sections = true), CollectionTab.Open, CollectionFilters()).groups

        // Never sorted and never merged: Zeta returns after Alpha as a group of its own.
        assertEquals(listOf("Zeta", "Alpha", "Zeta"), groups.map { it.heading })
        assertEquals(listOf(listOf(1, 2), listOf(3), listOf(4)), groups.map { g -> g.items.map { it.itemId } })
    }

    @Test
    fun `items with no section are grouped under No section, in place`() {
        val items = listOf(item(1, section = "Docs"), item(2), item(3, section = " "))
        val groups = buildContent(detail(items, sections = true), CollectionTab.Open, CollectionFilters()).groups

        assertEquals(listOf("Docs", "No section"), groups.map { it.heading })
        assertEquals(listOf(2, 3), groups.last().items.map { it.itemId })
    }

    @Test
    fun `sections are ignored when the schema says there are none`() {
        val groups = buildContent(detail(listOf(item(1, section = "A"), item(2, section = "B"))), CollectionTab.Open, CollectionFilters()).groups

        assertEquals(1, groups.size)
        assertNull(groups.single().heading)
    }

    @Test
    fun `a group only holds what the tab and tag let through`() {
        val items = listOf(item(1, false, "A"), item(2, true, "A"), item(3, true, "B"))
        val groups = buildContent(detail(items, sections = true), CollectionTab.Closed, CollectionFilters()).groups

        assertEquals(listOf("A", "B"), groups.map { it.heading })
        assertEquals(listOf(2), groups.first().items.map { it.itemId })
    }
}

class EmptyTextTest {

    private fun text(
        items: List<CollectionItemDto>,
        tab: CollectionTab = CollectionTab.Open,
        filters: CollectionFilters = NONE,
        status: SchemaStatusDto? = OPEN_DONE,
        archived: Boolean = false,
        fields: List<SchemaFieldDto> = emptyList(),
        sections: Boolean = false,
    ) = buildContent(detail(items, status = status, fields = fields, archived = archived, sections = sections), tab, filters).emptyText

    @Test
    fun `rows to show means no empty text`() {
        assertNull(text(listOf(item(1))))
    }

    @Test
    fun `an active filter that empties the list says nothing matches, and offers to clear`() {
        val content = buildContent(detail(listOf(item(1, tags = listOf("a"))), fields = TAGS), CollectionTab.Open, tags("x"))

        assertEquals("Nothing matches these filters.", content.emptyText)
        assertEquals(true, content.hasActiveFilters)
    }

    @Test
    fun `a section filter that empties the list says the same`() {
        assertEquals(
            "Nothing matches these filters.",
            text(listOf(item(1, section = "A")), filters = CollectionFilters(section = "B"), sections = true),
        )
    }

    @Test
    fun `clearing the filters brings the rows back`() {
        val tagged = detail(listOf(item(1, tags = listOf("a"))), fields = TAGS)

        assertEquals(null, buildContent(tagged, CollectionTab.Open, NONE).emptyText)
        assertEquals(false, buildContent(tagged, CollectionTab.Open, NONE).hasActiveFilters)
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
        assertEquals("Nothing here yet. Add the first one below, or ask Jarvis in chat.", text(emptyList()))
        assertEquals(
            "Nothing here yet. Add the first one below, or ask Jarvis in chat.",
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

class LingerTest {

    private val items = listOf(item(1, false), item(2, true), item(3, false))
    private val plain = detail(items)

    private fun ids(content: CollectionContent) = content.groups.flatMap { it.items }.map { it.itemId }

    @Test
    fun `an item just ticked stays in the Open tab it left, among the rest`() {
        // Item 2 was open a moment ago and is closed now.
        val content = buildContent(plain, CollectionTab.Open, NONE, lingering = mapOf(2 to false))

        assertEquals(listOf(1, 2, 3), ids(content))
    }

    @Test
    fun `it is already in the Closed tab, where it arrived`() {
        val content = buildContent(plain, CollectionTab.Closed, NONE, lingering = mapOf(2 to false))

        assertEquals(listOf(2), ids(content))
    }

    @Test
    fun `an item just reopened stays in the Closed tab it left`() {
        // Item 1 was closed a moment ago and is open now.
        val content = buildContent(plain, CollectionTab.Closed, NONE, lingering = mapOf(1 to true))

        assertEquals(listOf(1, 2), ids(content))
    }

    @Test
    fun `without lingering the tabs are exactly the agent's flags`() {
        assertEquals(listOf(1, 3), ids(buildContent(plain, CollectionTab.Open, NONE)))
        assertEquals(listOf(2), ids(buildContent(plain, CollectionTab.Closed, NONE)))
    }

    @Test
    fun `the tab counts never include a lingering item twice`() {
        val content = buildContent(plain, CollectionTab.Open, NONE, lingering = mapOf(2 to false))

        assertEquals("Open · 2", content.openLabel)
        assertEquals("Done · 1", content.closedLabel)
    }
}

class AddSectionTest {

    private val sections = listOf("Docs", "Clothes")

    @Test
    fun `the sections to add to are those the items use, in arrival order`() {
        val items = listOf(item(1, section = "Docs"), item(2), item(3, section = "Clothes"), item(4, section = "Docs"))

        assertEquals(sections, addableSections(detail(items, sections = true)))
    }

    @Test
    fun `a collection without sections has none to add to`() {
        assertEquals(emptyList<String>(), addableSections(detail(listOf(item(1, section = "Docs")))))
    }

    @Test
    fun `with no choice the section the list is filtered to is the default, else none`() {
        assertEquals("Clothes", resolveAddSection(sections, chosen = null, filterSection = "Clothes"))
        assertNull(resolveAddSection(sections, chosen = null, filterSection = null))
        assertNull(resolveAddSection(sections, chosen = null, filterSection = NO_SECTION_KEY))
        assertNull(resolveAddSection(sections, chosen = null, filterSection = "Gone"))
    }

    @Test
    fun `a choice beats the filter, and none is a choice`() {
        assertEquals("Docs", resolveAddSection(sections, chosen = "Docs", filterSection = "Clothes"))
        assertNull(resolveAddSection(sections, chosen = NO_SECTION_KEY, filterSection = "Clothes"))
    }

    @Test
    fun `a chosen section that has left the payload resets to none`() {
        assertNull(resolveAddSection(sections, chosen = "Toiletries", filterSection = "Clothes"))
    }

    @Test
    fun `the chips are every section then None, the resolved one selected`() {
        assertEquals(
            listOf(
                AddSectionChoice("Docs", "Docs", false),
                AddSectionChoice("Clothes", "Clothes", true),
                AddSectionChoice(null, "None", false),
            ),
            addSectionChoices(sections, "Clothes"),
        )
        assertEquals(listOf(false, false, true), addSectionChoices(sections, null).map { it.selected })
    }

    @Test
    fun `the picker shows only while there is a draft`() {
        assertEquals(true, showAddSectionPicker(sections, draftBlank = false))
        assertEquals(false, showAddSectionPicker(sections, draftBlank = true))
    }

    @Test
    fun `the picker never shows where there are no sections`() {
        assertEquals(false, showAddSectionPicker(emptyList(), draftBlank = false))
        assertEquals(false, showAddSectionPicker(emptyList(), draftBlank = true))
    }

    @Test
    fun `once the draft is blank a manual choice no longer counts, so the filter section applies again`() {
        // The caller passes no choice for a blank draft: the filter's section is the default.
        assertEquals("Clothes", resolveAddSection(sections, chosen = null, filterSection = "Clothes"))
        // While a draft is being written, the manual choice beats the filter.
        assertEquals("Docs", resolveAddSection(sections, chosen = "Docs", filterSection = "Clothes"))
    }

    @Test
    fun `an explicit None made during a draft is a manual choice, forgotten the same way`() {
        assertNull(resolveAddSection(sections, chosen = NO_SECTION_KEY, filterSection = "Clothes"))
        assertEquals("Clothes", resolveAddSection(sections, chosen = null, filterSection = "Clothes"))
    }

    @Test
    fun `the bar is for live collections only`() {
        assertEquals(true, showAddBar(detail(listOf(item(1)))))
        assertEquals(false, showAddBar(detail(listOf(item(1)), archived = true)))
    }
}

class HeaderWithoutTest {

    @Test
    fun `deleted items come off the counts, open ones off the open count`() {
        val d = detail(listOf(item(1, false), item(2, true), item(3, false)))

        val header = headerWithout(d, setOf(1, 2))

        assertEquals(1, header.itemCount)
        assertEquals(1, header.openCount)
    }

    @Test
    fun `a collection with no status keeps a null open count`() {
        val d = detail(listOf(item(1, null), item(2, null)), status = null)

        val header = headerWithout(d, setOf(1))

        assertEquals(1, header.itemCount)
        assertNull(header.openCount)
    }

    @Test
    fun `an id the list does not have changes nothing, and nothing gone returns the header as is`() {
        val d = detail(listOf(item(1, false)))

        assertEquals(d.collection, headerWithout(d, setOf(9)))
        assertEquals(d.collection, headerWithout(d, emptySet()))
    }

    @Test
    fun `the counts never go below zero`() {
        val d = detail(listOf(item(1, false)))

        val header = headerWithout(d.copy(collection = d.collection.copy(itemCount = 0, openCount = 0)), setOf(1))

        assertEquals(0, header.itemCount)
        assertEquals(0, header.openCount)
    }
}
