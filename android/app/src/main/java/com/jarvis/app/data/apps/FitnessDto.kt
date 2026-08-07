package com.jarvis.app.data.apps

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What the fitness app answers `tile` with. **These shapes belong to the agent, not the
 * hub** — see [MemoryEntryDto]'s own note; the same relay carries all three apps.
 *
 * **Every displayed value is the payload's.** Where the design mock builds one itself — its
 * friends line is joined client-side out of a fixture table — the mock is describing its
 * fixture, and the field is carried here instead. What stays on this side is grammar and
 * layout: joining names into a sentence, chunking [FitnessPlanDto.weeks] into months.
 *
 * **`today` is the agent's own date**, the same device-clock avoidance [TravelTripDto]
 * makes: "Today · 18:00" is decided against this, never against the phone.
 */
@Serializable
data class FitnessTileDto(
    val today: String? = null,
    val plans: List<FitnessPlanDto> = emptyList(),
    /** The ISO date of the first week in every plan's [FitnessPlanDto.weeks]. */
    @SerialName("weeks_start") val weeksStart: String? = null,
    val upcoming: List<FitnessSessionDto> = emptyList(),
    val history: List<FitnessSessionDto> = emptyList(),
    val lifts: List<FitnessLiftDto> = emptyList(),
)

/**
 * One training plan and how it is going. [done] and [target] are this week's; [streak] is in
 * days, and both are the agent's arithmetic rather than something derived from [weeks] here —
 * a streak counts days the client is not sent.
 *
 * [weeks] is one session count per week, **oldest first**, over the year ending now. Its
 * length is the payload's business; the grid draws what arrives and pads the rest.
 */
@Serializable
data class FitnessPlanDto(
    val name: String,
    /** The grid is narrow and [name] does not fit it. The agent owns both spellings. */
    val short: String,
    val target: Int = 0,
    val done: Int = 0,
    val streak: Int = 0,
    val weeks: List<Int> = emptyList(),
)

/**
 * One session, upcoming or logged. **The two directions share a shape because they are the
 * same thing at different times** — a booked class becomes a history row once it happens —
 * and splitting them would duplicate `id`, `title` and `sessionType` to no benefit.
 *
 * Which fields are populated does differ by direction: [startsAt] and [wod] are an upcoming
 * session's, [summary] and [status] a logged one's. Nullability is what says so.
 *
 * [status] is a closed set agent-side — `registered`/`cancelled` ahead, `completed`/`missed`
 * behind. An unrecognised value draws no status rather than a guess.
 */
@Serializable
data class FitnessSessionDto(
    val id: String,
    @SerialName("session_type") val sessionType: String = "",
    val title: String = "",
    /** ISO 8601 with offset, for an upcoming session. */
    @SerialName("starts_at") val startsAt: String? = null,
    /** ISO date, for a logged one. */
    val date: String? = null,
    val status: String? = null,
    val summary: String? = null,
    /** Who else is booked in. Names only — the sentence is built where it is drawn. */
    val friends: List<String> = emptyList(),
) {
    companion object {
        const val TYPE_RUNNING = "running"
        const val STATUS_REGISTERED = "registered"
        const val STATUS_CANCELLED = "cancelled"
        const val STATUS_MISSED = "missed"
        const val STATUS_COMPLETED = "completed"
    }
}

/**
 * One exercise's logged history. [entries] arrive newest first and are drawn in that order —
 * ordering is the agent's, since it is the one holding every set ever logged.
 */
@Serializable
data class FitnessLiftDto(
    val name: String,
    val entries: List<FitnessLiftEntryDto> = emptyList(),
)

/**
 * One logged set. [load] and [reps] are **preformatted strings, deliberately** — they carry
 * units and shapes this side has no vocabulary for (`130 kg`, `3 × 5`, `8 + 4`), and parsing
 * them into numbers to reprint them identically would be inventing a schema to throw away.
 */
@Serializable
data class FitnessLiftEntryDto(
    val date: String,
    val load: String = "",
    val reps: String = "",
    val note: String? = null,
    val pr: Boolean = false,
)
