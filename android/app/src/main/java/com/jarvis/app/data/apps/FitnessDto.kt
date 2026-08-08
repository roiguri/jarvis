package com.jarvis.app.data.apps

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What the fitness app answers with. **These shapes belong to the agent, not the hub** — see
 * [MemoryEntryDto]'s own note; the same relay carries all three apps.
 *
 * **Five entries rather than travel's one `tile`, and the split is the agent's reasoning:**
 * travel's payload is bounded by construction (one trip, a couple of weeks) where history here
 * is unbounded and needs paging, and exercise search is a query rather than a fixed screen. So
 * `dashboard` opens the screen, `history` pages, and `exercises`/`exercise_log` are a browse
 * step and a fetch step — the same split memory makes between `list` and `read`.
 *
 * **Every timestamp is `YYYY-MM-DD HH:MM:SS`, naive, in Asia/Jerusalem.** No offset is carried
 * and there is no `today` field, so [com.jarvis.app.ui.apps.fitness.fitnessNow] supplies the
 * clock — see its note for why that zone is fixed rather than the device's.
 */
@Serializable
data class FitnessDashboardDto(
    val plans: List<FitnessPlanDto> = emptyList(),
    val upcoming: List<FitnessUpcomingDto> = emptyList(),
    /**
     * **Every completed workout in the last 52 weeks, full stop** — no filter by plan and none by
     * plan status. This is what the grid and its total are drawn from.
     *
     * A plan's own counts could never answer this: a session on a plan since stopped, or one never
     * attached to a plan at all, belongs to no active plan's series and so was **structurally
     * uncountable** rather than merely undercounted. Summing the per-plan arrays here — which the
     * client used to do — reproduced exactly that hole.
     */
    @SerialName("total_year") val totalYear: Int = 0,
    val marks: List<FitnessMarkDto> = emptyList(),
)

/**
 * One `active` plan. Paused and completed plans are absent — they are not being worked toward,
 * though their past sessions still appear in history.
 *
 * **[weeklyTargetCount] and [streakWeeks] are null together.** A plan that sets no weekly target
 * has nothing to divide by and nothing to hold a streak against, so the agent reports null
 * rather than a fabricated zero, and the row draws its marks alone.
 *
 * [streakWeeks] is **uncapped and independent of [marks]** — the 52-week window is a display
 * choice, and a streak held for two years reports 104 against a strip that only shows the last
 * 52 of them.
 */
@Serializable
data class FitnessPlanDto(
    @SerialName("plan_id") val planId: Int,
    val name: String = "",
    // `tracking_mode` (`flexible_quota` | `strict_sequential`) is in the payload and is
    // deliberately absent here: nothing on this screen branches on it, and the case it would
    // distinguish — a plan that counts ordered sessions rather than a weekly quota — is already
    // told by `weekly_target_count` being null. A field nothing reads is not carried.
    @SerialName("weekly_target_count") val weeklyTargetCount: Int? = null,
    @SerialName("this_week_done") val thisWeekDone: Int = 0,
    @SerialName("streak_weeks") val streakWeeks: Int? = null,
    // The payload also carries this plan's own `total_year` and `marks`, and both are deliberately
    // absent: the grid and its total are the dashboard's plan-independent series, so nothing reads
    // the per-plan copies. What a plan is still needed for is the streak and the quota above.
)

/** One week of one plan. [weekStart] is the Sunday the agent's week boundary starts on. */
@Serializable
data class FitnessMarkDto(
    @SerialName("week_start") val weekStart: String = "",
    val count: Int = 0,
)

/**
 * A booked class. **`status` is not carried and neither are attending friends** — every row here
 * is `scheduled` by construction, and the friend matching the design mock draws is never
 * persisted agent-side, so there is nothing to render it from.
 *
 * [sessionType] is always `crossfit` today and the field is still read rather than assumed: a
 * planned *run* cannot reach this list, because the tool that logs one hardcodes `completed`.
 *
 * [description] is the posted WOD and is **null until Arbox posts it**, which is a state of its
 * own rather than an empty card.
 */
@Serializable
data class FitnessUpcomingDto(
    @SerialName("workout_id") val workoutId: Int,
    @SerialName("scheduled_time") val scheduledTime: String = "",
    @SerialName("session_type") val sessionType: String = "",
    val description: String? = null,
    val source: String? = null,
)

/** One page of history, newest first. [nextBefore] is null on the last page. */
@Serializable
data class FitnessHistoryDto(
    val sessions: List<FitnessSessionDto> = emptyList(),
    @SerialName("next_before") val nextBefore: String? = null,
)

/**
 * One logged session. **[summary] is the single string to render** — the agent already resolved
 * it (a crossfit result, else its notes, else the posted WOD; a composed duration/distance/pace
 * for a run), so re-splitting it into a score and a caption would be the client re-deriving what
 * it was handed. There is deliberately **no title**.
 *
 * [planId] is nullable: a class fetched while no plan was active belongs to none.
 */
@Serializable
data class FitnessSessionDto(
    @SerialName("workout_id") val workoutId: Int,
    @SerialName("plan_id") val planId: Int? = null,
    @SerialName("scheduled_time") val scheduledTime: String = "",
    @SerialName("session_type") val sessionType: String = "",
    val status: String = "",
    val summary: String = "",
) {
    companion object {
        const val TYPE_RUNNING = "running"
        const val STATUS_MISSED = "missed"
        const val STATUS_COMPLETED = "completed"
    }
}

/** The browse step: every exercise ever logged, most recently used first. */
@Serializable
data class FitnessExercisesDto(
    val exercises: List<FitnessExerciseDto> = emptyList(),
)

/**
 * One exercise in the browse list. Names are grouped case-insensitively agent-side and the
 * most recent spelling is the one reported, so `exerciseName` round-trips as the exact,
 * case-insensitive key `exercise_log` expects — it is never hand-typed here.
 */
@Serializable
data class FitnessExerciseDto(
    @SerialName("exercise_name") val exerciseName: String = "",
    @SerialName("last_logged_at") val lastLoggedAt: String = "",
    @SerialName("log_count") val logCount: Int = 0,
)

/** The fetch step: one exercise's whole logged history, newest first. */
@Serializable
data class FitnessExerciseLogDto(
    @SerialName("exercise_name") val exerciseName: String = "",
    val entries: List<FitnessLogEntryDto> = emptyList(),
)

/**
 * One logged set. **Every field is independently nullable** — a set logged without a weight, or
 * without reps, is legal and real.
 *
 * **There is no PB flag**, deliberately: the agent computes none, so a personal best is derived
 * here from the heaviest [weight] in the list, which is the only definition available and is
 * honest only within one exercise's own history.
 */
@Serializable
data class FitnessLogEntryDto(
    val weight: Double? = null,
    val sets: Int? = null,
    val reps: Int? = null,
    val notes: String? = null,
    @SerialName("logged_at") val loggedAt: String = "",
)

/**
 * One session in full, as `session` answers it.
 *
 * **There is one shape, not two.** A class that has not happened yet returns exactly this with
 * [notes] and [wodResult] null, [exerciseLogs] empty and [cardio] null — which is how the client
 * tells *nothing logged yet* from *logged, nothing recorded*, and why there is no upcoming
 * variant to branch on.
 *
 * [description] is the posted WOD; [wodResult] is what was achieved against it.
 */
@Serializable
data class FitnessSessionDetailDto(
    @SerialName("workout_id") val workoutId: Int,
    @SerialName("plan_id") val planId: Int? = null,
    @SerialName("scheduled_time") val scheduledTime: String = "",
    @SerialName("session_type") val sessionType: String = "",
    val status: String = "",
    val description: String? = null,
    val notes: String? = null,
    @SerialName("wod_result") val wodResult: String? = null,
    @SerialName("exercise_logs") val exerciseLogs: List<FitnessExerciseSetDto> = emptyList(),
    val cardio: FitnessCardioDto? = null,
)

/**
 * One logged set inside a session. Carries [exerciseName] where [FitnessLogEntryDto] does not —
 * there the exercise is the card it sits under, here several exercises share one session.
 */
@Serializable
data class FitnessExerciseSetDto(
    @SerialName("exercise_name") val exerciseName: String = "",
    val weight: Double? = null,
    val sets: Int? = null,
    val reps: Int? = null,
    val notes: String? = null,
    // `logged_at` is in the payload and deliberately absent: every set here belongs to the one
    // session the sheet is already headed with a date and time, so a per-set timestamp adds a
    // number the reader cannot act on. A field nothing reads is not carried.
)

/**
 * A run's numbers. Only [durationMin] is required agent-side; every other measurement is
 * independently nullable, and a session logged from memory rather than a watch has just the one.
 *
 * [painLevel] is 0–3, checked agent-side. [prehabDone] is SQLite's integer boolean.
 */
@Serializable
data class FitnessCardioDto(
    @SerialName("duration_min") val durationMin: Double? = null,
    @SerialName("distance_km") val distanceKm: Double? = null,
    @SerialName("avg_pace_sec") val avgPaceSec: Int? = null,
    @SerialName("avg_hr") val avgHr: Int? = null,
    @SerialName("pain_level") val painLevel: Int? = null,
    @SerialName("prehab_done") val prehabDone: Int? = null,
    @SerialName("prehab_notes") val prehabNotes: String? = null,
    val notes: String? = null,
)
