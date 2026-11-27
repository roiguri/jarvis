package com.jarvis.app.data.apps

import com.jarvis.app.data.model.protocolJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * **Real responses, copied from the agent's own handoff — not sketches.**
 *
 * Held as raw JSON rather than built with the DTO constructors, because the failure this exists
 * for is a wire name that does not match its field (`weekly_target_count` against
 * `weeklyTargetCount`), and a test that constructs the object never sees the wire name at all.
 * It is the only check on this side that would catch a contract drift before staging.
 */
private const val DASHBOARD_JSON = """
{
  "plans": [
    {
      "plan_id": 1, "name": "Weekly CrossFit", "tracking_mode": "flexible_quota",
      "weekly_target_count": 2, "this_week_done": 0, "streak_weeks": 0, "total_year": 13,
      "marks": [
        { "week_start": "2025-08-10", "count": 0 },
        { "week_start": "2026-07-26", "count": 1 },
        { "week_start": "2026-08-02", "count": 0 }
      ]
    }
  ],
  "upcoming": [
    { "workout_id": 1606, "scheduled_time": "2026-08-06 19:00:00", "session_type": "crossfit",
      "description": "[WOD NEVE TZEDEK] every 1:30 x 8 sets", "source": "arbox" }
  ],
  "total_year": 40,
  "marks": [
    { "week_start": "2025-08-10", "count": 2 },
    { "week_start": "2026-07-26", "count": 1 },
    { "week_start": "2026-08-02", "count": 0 }
  ]
}
"""

private const val HISTORY_JSON = """
{
  "sessions": [
    { "workout_id": 1560, "plan_id": 3, "scheduled_time": "2026-07-29 00:00:00",
      "session_type": "running", "status": "completed", "summary": "40 min" },
    { "workout_id": 1511, "plan_id": 1, "scheduled_time": "2026-07-28 20:00:00",
      "session_type": "crossfit", "status": "completed",
      "summary": "3 Wall Walks per round (Single Unders)" }
  ],
  "next_before": "2026-05-11 20:00:00"
}
"""

private const val EXERCISES_JSON = """
{"exercises": [
  { "exercise_name": "Bench Press", "last_logged_at": "2026-08-06 17:04:28", "log_count": 2 },
  { "exercise_name": "Power Clean", "last_logged_at": "2026-07-14 06:05:27", "log_count": 4 }
]}
"""

private const val EXERCISE_LOG_JSON = """
{ "exercise_name": "Power Clean", "entries": [
  { "weight": 37.5, "sets": 5, "reps": 2, "notes": "1.1 complex, building to 9 RPE.",
    "logged_at": "2026-07-14 06:05:27" },
  { "weight": 37.5, "sets": 5, "reps": 2, "notes": null, "logged_at": "2026-07-14 06:05:12" }
] }
"""

class FitnessDashboardDtoTest {

    private val dashboard: FitnessDashboardDto =
        protocolJson.decodeFromString(FitnessDashboardDto.serializer(), DASHBOARD_JSON)

    @Test
    fun `every snake_case plan field this build reads reaches its camelCase name`() {
        // `tracking_mode` is in the JSON above and deliberately not a field — nothing branches
        // on it, and the case it would distinguish is already told by a null target.
        val plan = dashboard.plans.single()

        assertEquals(1, plan.planId)
        assertEquals("Weekly CrossFit", plan.name)
        assertEquals(2, plan.weeklyTargetCount)
        assertEquals(0, plan.thisWeekDone)
        assertEquals(0, plan.streakWeeks)
    }

    @Test
    fun `the year is the dashboard's own, and it exceeds what the plans account for`() {
        // The whole point of the top-level series: 40 completed workouts against a plan that
        // accounts for 13. The difference is sessions on stopped plans and on no plan at all —
        // which appear in no plan's array, so summing the plans could never have found them.
        assertEquals(40, dashboard.totalYear)
        assertEquals(3, dashboard.marks.size)
        assertEquals("2025-08-10", dashboard.marks.first().weekStart)
        assertEquals(2, dashboard.marks.first().count)
    }

    @Test
    fun `a dashboard with no year series still parses`() {
        // Older agents predate the field; ignoreUnknownKeys cuts one way only, so the default
        // has to be a usable empty rather than a crash.
        val old: FitnessDashboardDto = protocolJson.decodeFromString(
            FitnessDashboardDto.serializer(),
            """{"plans": [], "upcoming": []}""",
        )

        assertEquals(0, old.totalYear)
        assertTrue(old.marks.isEmpty())
    }

    @Test
    fun `an upcoming row carries no status and no friends, because the payload has neither`() {
        val row = dashboard.upcoming.single()

        assertEquals(1606, row.workoutId)
        assertEquals("2026-08-06 19:00:00", row.scheduledTime)
        assertEquals("crossfit", row.sessionType)
        assertEquals("arbox", row.source)
    }

    @Test
    fun `an empty upcoming list is the real state after the day's class, not an error`() {
        val quiet: FitnessDashboardDto = protocolJson.decodeFromString(
            FitnessDashboardDto.serializer(),
            """{"plans": [], "upcoming": []}""",
        )

        assertTrue(quiet.plans.isEmpty())
        assertTrue(quiet.upcoming.isEmpty())
    }

    @Test
    fun `a plan with no weekly target reports null for it and for the streak`() {
        val untargeted: FitnessDashboardDto = protocolJson.decodeFromString(
            FitnessDashboardDto.serializer(),
            """{"plans":[{"plan_id":3,"name":"Running","tracking_mode":"strict_sequential",
               "weekly_target_count":null,"this_week_done":1,"streak_weeks":null,
               "total_year":4,"marks":[]}]}""",
        )
        val plan = untargeted.plans.single()

        assertNull(plan.weeklyTargetCount)
        assertNull(plan.streakWeeks)
    }

    @Test
    fun `a WOD not yet posted arrives as null rather than an empty string`() {
        val unposted: FitnessDashboardDto = protocolJson.decodeFromString(
            FitnessDashboardDto.serializer(),
            """{"upcoming":[{"workout_id":9,"scheduled_time":"2026-08-08 19:00:00",
               "session_type":"crossfit","description":null,"source":"arbox"}]}""",
        )

        assertNull(unposted.upcoming.single().description)
    }
}

class FitnessHistoryDtoTest {

    private val page: FitnessHistoryDto =
        protocolJson.decodeFromString(FitnessHistoryDto.serializer(), HISTORY_JSON)

    @Test
    fun `a session is a summary and no title`() {
        val running = page.sessions.first()

        assertEquals(1560, running.workoutId)
        assertEquals("running", running.sessionType)
        assertEquals("completed", running.status)
        assertEquals("40 min", running.summary)
    }

    @Test
    fun `the cursor is what says another page exists`() {
        assertEquals("2026-05-11 20:00:00", page.nextBefore)
    }

    @Test
    fun `the last page carries a null cursor`() {
        val last: FitnessHistoryDto = protocolJson.decodeFromString(
            FitnessHistoryDto.serializer(),
            """{"sessions": [], "next_before": null}""",
        )

        assertNull(last.nextBefore)
    }

    @Test
    fun `plan_id is nullable, for a class logged while no plan was active`() {
        val orphan: FitnessHistoryDto = protocolJson.decodeFromString(
            FitnessHistoryDto.serializer(),
            """{"sessions":[{"workout_id":1,"plan_id":null,"scheduled_time":"2026-01-01 08:00:00",
               "session_type":"crossfit","status":"missed","summary":"x"}]}""",
        )

        assertNull(orphan.sessions.single().planId)
    }
}

class FitnessExerciseDtoTest {

    @Test
    fun `the browse list carries a name, a last-used time and a count`() {
        val list: FitnessExercisesDto =
            protocolJson.decodeFromString(FitnessExercisesDto.serializer(), EXERCISES_JSON)

        assertEquals(2, list.exercises.size)
        assertEquals("Bench Press", list.exercises.first().exerciseName)
        assertEquals("2026-08-06 17:04:28", list.exercises.first().lastLoggedAt)
        assertEquals(4, list.exercises[1].logCount)
    }

    @Test
    fun `a log entry is numbers, not preformatted text, and carries no PB flag`() {
        val log: FitnessExerciseLogDto =
            protocolJson.decodeFromString(FitnessExerciseLogDto.serializer(), EXERCISE_LOG_JSON)
        val first = log.entries.first()

        assertEquals("Power Clean", log.exerciseName)
        assertEquals(37.5, first.weight)
        assertEquals(5, first.sets)
        assertEquals(2, first.reps)
        assertEquals("2026-07-14 06:05:27", first.loggedAt)
        assertNull(log.entries.last().notes)
    }

    @Test
    fun `every measurement is independently nullable`() {
        val sparse: FitnessExerciseLogDto = protocolJson.decodeFromString(
            FitnessExerciseLogDto.serializer(),
            """{"exercise_name":"Plank","entries":[
               {"weight":null,"sets":3,"reps":null,"notes":null,"logged_at":"2026-07-01 07:00:00"}]}""",
        )
        val entry = sparse.entries.single()

        assertNull(entry.weight)
        assertEquals(3, entry.sets)
        assertNull(entry.reps)
    }
}

class FitnessWireToleranceTest {

    @Test
    fun `a field this build does not read does not break the parse`() {
        // The payload is the agent's and will grow fields ahead of the client reading them;
        // `ignoreUnknownKeys` is what makes that cost no coordinated release.
        val widened = """{"plans":[],"upcoming":[],"something_new":{"a":1}}"""

        val parsed: FitnessDashboardDto =
            protocolJson.decodeFromString(FitnessDashboardDto.serializer(), widened)

        assertTrue(parsed.plans.isEmpty())
    }
}

/** The two real `session` shapes from the agent's handoff, plus the not-yet-happened one. */
class FitnessSessionDetailDtoTest {

    @Test
    fun `a crossfit session carries its lifts and no cardio`() {
        val detail: FitnessSessionDetailDto = protocolJson.decodeFromString(
            FitnessSessionDetailDto.serializer(),
            """{
              "workout_id": 1511, "plan_id": 1, "scheduled_time": "2026-07-28 20:00:00",
              "session_type": "crossfit", "status": "completed",
              "description": "[WOD NEVE TZEDEK] every 2:00 x 5 sets",
              "notes": "Consistent 3 wall walks per round.",
              "wod_result": "3 Wall Walks per round (Single Unders)",
              "exercise_logs": [
                { "exercise_name": "Push Press", "weight": 32.5, "sets": 3, "reps": 3,
                  "notes": "Built to 32.5kg.", "logged_at": "2026-07-28 18:00:34" }
              ],
              "cardio": null
            }""",
        )

        assertEquals("3 Wall Walks per round (Single Unders)", detail.wodResult)
        assertEquals("Push Press", detail.exerciseLogs.single().exerciseName)
        assertEquals(32.5, detail.exerciseLogs.single().weight)
        assertNull(detail.cardio)
    }

    @Test
    fun `a running session carries cardio and no lifts`() {
        val detail: FitnessSessionDetailDto = protocolJson.decodeFromString(
            FitnessSessionDetailDto.serializer(),
            """{
              "workout_id": 1502, "plan_id": 3, "scheduled_time": "2026-07-22 06:30:00",
              "session_type": "running", "status": "completed",
              "description": null, "notes": null, "wod_result": null,
              "exercise_logs": [],
              "cardio": { "duration_min": 32.0, "distance_km": 5.1, "avg_pace_sec": 376,
                          "avg_hr": 148, "pain_level": 1, "prehab_done": 1,
                          "prehab_notes": "Calf raises.", "notes": null }
            }""",
        )
        val cardio = detail.cardio

        assertTrue(detail.exerciseLogs.isEmpty())
        assertEquals(32.0, cardio?.durationMin)
        assertEquals(5.1, cardio?.distanceKm)
        assertEquals(376, cardio?.avgPaceSec)
        assertEquals(1, cardio?.painLevel)
        assertEquals(1, cardio?.prehabDone)
    }

    @Test
    fun `a class that has not happened is the same shape with everything unlogged`() {
        // This is how "nothing logged yet" is told from "logged, nothing recorded" — there is
        // no separate upcoming response to branch on.
        val detail: FitnessSessionDetailDto = protocolJson.decodeFromString(
            FitnessSessionDetailDto.serializer(),
            """{
              "workout_id": 1606, "plan_id": 1, "scheduled_time": "2026-08-06 19:00:00",
              "session_type": "crossfit", "status": "scheduled",
              "description": "[WOD] every 1:30 x 8 sets",
              "notes": null, "wod_result": null, "exercise_logs": [], "cardio": null
            }""",
        )

        assertNull(detail.notes)
        assertNull(detail.wodResult)
        assertTrue(detail.exerciseLogs.isEmpty())
        assertNull(detail.cardio)
        assertEquals("[WOD] every 1:30 x 8 sets", detail.description)
    }

    @Test
    fun `a run logged from memory has a duration and nothing else`() {
        val detail: FitnessSessionDetailDto = protocolJson.decodeFromString(
            FitnessSessionDetailDto.serializer(),
            """{"workout_id":1455,"session_type":"running","status":"completed",
               "cardio":{"duration_min":40.0}}""",
        )

        assertEquals(40.0, detail.cardio?.durationMin)
        assertNull(detail.cardio?.distanceKm)
        assertNull(detail.cardio?.avgHr)
    }
}
