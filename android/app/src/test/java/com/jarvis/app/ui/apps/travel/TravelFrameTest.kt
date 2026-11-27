package com.jarvis.app.ui.apps.travel

import com.jarvis.app.data.apps.TravelDayDto
import com.jarvis.app.data.apps.TravelItemDto
import com.jarvis.app.data.apps.TravelPlaceDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The frame's arithmetic, which is where this slice can be wrong: nights are not the days a booking
 * touches, a handover is one row rather than two, and a cliff must not appear on a day that is not a
 * night at all.
 */
class TravelFrameTest {

    private fun stay(
        entryId: Int = 1,
        title: String = "Hotel do Chiado",
        startDate: String,
        endDate: String? = null,
        startTime: String? = null,
        endTime: String? = null,
        address: String? = null,
        notes: String? = null,
    ) = TravelItemDto(
        entryId = entryId,
        itemType = TravelItemDto.TYPE_LODGING,
        title = title,
        startDate = startDate,
        endDate = endDate,
        startTime = startTime,
        endTime = endTime,
        notes = notes,
        place = address?.let { TravelPlaceDto(address = it) },
        role = "stay",
    )

    private fun event(
        title: String = "Sanja Matsuri",
        startDate: String,
        endDate: String,
        category: String? = "sights",
    ) = TravelItemDto(
        entryId = 90,
        itemType = "place",
        title = title,
        startDate = startDate,
        endDate = endDate,
        place = TravelPlaceDto(category = category),
        role = TravelItemDto.ROLE_CONTINUATION,
    )

    /** 2–5 May: four days, and deliberately so — three of them are nights. */
    private val days = listOf("2027-05-02", "2027-05-03", "2027-05-04", "2027-05-05")
        .mapIndexed { i, d -> TravelDayDto(date = d, dayNumber = i + 1, outsideWindow = false, isToday = false) }

    private fun dayAt(date: String, items: List<TravelItemDto> = emptyList()) =
        days.first { it.date == date }.copy(items = items)

    private fun cellsOn(date: String, lodging: List<TravelItemDto>, items: List<TravelItemDto> = emptyList()) =
        dayFrame(dayAt(date, items), days, lodging).flatMap { it.cells }

    /** Only the event cells a day frames — a day with no lodging still raises a cliff row. */
    private fun framedEvents(date: String, vararg items: TravelItemDto) =
        dayFrame(dayAt(date, items.toList()), days, emptyList())
            .flatMap { it.cells }
            .filter { it.tone == TravelFrameTone.EVENT }

    // ---------------------------------------------------------------- nights, not days

    @Test
    fun `a 2 to 5 May booking is three nights and a checkout, not four days`() {
        val booking = listOf(stay(startDate = "2027-05-02", endDate = "2027-05-05"))
        assertEquals(TravelFrameTone.IN, cellsOn("2027-05-02", booking).single().tone)
        assertEquals(TravelFrameTone.STAY, cellsOn("2027-05-03", booking).single().tone)
        assertEquals(TravelFrameTone.STAY, cellsOn("2027-05-04", booking).single().tone)
        assertEquals(TravelFrameTone.OUT, cellsOn("2027-05-05", booking).single().tone)
    }

    @Test
    fun `the collapsed band counts a middle night, and names the last one instead`() {
        val booking = listOf(stay(startDate = "2027-05-02", endDate = "2027-05-05"))
        assertEquals("night 2 of 3", cellsOn("2027-05-03", booking).single().collapsedMeta)
        // Deliberately not "night 3 of 3": the band says the fact worth knowing rather than the
        // ordinal, which the expanded row still carries — asserted here so the substitution is
        // pinned in both directions.
        val last = cellsOn("2027-05-04", booking).single()
        assertEquals("last night", last.collapsedMeta)
        assertEquals("night 3 of 3", last.progress)
    }

    @Test
    fun `the last night is labelled as such and previews the checkout it runs into`() {
        val booking = listOf(stay(startDate = "2027-05-02", endDate = "2027-05-05", endTime = "11:00"))
        val last = cellsOn("2027-05-04", booking).single()
        assertEquals(LABEL_LAST_NIGHT, last.label)
        // In words, on its own line: `out 11:00` beside the label read as a time belonging to
        // tonight when it belongs to tomorrow morning.
        assertEquals("night 3 of 3 · checkout tomorrow at 11:00", last.progress)
        assertNull(last.meta)
        assertEquals("last night", last.collapsedMeta)
    }

    @Test
    fun `every night carries its count, the edges included`() {
        val booking = listOf(
            stay(startDate = "2027-05-02", endDate = "2027-05-05", startTime = "15:00", endTime = "11:00"),
        )
        assertEquals("night 1 of 3", cellsOn("2027-05-02", booking).single().progress)
        assertEquals("night 2 of 3", cellsOn("2027-05-03", booking).single().progress)
        assertEquals(
            "night 3 of 3 · checkout tomorrow at 11:00",
            cellsOn("2027-05-04", booking).single().progress,
        )
        // The checkout day is the one edge with no count, because it is not a night at all.
        assertNull(cellsOn("2027-05-05", booking).single().progress)
        assertEquals("11:00", cellsOn("2027-05-05", booking).single().meta)
    }

    @Test
    fun `a last night with no known checkout time falls back to the night count`() {
        val booking = listOf(stay(startDate = "2027-05-02", endDate = "2027-05-05"))
        assertEquals("night 3 of 3", cellsOn("2027-05-04", booking).single().progress)
    }

    @Test
    fun `a one night booking is a check-in then a checkout, with no night between`() {
        val booking = listOf(stay(startDate = "2027-05-03", endDate = "2027-05-04"))
        assertEquals(LABEL_IN, cellsOn("2027-05-03", booking).single().label)
        // And the checkout day is itself a night with no bed, so the cliff comes with it — the
        // interaction is the point, not an accident of ordering.
        assertEquals(
            listOf(LABEL_OUT, LABEL_NO_BED),
            cellsOn("2027-05-04", booking).map { it.label },
        )
    }

    @Test
    fun `check-in and check-out times are the lodging row's two times`() {
        val booking = listOf(
            stay(startDate = "2027-05-02", endDate = "2027-05-05", startTime = "15:00", endTime = "11:00"),
        )
        // The label row carries a clock time and nothing else; the count is on its own line.
        assertEquals("15:00", cellsOn("2027-05-02", booking).single().meta)
        assertEquals("night 1 of 3", cellsOn("2027-05-02", booking).single().progress)
        assertEquals("11:00", cellsOn("2027-05-05", booking).single().meta)
    }

    // ---------------------------------------------------------------- absent times and dates

    @Test
    fun `a stay with no times keeps its label and note, and simply shows no time`() {
        // The state the payload is actually in until lodging times get a defined meaning: the
        // frame has to read completely without them rather than leaving a hole where one goes.
        val booking = listOf(stay(startDate = "2027-05-02", endDate = "2027-05-05", address = "Rua Nova 1"))
        val checkIn = cellsOn("2027-05-02", booking).single()
        assertEquals(LABEL_IN, checkIn.label)
        assertEquals("Rua Nova 1", checkIn.note)

        // A checkout has no count to fall back on — you are leaving, not spending a night — so
        // its column is simply empty and the label carries it.
        val checkOut = cellsOn("2027-05-05", booking).single()
        assertEquals(LABEL_OUT, checkOut.label)
        assertNull(checkOut.meta)
    }

    @Test
    fun `the collapsed row prefers the time, since that is what a 29dp column is for`() {
        // Expanded has room for both; the band has room for one, and at a desk the time is the
        // one you want. With no time it falls back to the count rather than going blank.
        val timed = listOf(stay(startDate = "2027-05-02", endDate = "2027-05-05", startTime = "15:00"))
        assertEquals("15:00", cellsOn("2027-05-02", timed).single().collapsedMeta)

        val timeless = listOf(stay(startDate = "2027-05-02", endDate = "2027-05-05"))
        assertNull(cellsOn("2027-05-02", timeless).single().meta)
        assertEquals("night 1 of 3", cellsOn("2027-05-02", timeless).single().progress)
        assertEquals("night 1 of 3", cellsOn("2027-05-02", timeless).single().collapsedMeta)
    }

    @Test
    fun `a night in the middle still counts nights with no times at all`() {
        val booking = listOf(stay(startDate = "2027-05-02", endDate = "2027-05-05"))
        assertEquals("night 2 of 3", cellsOn("2027-05-03", booking).single().progress)
    }

    @Test
    fun `a stay with no end date is one night, on its start date only`() {
        // Nothing says when you leave, so nothing is claimed about any later night. Reading it as
        // covering the rest of the trip would be inventing a booking.
        val open = listOf(stay(startDate = "2027-05-02"))
        assertEquals(LABEL_IN, cellsOn("2027-05-02", open).single().label)
        assertEquals(TravelFrameTone.CLIFF, cellsOn("2027-05-03", open).single().tone)
        assertEquals(TravelFrameTone.CLIFF, cellsOn("2027-05-04", open).single().tone)
    }

    @Test
    fun `an open-ended stay leaves every later night counted as unbooked`() {
        val open = listOf(stay(startDate = "2027-05-02"))
        assertEquals(2, unbookedNightCount(days, open))
    }

    @Test
    fun `a booking that ends the day it starts counts no nights at all`() {
        // The agent's CHECK allows end == start; it means a day-use room, not a night. Calling it
        // "night 1 of 1" would describe a night nobody spends there, so the count is absent.
        val sameDay = listOf(stay(startDate = "2027-05-03", endDate = "2027-05-03", startTime = "10:00"))
        val cell = cellsOn("2027-05-03", sameDay).single()
        assertEquals(LABEL_IN, cell.label)
        assertNull(cell.progress)
        // The time still shows, so the row is not left saying nothing.
        assertEquals("10:00", cell.meta)
    }

    @Test
    fun `an absent end date still means one night, which is the least it can mean`() {
        // The mirror of the day-use case: nothing says when you leave, so a night is claimed —
        // where end == start actively says no night was booked.
        val open = listOf(stay(startDate = "2027-05-02"))
        assertEquals("night 1 of 1", cellsOn("2027-05-02", open).single().progress)
    }

    // ---------------------------------------------------------------- the handover

    @Test
    fun `a checkout and a check-in on one day are one row of two cells`() {
        val lodging = listOf(
            stay(entryId = 1, title = "Chiado", startDate = "2027-05-02", endDate = "2027-05-04"),
            stay(entryId = 2, title = "Belmonte", startDate = "2027-05-04", endDate = "2027-05-05"),
        )
        val rows = dayFrame(dayAt("2027-05-04"), days, lodging)
        assertEquals(1, rows.size)
        assertEquals(listOf(TravelFrameTone.OUT, TravelFrameTone.IN), rows.single().cells.map { it.tone })
        assertEquals(listOf("Chiado", "Belmonte"), rows.single().cells.map { it.name })
    }

    @Test
    fun `the leaving bed comes first, so the row reads in the order the day happens`() {
        val lodging = listOf(
            // Deliberately the arriving stay first in the payload.
            stay(entryId = 2, title = "Belmonte", startDate = "2027-05-04", endDate = "2027-05-05"),
            stay(entryId = 1, title = "Chiado", startDate = "2027-05-02", endDate = "2027-05-04"),
        )
        assertEquals(LABEL_OUT, cellsOn("2027-05-04", lodging).first().label)
    }

    // ---------------------------------------------------------------- the cliff

    @Test
    fun `checking out with nothing after it is a checkout beside a cliff`() {
        val lodging = listOf(stay(startDate = "2027-05-02", endDate = "2027-05-03"))
        val cells = cellsOn("2027-05-03", lodging)
        assertEquals(listOf(TravelFrameTone.OUT, TravelFrameTone.CLIFF), cells.map { it.tone })
        assertEquals(LABEL_NO_BED, cells.last().label)
    }

    @Test
    fun `a night with no lodging at all is a cliff on its own`() {
        val cells = cellsOn("2027-05-03", emptyList())
        assertEquals(TravelFrameTone.CLIFF, cells.single().tone)
        assertEquals(LABEL_NO_STAY, cells.single().label)
    }

    @Test
    fun `the trip's last day is a departure, so having no bed then draws no cliff`() {
        // The one case where an absent bed is correct rather than a gap.
        assertTrue(dayFrame(dayAt("2027-05-05"), days, emptyList()).isEmpty())
    }

    @Test
    fun `a cliff reports the trip's unbooked nights, not just this one`() {
        // Only 2 May is covered, so 3 and 4 May are unbooked; 5 May is not a night.
        val lodging = listOf(stay(startDate = "2027-05-02", endDate = "2027-05-03"))
        assertEquals(2, unbookedNightCount(days, lodging))
        assertEquals("2 nights still unbooked", cellsOn("2027-05-04", lodging).single().name)
    }

    @Test
    fun `a cliff shows nothing in the collapsed meta column`() {
        assertNull(cellsOn("2027-05-03", emptyList()).single().collapsedMeta)
    }

    @Test
    fun `a cliff collapses to the immediate fact and expands to the trip-wide count`() {
        // The count is context you opened the row for, not the headline of a single day — so the
        // 29 dp row says what is wrong tonight and only the expanded row says how far it runs.
        val lodging = listOf(stay(startDate = "2027-05-02", endDate = "2027-05-03"))
        val noBed = cellsOn("2027-05-03", lodging).last()
        assertEquals("No bed tonight", noBed.shortName)
        assertEquals("2 nights still unbooked", noBed.name)

        val noStay = cellsOn("2027-05-04", lodging).single()
        assertEquals("No stay booked", noStay.shortName)
        assertEquals("2 nights still unbooked", noStay.name)
    }

    @Test
    fun `every other tone collapses to its own name, since a title cannot be shortened safely`() {
        // All four non-cliff tones, not just the one that was easiest to reach: a handover covers
        // OUT and IN, a middle night covers STAY, and the continuation covers EVENT.
        val lodging = listOf(
            stay(entryId = 1, title = "Chiado", startDate = "2027-05-02", endDate = "2027-05-04"),
            stay(entryId = 2, title = "Belmonte", startDate = "2027-05-04", endDate = "2027-05-05"),
        )
        val handover = cellsOn("2027-05-04", lodging)
        assertEquals(listOf(TravelFrameTone.OUT, TravelFrameTone.IN), handover.map { it.tone })
        handover.forEach { assertEquals(it.name, it.shortName) }

        val night = cellsOn("2027-05-03", lodging).single()
        assertEquals(TravelFrameTone.STAY, night.tone)
        assertEquals(night.name, night.shortName)

        val event = dayFrame(
            dayAt("2027-05-03", listOf(event(startDate = "2027-05-02", endDate = "2027-05-04"))),
            days,
            emptyList(),
        ).last().cells.single()
        assertEquals(TravelFrameTone.EVENT, event.tone)
        assertEquals(event.name, event.shortName)
    }

    @Test
    fun `a day a stay covers never draws a cliff`() {
        val booking = listOf(stay(startDate = "2027-05-02", endDate = "2027-05-05"))
        days.dropLast(1).forEach { night ->
            assertTrue(
                "cliff drawn on ${night.date}",
                cellsOn(night.date, booking).none { it.tone == TravelFrameTone.CLIFF },
            )
        }
    }

    // ---------------------------------------------------------------- events

    @Test
    fun `a continuation is its own row, after the bed`() {
        val booking = listOf(stay(startDate = "2027-05-02", endDate = "2027-05-05"))
        val rows = dayFrame(
            dayAt("2027-05-03", listOf(event(startDate = "2027-05-02", endDate = "2027-05-04"))),
            days,
            booking,
        )
        assertEquals(2, rows.size)
        assertEquals(TravelFrameTone.STAY, rows[0].cells.single().tone)
        assertEquals(TravelFrameTone.EVENT, rows[1].cells.single().tone)
    }

    @Test
    fun `an event counts days inclusive, unlike a stay counting nights`() {
        val rows = dayFrame(
            dayAt("2027-05-03", listOf(event(startDate = "2027-05-02", endDate = "2027-05-04"))),
            days,
            emptyList(),
        )
        assertEquals("day 2 of 3", rows.last().cells.single().progress)
        assertEquals(LABEL_ALL_DAY, rows.last().cells.single().label)
    }

    @Test
    fun `an event carries its category so the row can take that colour`() {
        val rows = dayFrame(
            dayAt("2027-05-03", listOf(event(startDate = "2027-05-02", endDate = "2027-05-04", category = "outdoors"))),
            days,
            emptyList(),
        )
        assertEquals("outdoors", rows.last().cells.single().category)
    }

    @Test
    fun `an all-day event is framed on every day it covers, first and last included`() {
        // Regression: the agent tags a three-day event start / continuation / end, and taking only
        // the middle one dropped its first and last days out of the frame — and being untimed they
        // were dropped from the timeline too, so they appeared nowhere at all.
        fun spanning(role: String) = TravelItemDto(
            entryId = 90, itemType = "place", title = "Festas de Lisboa",
            startDate = "2027-05-02", endDate = "2027-05-04",
            place = TravelPlaceDto(category = "sights"), role = role,
        )
        val first = dayFrame(dayAt("2027-05-02", listOf(spanning(TravelItemDto.ROLE_START))), days, emptyList())
        val middle = dayFrame(dayAt("2027-05-03", listOf(spanning(TravelItemDto.ROLE_CONTINUATION))), days, emptyList())
        val last = dayFrame(dayAt("2027-05-04", listOf(spanning(TravelItemDto.ROLE_END))), days, emptyList())

        assertEquals("day 1 of 3", first.last().cells.single().progress)
        assertEquals("day 2 of 3", middle.last().cells.single().progress)
        assertEquals("day 3 of 3", last.last().cells.single().progress)
        listOf(first, middle, last).forEach {
            assertEquals(TravelFrameTone.EVENT, it.last().cells.single().tone)
        }
    }

    @Test
    fun `a multi-day item that carries times stays on the timeline, not in the frame`() {
        // The overnight flight, and the reason the times decide this rather than the role: its
        // start and end days each have a real departure and arrival to sit at on the clock.
        val flight = TravelItemDto(
            entryId = 91, itemType = TravelItemDto.TYPE_TRANSIT, title = "Night flight in",
            startDate = "2027-05-02", endDate = "2027-05-03",
            startTime = "22:40", endTime = "06:10", role = TravelItemDto.ROLE_START,
        )
        // Asserting on the event's absence, not the frame's — with no lodging these days also
        // raise a cliff, so an empty frame was never the right expectation.
        assertTrue(framedEvents("2027-05-02", flight).isEmpty())
        assertTrue(framedEvents("2027-05-03", flight.copy(role = TravelItemDto.ROLE_END)).isEmpty())
    }

    @Test
    fun `a span of one draws no count, since ALL DAY already says it`() {
        // `day 1 of 1` is true and useless. The count exists to say where you are in a span, so a
        // span of one has nothing to say — and the row still reads completely without it.
        val oneDay = TravelItemDto(
            entryId = 93, itemType = "place", title = "Festas de Lisboa",
            startDate = "2027-05-03", endDate = "2027-05-03",
            place = TravelPlaceDto(category = "sights"), role = TravelItemDto.ROLE_CONTINUATION,
        )
        val cell = framedEvents("2027-05-03", oneDay).single()
        assertEquals(LABEL_ALL_DAY, cell.label)
        assertEquals("Festas de Lisboa", cell.name)
        assertNull(cell.progress)
        assertNull(cell.collapsedMeta)

        // The same for an untimed item with no end date at all, which is the legitimate version of
        // a one-day span rather than a contradictory one.
        val open = oneDay.copy(endDate = null, role = TravelItemDto.ROLE_START)
        assertNull(framedEvents("2027-05-03", open).single().progress)
    }

    @Test
    fun `a count outside its own span draws nothing rather than a confident wrong one`() {
        // A guard, not a design case: an item is only ever placed on days it touches, so the only
        // way here is a payload disagreeing with itself. A count is the one thing on this row nobody
        // can check by eye, which makes wrong worse than absent.
        val outOfSpan = TravelItemDto(
            entryId = 94, itemType = "place", title = "Festas de Lisboa",
            startDate = "2027-05-02", endDate = "2027-05-03",
            place = TravelPlaceDto(category = "sights"), role = TravelItemDto.ROLE_CONTINUATION,
        )
        val stray = framedEvents("2027-05-05", outOfSpan).single()
        assertEquals(LABEL_ALL_DAY, stray.label)
        assertNull(stray.progress)
        assertNull(stray.collapsedMeta)
    }

    @Test
    fun `an untimed single-day item is the drawer's business, not the frame's`() {
        // One day's errand with no time set is not an all-day event, and the frame must not claim
        // it — that is the line between the frame and the untimed drawer.
        val errand = TravelItemDto(
            entryId = 92, itemType = "place", title = "Buy tram tickets",
            startDate = "2027-05-03", role = TravelItemDto.ROLE_SINGLE,
        )
        assertTrue(framedEvents("2027-05-03", errand).isEmpty())
    }

    @Test
    fun `only continuations reach the frame, never a timed item`() {
        val timed = TravelItemDto(
            entryId = 5, itemType = "place", title = "Lunch",
            startDate = "2027-05-03", startTime = "13:00", role = TravelItemDto.ROLE_SINGLE,
        )
        val rows = dayFrame(dayAt("2027-05-03", listOf(timed)), days, emptyList())
        assertTrue(rows.none { row -> row.cells.any { it.tone == TravelFrameTone.EVENT } })
    }

    // ---------------------------------------------------------------- the note

    @Test
    fun `the note joins the address and whatever else was written down`() {
        val booking = listOf(
            stay(startDate = "2027-05-02", endDate = "2027-05-05", address = "Rua Nova 1", notes = "breakfast 07:00"),
        )
        assertEquals("Rua Nova 1 · breakfast 07:00", cellsOn("2027-05-03", booking).single().note)
    }

    @Test
    fun `a stay with neither an address nor a note has no slip at all`() {
        val booking = listOf(stay(startDate = "2027-05-02", endDate = "2027-05-05"))
        assertNull(cellsOn("2027-05-03", booking).single().note)
    }

    @Test
    fun `an address alone is note enough`() {
        val booking = listOf(stay(startDate = "2027-05-02", endDate = "2027-05-05", address = "Rua Nova 1"))
        assertEquals("Rua Nova 1", cellsOn("2027-05-03", booking).single().note)
    }
}
