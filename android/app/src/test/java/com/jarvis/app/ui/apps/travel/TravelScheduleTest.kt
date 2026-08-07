package com.jarvis.app.ui.apps.travel

import com.jarvis.app.data.apps.TravelDayDto
import com.jarvis.app.data.apps.TravelItemDto
import com.jarvis.app.data.apps.TravelTripDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TravelScheduleTest {

    private fun item(
        entryId: Int = 1,
        title: String = "Item",
        startTime: String? = null,
        endTime: String? = null,
        role: String = TravelItemDto.ROLE_SINGLE,
        itemType: String = "place",
        startDate: String = "2027-05-02",
        endDate: String? = null,
    ) = TravelItemDto(
        entryId = entryId,
        itemType = itemType,
        title = title,
        startDate = startDate,
        endDate = endDate,
        startTime = startTime,
        endTime = endTime,
        role = role,
    )

    private fun day(
        date: String = "2027-05-02",
        dayNumber: Int? = 1,
        outsideWindow: Boolean = false,
        isToday: Boolean = false,
        items: List<TravelItemDto> = emptyList(),
    ) = TravelDayDto(
        date = date,
        dayNumber = dayNumber,
        outsideWindow = outsideWindow,
        isToday = isToday,
        items = items,
    )

    // ---------------------------------------------------------------- scheduleOrder

    @Test
    fun `a single item sorts by its own start time`() {
        val early = item(entryId = 1, title = "Breakfast", startTime = "08:00")
        val late = item(entryId = 2, title = "Dinner", startTime = "20:00")
        val ordered = scheduleOrder(listOf(late, early))
        assertEquals(listOf(early, late), ordered)
    }

    @Test
    fun `an end role sorts by its arrival time, not its departure`() {
        // Departed 22:40 the night before, arrives 06:10 on this day — the day it draws on
        // reads it by the moment it actually touches, not the moment it began.
        val overnightArrival = item(
            entryId = 1, title = "Night flight in", role = TravelItemDto.ROLE_END,
            startTime = "22:40", endTime = "06:10",
        )
        val breakfast = item(entryId = 2, title = "Breakfast", startTime = "08:00")
        val ordered = scheduleOrder(listOf(breakfast, overnightArrival))
        assertEquals(listOf(overnightArrival, breakfast), ordered)
    }

    @Test
    fun `a start role sorts by its departure time`() {
        val departure = item(
            entryId = 1, title = "Night flight out", role = TravelItemDto.ROLE_START,
            startTime = "22:40", endTime = "06:10",
        )
        val lunch = item(entryId = 2, title = "Lunch", startTime = "12:00")
        val ordered = scheduleOrder(listOf(departure, lunch))
        assertEquals(listOf(lunch, departure), ordered)
    }

    @Test
    fun `continuation items never reach the timeline, timed or not`() {
        val stay = item(
            entryId = 1, title = "Rest day under the hotel", role = TravelItemDto.ROLE_CONTINUATION,
            startTime = "09:00",
        )
        val ordered = scheduleOrder(listOf(stay))
        assertTrue(ordered.isEmpty())
    }

    @Test
    fun `an item with neither time set is off the clock entirely, not sorted to an edge`() {
        val untimed = item(entryId = 1, title = "Buy a Suica card")
        val timed = item(entryId = 2, title = "Lunch", startTime = "12:00")
        val ordered = scheduleOrder(listOf(untimed, timed))
        assertEquals(listOf(timed), ordered)
    }

    @Test
    fun `a realistic day interleaves an arrival, a plain stop and a departure correctly`() {
        val arrival = item(
            entryId = 1, title = "Arrives", role = TravelItemDto.ROLE_END,
            startTime = "22:40", endTime = "06:10",
        )
        val lunch = item(entryId = 2, title = "Lunch", startTime = "12:30")
        val loose = item(entryId = 3, title = "No time set")
        val departure = item(
            entryId = 4, title = "Leaves tonight", role = TravelItemDto.ROLE_START,
            startTime = "23:00", endTime = "07:00",
        )
        val ordered = scheduleOrder(listOf(departure, loose, lunch, arrival))
        assertEquals(listOf(arrival, lunch, departure), ordered)
    }

    // ---------------------------------------------------------------- stopCount / isDayEmpty

    @Test
    fun `stop count reads the schedule, not the raw item list`() {
        val d = day(
            items = listOf(
                item(entryId = 1, role = TravelItemDto.ROLE_CONTINUATION, startTime = "09:00"),
                item(entryId = 2, startTime = "12:00"),
            ),
        )
        assertEquals(1, stopCount(d))
    }

    @Test
    fun `a day whose only item is a continuation reads as empty`() {
        val d = day(items = listOf(item(entryId = 1, role = TravelItemDto.ROLE_CONTINUATION, startTime = "09:00")))
        assertTrue(isDayEmpty(d))
    }

    @Test
    fun `a day with a timed stop is not empty`() {
        val d = day(items = listOf(item(entryId = 1, startTime = "09:00")))
        assertFalse(isDayEmpty(d))
    }

    @Test
    fun `untimed items do not save a day from the empty panel — they are not a timeline`() {
        val d = day(items = listOf(item(entryId = 1, title = "Buy a Suica card")))
        assertTrue(isDayEmpty(d))
    }

    // ---------------------------------------------------------------- untimedItems

    @Test
    fun `an untimed single is the drawer's, and nothing else on the day is`() {
        val timed = item(entryId = 1, title = "Lunch", startTime = "12:00")
        val loose = item(entryId = 2, title = "Post the cards")
        val continuation = item(entryId = 3, role = TravelItemDto.ROLE_CONTINUATION)
        val d = day(items = listOf(timed, loose, continuation))
        assertEquals(listOf(loose), untimedItems(d))
    }

    @Test
    fun `an untimed edge of a multi-day item belongs to the frame, never the drawer`() {
        // The agent tags a three-day event start / continuation / end. All three are the day's
        // frame; taking only the middle one is what once dropped its first and last days.
        val d = day(
            items = listOf(
                item(entryId = 1, role = TravelItemDto.ROLE_START, startDate = "2027-05-02", endDate = "2027-05-04"),
                item(entryId = 2, role = TravelItemDto.ROLE_END, startDate = "2027-05-02", endDate = "2027-05-04"),
            ),
        )
        assertTrue(untimedItems(d).isEmpty())
    }

    @Test
    fun `an overnight leg's edges stay on the timeline, since both carry real times`() {
        val departure = item(
            entryId = 1, title = "Sleeper out", role = TravelItemDto.ROLE_START,
            startTime = "21:10", endTime = "08:45",
        )
        val d = day(items = listOf(departure))
        assertTrue(untimedItems(d).isEmpty())
    }

    @Test
    fun `the three readings of a day partition its items — none drawn twice, none dropped`() {
        val items = listOf(
            item(entryId = 1, title = "Arrives", role = TravelItemDto.ROLE_END, endTime = "06:10"),
            item(entryId = 2, title = "Lunch", startTime = "12:30"),
            item(entryId = 3, title = "Festival", role = TravelItemDto.ROLE_CONTINUATION),
            item(entryId = 4, title = "Untimed edge", role = TravelItemDto.ROLE_START),
            item(entryId = 5, title = "Post the cards"),
        )
        val d = day(items = items)
        val drawn = scheduleOrder(items) + items.filter(::isFrameEvent) + untimedItems(d)
        assertEquals(items.size, drawn.size)
        assertEquals(items.toSet(), drawn.toSet())
    }

    @Test
    fun `the pill counts and says nothing else, singular included`() {
        assertEquals("1 more", untimedPillText(1))
        assertEquals("3 more", untimedPillText(3))
    }

    // ---------------------------------------------------------------- defaultDayIndex

    @Test
    fun `during opens on the day flagged as today`() {
        val days = listOf(day(dayNumber = 1), day(dayNumber = 2, isToday = true), day(dayNumber = 3))
        assertEquals(1, defaultDayIndex(days, TravelTripDto.POSITION_DURING))
    }

    @Test
    fun `during falls back to the first day if none is flagged today`() {
        val days = listOf(day(dayNumber = 1), day(dayNumber = 2))
        assertEquals(0, defaultDayIndex(days, TravelTripDto.POSITION_DURING))
    }

    @Test
    fun `before opens on the first day regardless of any today flag`() {
        val days = listOf(day(dayNumber = 1), day(dayNumber = 2, isToday = true))
        assertEquals(0, defaultDayIndex(days, TravelTripDto.POSITION_BEFORE))
    }

    // ---------------------------------------------------------------- defaultTravelTab

    @Test
    fun `an undated trip opens on the wishlist, the only half it can fill`() {
        assertEquals(TravelTab.WISHLIST, defaultTravelTab(TravelTripDto.POSITION_UNDATED))
    }

    @Test
    fun `every trip that has dates opens on the itinerary`() {
        listOf(
            TravelTripDto.POSITION_BEFORE,
            TravelTripDto.POSITION_DURING,
            TravelTripDto.POSITION_AFTER,
        ).forEach { position ->
            assertEquals(TravelTab.ITINERARY, defaultTravelTab(position))
        }
    }

    @Test
    fun `no trip at all opens on the itinerary, which is what an absent trip replaces`() {
        assertEquals(TravelTab.ITINERARY, defaultTravelTab(null))
    }

    // ---------------------------------------------------------------- chip label / meta / empty copy

    @Test
    fun `the chip label reads Day N when a number is present`() {
        assertEquals("Day 3", dayChipLabel(day(dayNumber = 3, date = "2027-05-04")))
    }

    @Test
    fun `the chip label falls back to the date alone when no number is present`() {
        assertEquals("4 May", dayChipLabel(day(dayNumber = null, date = "2027-05-04")))
    }

    @Test
    fun `the meta line is singular at exactly one stop`() {
        val d = day(date = "2027-05-02", items = listOf(item(entryId = 1, startTime = "09:00")))
        assertEquals("Sun 2 May · 1 stop", dayMetaText(d))
    }

    @Test
    fun `the meta line pluralises past one stop`() {
        val d = day(
            date = "2027-05-02",
            items = listOf(item(entryId = 1, startTime = "09:00"), item(entryId = 2, startTime = "12:00")),
        )
        assertEquals("Sun 2 May · 2 stops", dayMetaText(d))
    }

    @Test
    fun `the meta line reads nothing planned rather than zero stops`() {
        assertEquals("Sun 2 May · nothing planned", dayMetaText(day(date = "2027-05-02")))
    }

    @Test
    fun `a day of untimed items alone is the date alone — no count, and never nothing planned`() {
        val d = day(date = "2027-05-02", items = listOf(item(entryId = 1, title = "Post the cards")))
        assertEquals("Sun 2 May", dayMetaText(d))
    }

    @Test
    fun `the empty state's copy is different for today than for any other day`() {
        val today = day(isToday = true, date = "2026-08-06")
        val other = day(isToday = false, date = "2027-04-16")
        assertEquals("Nothing planned for today", emptyDayTitle(today))
        assertEquals("The day is wide open.", emptyDaySubtitle(today))
        assertEquals("Nothing planned for 16 Apr", emptyDayTitle(other))
        assertEquals("A free day. Ask Jarvis to fill it in.", emptyDaySubtitle(other))
    }
}
