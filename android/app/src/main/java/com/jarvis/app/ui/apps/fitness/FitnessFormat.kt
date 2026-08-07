package com.jarvis.app.ui.apps.fitness

import com.jarvis.app.data.apps.FitnessLogEntryDto
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * **The zone every fitness timestamp is in, and it is fixed rather than the device's.**
 *
 * The payload carries naive `YYYY-MM-DD HH:MM:SS` strings with no offset and — unlike travel —
 * no `today` field to compare them against, so the client has to supply a clock. Reading the
 * phone's own zone would be wrong exactly when it matters: the agent selects "upcoming" as
 * `scheduled_time >= now` in Asia/Jerusalem, so a phone abroad would disagree with the list it
 * was sent about which classes are still ahead, and would name the wrong day for each.
 *
 * The classes are in Tel Aviv whoever is reading about them. That is what makes this a constant
 * rather than a setting.
 */
val FITNESS_ZONE: ZoneId = ZoneId.of("Asia/Jerusalem")

private val WIRE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ENGLISH)
private val TIME_ONLY = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
private val WEEKDAY = DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH)
private val DAY_MONTH = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val MONTH_INITIAL = DateTimeFormatter.ofPattern("MMMMM", Locale.ENGLISH)
private val MONTH_YEAR = DateTimeFormatter.ofPattern("MMM ''yy", Locale.ENGLISH)
private val MONTH_TIP = DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH)

/** Now, in the zone the payload's timestamps are written in. */
fun fitnessNow(): LocalDateTime = LocalDateTime.now(FITNESS_ZONE)

/** A wire timestamp, or null. Nothing here guesses at a value it could not parse. */
fun parseFitnessTime(value: String?): LocalDateTime? = try {
    value?.let { LocalDateTime.parse(it, WIRE) }
} catch (e: DateTimeParseException) {
    null
}

private fun parseFitnessDate(value: String?): LocalDate? = try {
    value?.let(LocalDate::parse)
} catch (e: DateTimeParseException) {
    null
}

/**
 * A booked class's "when" — `Today · 19:00`, `Tomorrow · 06:30`, `Fri · 07:00`, `20 Aug · 07:00`.
 *
 * Past six days a weekday name starts pointing at two different dates, so it gives way to the
 * date. Anything unparseable returns empty and the row simply carries no time.
 */
fun upcomingWhenText(scheduledTime: String?, now: LocalDateTime = fitnessNow()): String {
    val at = parseFitnessTime(scheduledTime) ?: return ""
    val time = at.format(TIME_ONLY)
    return when (ChronoUnit.DAYS.between(now.toLocalDate(), at.toLocalDate())) {
        0L -> "Today · $time"
        1L -> "Tomorrow · $time"
        in 2L..6L -> "${at.format(WEEKDAY)} · $time"
        else -> "${at.format(DAY_MONTH)} · $time"
    }
}

/** A logged session's date, as its row labels it: `5 Aug`. */
fun shortDateText(timestamp: String?): String =
    parseFitnessTime(timestamp)?.format(DAY_MONTH) ?: ""

/** The month a week belongs to, for the grid's axis: `AUG '25`. */
fun monthYearLabel(weekStart: String?): String =
    parseFitnessDate(weekStart)?.format(MONTH_YEAR)?.uppercase(Locale.ENGLISH) ?: ""

/** A single letter under a month column — `J`, `F`, `M` — the widest an axis this dense fits. */
fun monthInitial(weekStart: String?): String =
    parseFitnessDate(weekStart)?.format(MONTH_INITIAL) ?: ""

private fun monthName(weekStart: String?): String =
    parseFitnessDate(weekStart)?.format(MONTH_TIP) ?: ""

/**
 * The weight on one set — `32.5 kg`, `100 kg`. A whole number loses its `.0`, because `100.0 kg`
 * reads as a precision the scale did not have.
 */
fun loadText(weight: Double?): String {
    if (weight == null) return ""
    return "${trimNumber(weight)} kg"
}

/** The same, for a log entry. */
fun loadText(entry: FitnessLogEntryDto): String = loadText(entry.weight)

/**
 * The shape of one set — `3 × 3`, or whichever half was logged. Both are independently
 * nullable, and a set logged with neither says nothing rather than `0 × 0`.
 */
fun setsRepsText(sets: Int?, reps: Int?): String {
    return when {
        sets != null && reps != null -> "$sets × $reps"
        sets != null -> if (sets == 1) "1 set" else "$sets sets"
        reps != null -> if (reps == 1) "1 rep" else "$reps reps"
        else -> ""
    }
}

/** The same, for a log entry. */
fun setsRepsText(entry: FitnessLogEntryDto): String = setsRepsText(entry.sets, entry.reps)

/**
 * The heaviest weight in one exercise's history, or null if nothing in it carries a weight.
 *
 * **This is the whole definition of a personal best on this screen**, and it is the client's own
 * — the agent computes none. It is honest only within a single exercise's list, which is the
 * only place it is ever drawn. Ties all count: two sessions at the same best weight are both the
 * best, and picking one would be inventing a tiebreak.
 */
fun personalBest(entries: List<FitnessLogEntryDto>): Double? =
    entries.mapNotNull { it.weight }.maxOrNull()

/** `1 entry` · `4 entries`. */
fun entryCountLabel(count: Int): String = if (count == 1) "1 entry" else "$count entries"

/** `1 session` · `3 sessions`. */
fun sessionCountLabel(count: Int): String = if (count == 1) "1 session" else "$count sessions"

/** A grid square's accessibility label — the only place a week's count is stated in words. */
fun markDescription(weekStart: String, count: Int): String {
    val month = monthName(weekStart)
    val where = if (month.isNotEmpty()) "Week of $weekStart" else "Week"
    val what = when (count) {
        0 -> "nothing logged"
        1 -> "1 session"
        else -> "$count sessions"
    }
    return "$where — $what"
}

/**
 * A running pace, `6:16 /km`, from the seconds-per-kilometre the payload carries.
 *
 * Seconds are zero-padded because `6:6` is not a time. Anything at or below zero returns empty:
 * a pace of nought is not a fast run, it is a missing value that arrived as a number.
 */
fun paceText(avgPaceSec: Int?): String {
    val seconds = avgPaceSec ?: return ""
    if (seconds <= 0) return ""
    return "%d:%02d /km".format(seconds / 60, seconds % 60)
}

/** A distance or duration, without the decimal point a whole number does not need. */
fun trimNumber(value: Double): String =
    if (value == value.toLong().toDouble()) "${value.toLong()}" else "$value"

/** The four labels the pain scale has, matching the 0–3 the agent checks. */
fun painText(level: Int?): String = when (level) {
    0 -> "No pain"
    1 -> "Pain 1 / 3 — mild"
    2 -> "Pain 2 / 3 — noticeable"
    3 -> "Pain 3 / 3 — sharp"
    // The range is enforced agent-side; a value outside it has no honest label to take.
    else -> ""
}

/** A session's heading: `28 Jul · 20:00`. */
fun sessionHeading(scheduledTime: String?): String {
    val at = parseFitnessTime(scheduledTime) ?: return "Session"
    return "${at.format(DAY_MONTH)} · ${at.format(TIME_ONLY)}"
}

/** A session's sub-heading: `CrossFit · Completed`, or whichever halves exist. */
fun sessionSubheading(sessionType: String, status: String): String =
    listOf(sessionType, status)
        .filter { it.isNotBlank() }
        .joinToString(" · ") { it.replaceFirstChar(Char::uppercase) }

/**
 * How long ago something was logged — `today`, `yesterday`, `3 weeks ago`, `last March`.
 *
 * The browse list is sorted newest-used-first agent-side, and without this the ordering reads as
 * arbitrary. Coarse on purpose: the question it answers is "am I still doing this", which a
 * precise date makes harder rather than easier to see.
 */
fun lastLoggedText(timestamp: String?, now: LocalDateTime = fitnessNow()): String {
    val at = parseFitnessTime(timestamp) ?: return ""
    val days = ChronoUnit.DAYS.between(at.toLocalDate(), now.toLocalDate())
    return when {
        // A future timestamp is a clock disagreement, not a fact about training; naming a
        // negative age would be worse than saying nothing.
        days < 0L -> ""
        days == 0L -> "today"
        days == 1L -> "yesterday"
        days < 7L -> "$days days ago"
        days < 14L -> "last week"
        days < 60L -> "${days / 7} weeks ago"
        days < 365L -> "last ${at.format(MONTH_TIP)}"
        else -> "over a year ago"
    }
}

/** `Arbox` · `Logged manually` — where a session came from. */
fun sourceText(source: String?): String = when (source) {
    null, "" -> ""
    "arbox" -> "Arbox"
    "manual" -> "Logged manually"
    // An unrecognised source is still a fact; showing it verbatim beats hiding it.
    else -> source.replaceFirstChar(Char::uppercase)
}
