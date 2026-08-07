package com.jarvis.app.ui.apps.travel

import com.jarvis.app.data.apps.TravelDayDto
import com.jarvis.app.data.apps.TravelItemDto
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * What a frame row's cell is, which decides its tone rather than its shape.
 *
 * **The tone carries the meaning.** [OUT] recedes behind a faint wash with a muted name, because it
 * is the bed being left; [IN] is the live one; [CLIFF] is the only row reporting something absent.
 * A day mixing them stacks with no new rules, which is the whole point of one row model.
 */
enum class TravelFrameTone { STAY, OUT, IN, EVENT, CLIFF }

/**
 * One cell of a frame row. A row holds one, or **two side by side for a handover** — a day where one
 * bed ends and another begins is one event, not two facts that happen to share a date.
 *
 * [collapsedMeta] is separate from [meta] because the two say different things: collapsed, a last
 * night reads `last night`; expanded, it previews `out 11:00 tomorrow`. A null [collapsedMeta] means
 * the 29 dp row shows none — the cliff has nothing to put there.
 */
data class TravelFrameCell(
    val tone: TravelFrameTone,
    val label: String,
    /**
     * A **clock time**, beside the label — and nothing else. It shares that row with the label and
     * the Maps button, so it is the narrowest thing on the cell and anything longer truncated.
     */
    val meta: String?,
    /**
     * Where the stay is up to, on **a line of its own** under the name. Counts and prose live here
     * rather than in [meta] because they need the width: `night 3 of 3 · checkout tomorrow at
     * 11:00` says plainly what an `out 11:00` crammed beside the label did not.
     */
    val progress: String?,
    val collapsedMeta: String?,
    val name: String,
    /**
     * The name the 29 dp row shows, which is **not always the expanded one**. A cliff expands to
     * the trip-wide count and collapses to the immediate fact — the count is context you asked
     * for, not the headline of a single day.
     */
    val shortName: String,
    val note: String?,
    /** An event's own category, for its glyph and colour. Null on every other tone. */
    val category: String? = null,
    val mapsUrl: String? = null,
    val lat: Double? = null,
    val lng: Double? = null,
)

data class TravelFrameRow(val cells: List<TravelFrameCell>)

internal const val LABEL_TONIGHT = "TONIGHT"
internal const val LABEL_LAST_NIGHT = "LAST NIGHT"
internal const val LABEL_OUT = "OUT"
internal const val LABEL_IN = "IN"
internal const val LABEL_NO_BED = "NO BED"
internal const val LABEL_NO_STAY = "NO STAY"
internal const val LABEL_ALL_DAY = "ALL DAY"

/** Joins the two things a meta column can hold at once — the stay's progress and a clock time. */
private const val META_SEPARATOR = " · "

/**
 * Everything the day's frame pins, in row order: the lodging row first, then one row per all-day
 * event — the order the design stacks them in.
 *
 * **Nights are `start_date`..`end_date - 1`, and the checkout day is its own thing.** A 2→5 May
 * booking is three nights and a checkout, not four days: the naive span arithmetic would claim a
 * fourth night you are not there for, which is exactly why the `OUT` cell exists.
 *
 * [days] is the in-window list, needed for two things a single day cannot answer: whether this day
 * is a **night** at all (the trip's last day is a departure, so having no bed then is correct rather
 * than a gap), and how many nights across the trip have no bed, which is what a cliff row reports.
 */
fun dayFrame(
    day: TravelDayDto,
    days: List<TravelDayDto>,
    lodging: List<TravelItemDto>,
): List<TravelFrameRow> {
    val rows = mutableListOf<TravelFrameRow>()
    lodgingRow(day, days, lodging)?.let(rows::add)
    day.items
        .filter(::isFrameEvent)
        .mapTo(rows) { TravelFrameRow(listOf(eventCell(it, day.date))) }
    return rows
}

/**
 * Whether an item belongs to the day's **frame** rather than its timeline.
 *
 * **A `continuation` always does** — it has no moment by construction. **So does the first or last
 * day of a multi-day item carrying no times at all**, and missing that was a real defect: the agent
 * tags a three-day event `start · continuation · end`, so taking only the middle one dropped its
 * first and last days from the frame — and being untimed they were dropped from the timeline too,
 * appearing nowhere. The design shows the same event on every day it covers, counting `day 1 of 3`
 * through `day 3 of 3`.
 *
 * **The times are what decide it, not the role**, and the overnight flight is why: its `start` and
 * `end` days each carry a real departure and arrival, so it stays a timeline row with a clock
 * position. An all-day event has none on any of its days.
 *
 * A `single` untimed item is deliberately **not** this — one day's errand with no time set is the
 * untimed drawer's business, not the frame's. That is the line between them: the frame holds what
 * spans days, the drawer holds what has simply not been scheduled.
 */
internal fun isFrameEvent(item: TravelItemDto): Boolean = when (item.role) {
    TravelItemDto.ROLE_CONTINUATION -> true
    TravelItemDto.ROLE_START, TravelItemDto.ROLE_END ->
        item.startTime == null && item.endTime == null
    else -> false
}

/**
 * The bed situation, as one row.
 *
 * The pairing is the interesting part: a checkout and a check-in on one day are **one row of two
 * cells**, and a checkout with nothing following is a checkout beside a cliff. A day already covered
 * by a stay never draws a cliff, whatever else happens on it.
 */
private fun lodgingRow(
    day: TravelDayDto,
    days: List<TravelDayDto>,
    lodging: List<TravelItemDto>,
): TravelFrameRow? {
    var checkIn: TravelFrameCell? = null
    var staying: TravelFrameCell? = null
    var checkOut: TravelFrameCell? = null

    lodging.forEach { stay ->
        when (stayRoleOn(day.date, stay)) {
            TravelFrameTone.IN -> checkIn = checkInCell(stay)
            TravelFrameTone.STAY -> staying = stayCell(stay, day.date)
            TravelFrameTone.OUT -> checkOut = checkOutCell(stay)
            else -> Unit
        }
    }

    val hasBedTonight = checkIn != null || staying != null
    val out = checkOut
    // **A check-in wins over a night already under way**, which only differs when two bookings
    // overlap — one arriving today while another still covers tonight. That is contradictory data
    // rather than a case to design for, and of the two the arrival is the one you act on, so it is
    // the one drawn. The other is dropped rather than stacked, so the row stays a row.
    return when {
        out != null && checkIn != null -> TravelFrameRow(listOf(out, checkIn!!))
        // Checked out, and nothing takes over a night you still need a bed for.
        out != null && !hasBedTonight && isNight(day, days) ->
            TravelFrameRow(listOf(out, cliffCell(LABEL_NO_BED, "tonight", "No bed tonight", days, lodging)))
        out != null -> TravelFrameRow(listOf(out))
        checkIn != null -> TravelFrameRow(listOf(checkIn!!))
        staying != null -> TravelFrameRow(listOf(staying!!))
        isNight(day, days) ->
            TravelFrameRow(
                listOf(cliffCell(LABEL_NO_STAY, fullDate(day.date), "No stay booked", days, lodging)),
            )
        else -> null
    }
}

/**
 * What a stay is doing on one date, or null if it does not touch it.
 *
 * The check-in day is [TravelFrameTone.IN] rather than also a night of its own — the arriving cell
 * is that night. Only the nights after it are [TravelFrameTone.STAY].
 */
internal fun stayRoleOn(date: String, stay: TravelItemDto): TravelFrameTone? {
    val end = stay.endDate
    return when {
        date == stay.startDate -> TravelFrameTone.IN
        end == null -> null
        date == end -> TravelFrameTone.OUT
        date > stay.startDate && date < end -> TravelFrameTone.STAY
        else -> null
    }
}

/**
 * Nights booked, which is one fewer than the days the booking touches.
 *
 * **Zero is a real answer**: a booking that ends the day it starts is a day-use room, and calling
 * that "night 1 of 1" would describe a night nobody spends there. An absent `end_date` is the other
 * way round — it says nothing about when you leave, so one night is the least it can mean.
 */
private fun nightCount(stay: TravelItemDto): Int {
    val end = stay.endDate ?: return 1
    return daysBetween(stay.startDate, end).toInt().coerceAtLeast(0)
}

private fun checkInCell(stay: TravelItemDto): TravelFrameCell {
    // **A check-in is night 1**, so it carries the count like any other night — the design puts
    // only the time here and leaves the count to hand-written prose, which loses it entirely on a
    // booking with no times. Expanded says both; the 29 dp row has width for one, and prefers the
    // time because that is what you need at a desk, falling back to the count when there is none.
    // Null on a day-use booking, which has no night to be the first of.
    val nights = nightCount(stay).takeIf { it > 0 }?.let { "night 1 of $it" }
    return TravelFrameCell(
        tone = TravelFrameTone.IN,
        label = LABEL_IN,
        meta = stay.startTime,
        progress = nights,
        collapsedMeta = stay.startTime ?: nights,
        name = stay.title,
        shortName = stay.title,
        note = stayNote(stay),
        mapsUrl = stay.place?.mapsUrl,
        lat = stay.place?.lat,
        lng = stay.place?.lng,
    )
}

private fun checkOutCell(stay: TravelItemDto) = TravelFrameCell(
    tone = TravelFrameTone.OUT,
    label = LABEL_OUT,
    meta = stay.endTime,
    // No progress line: a checkout is not a night, so there is no count that would be true.
    progress = null,
    collapsedMeta = stay.endTime,
    name = stay.title,
    shortName = stay.title,
    note = stayNote(stay),
    mapsUrl = stay.place?.mapsUrl,
    lat = stay.place?.lat,
    lng = stay.place?.lng,
)

private fun stayCell(stay: TravelItemDto, date: String): TravelFrameCell {
    val total = nightCount(stay)
    val night = daysBetween(stay.startDate, date).toInt() + 1
    val isLast = night == total
    val nights = "night $night of $total"
    return TravelFrameCell(
        tone = TravelFrameTone.STAY,
        label = if (isLast) LABEL_LAST_NIGHT else LABEL_TONIGHT,
        // A night has no clock time of its own — it is the whole night.
        meta = null,
        // The last night previews the checkout it runs into, **in words**: `out 11:00` beside the
        // label read as a time belonging to tonight, when it belongs to tomorrow morning. On its
        // own line there is room to simply say so.
        progress = if (isLast && stay.endTime != null) {
            "$nights${META_SEPARATOR}checkout tomorrow at ${stay.endTime}"
        } else {
            nights
        },
        collapsedMeta = if (isLast) "last night" else nights,
        name = stay.title,
        shortName = stay.title,
        note = stayNote(stay),
        mapsUrl = stay.place?.mapsUrl,
        lat = stay.place?.lat,
        lng = stay.place?.lng,
    )
}

/**
 * A day with no bed. The name is a **trip-wide** count rather than a statement about this day: one
 * unbooked night is rarely the whole story, and the number is what tells you whether this is an
 * oversight or a stretch of the trip nobody has booked yet.
 *
 * **It reads complete with no button** — the design puts `Find stays` here and that does not ship
 * (`P25.15`), so the label and the count have to be the entire statement, and they are.
 */
private fun cliffCell(
    label: String,
    meta: String,
    shortName: String,
    days: List<TravelDayDto>,
    lodging: List<TravelItemDto>,
): TravelFrameCell {
    val unbooked = unbookedNightCount(days, lodging)
    return TravelFrameCell(
        tone = TravelFrameTone.CLIFF,
        label = label,
        meta = meta,
        progress = null,
        // Nothing in the 29 dp row: the name already says it, and a cliff has no figure worth
        // repeating in the column the other tones use for a time.
        collapsedMeta = null,
        name = when (unbooked) {
            0, 1 -> "1 night still unbooked"
            else -> "$unbooked nights still unbooked"
        },
        shortName = shortName,
        note = null,
    )
}

private fun eventCell(item: TravelItemDto, date: String): TravelFrameCell {
    val end = item.endDate
    val total = if (end == null) 1 else daysBetween(item.startDate, end).toInt() + 1
    val position = daysBetween(item.startDate, date).toInt() + 1
    // **The count says where you are in a span, so a span of one has nothing to say.** `day 1 of 1`
    // is arithmetically true and useless — `ALL DAY` already carries a single-day event — so a total
    // below two draws no count at all. That covers both the legitimate case (an untimed item with no
    // `end_date`) and the contradictory one (a `continuation` whose dates are equal, which the agent
    // cannot produce: the role needs a day strictly between the first and the last).
    //
    // The `position in 1..total` half is a **guard, not a design case**: by construction an item is
    // only placed on days it touches, so the only way past it is a payload disagreeing with itself,
    // and a count is the one thing on this row nobody can check by eye. Wrong is worse than absent.
    val span = "day $position of $total".takeIf { total >= 2 && position in 1..total }
    return TravelFrameCell(
        tone = TravelFrameTone.EVENT,
        label = LABEL_ALL_DAY,
        // Same rule as a stay: the label row is for clock times, and an all-day event has none.
        meta = null,
        progress = span,
        collapsedMeta = span,
        name = item.title,
        shortName = item.title,
        note = stayNote(item),
        category = item.place?.category,
        mapsUrl = item.place?.mapsUrl,
        lat = item.place?.lat,
        lng = item.place?.lng,
    )
}

/**
 * The note slip's text: the address and whatever else was written down, joined.
 *
 * The address lives here rather than on a line of its own, which is what freed the `meta` column for
 * the night count — and it is why `confirmation_code` never enters the DTO: nothing draws it.
 */
private fun stayNote(item: TravelItemDto): String? {
    val parts = listOfNotNull(item.place?.address, item.notes)
    return if (parts.isEmpty()) null else parts.joinToString(" · ")
}

/**
 * Whether this day is a night you need a bed for. **The trip's last day is not** — you check out and
 * leave, so having no bed then is correct rather than a gap, and a cliff row there would invent a
 * problem.
 */
private fun isNight(day: TravelDayDto, days: List<TravelDayDto>): Boolean =
    days.isNotEmpty() && day.date != days.last().date

/** How many of the trip's nights no booking covers — what a cliff row reports. */
fun unbookedNightCount(days: List<TravelDayDto>, lodging: List<TravelItemDto>): Int =
    days.dropLast(1).count { night ->
        lodging.none { stay ->
            when (stayRoleOn(night.date, stay)) {
                TravelFrameTone.IN, TravelFrameTone.STAY -> true
                else -> false
            }
        }
    }

private fun daysBetween(from: String, to: String): Long =
    ChronoUnit.DAYS.between(LocalDate.parse(from), LocalDate.parse(to))
