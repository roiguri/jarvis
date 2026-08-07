package com.jarvis.app.data.apps

import com.jarvis.app.data.model.protocolJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The payload as `fake_agent`'s `full` fixture sends it, trimmed to one of each thing.
 *
 * **Held here as raw JSON rather than built with the DTO constructors**, because the bug this
 * is for is a name that does not match — `weeks_start` against `weeksStart` — and a test that
 * constructs the object cannot see the wire name at all. It is the only thing on this side
 * that would catch a rename in the fixture before staging does.
 */
private const val TILE_JSON = """
{
  "today": "2026-08-06",
  "weeks_start": "2025-08-01",
  "plans": [
    {"name": "CrossFit Plan", "short": "CrossFit", "target": 4, "done": 3, "streak": 43,
     "weeks": [0, 1, 2, 3]}
  ],
  "upcoming": [
    {"id": "arbox_84920", "session_type": "crossfit", "title": "CrossFit — Neve Tzedek",
     "starts_at": "2026-08-06T18:00:00+03:00", "status": "registered", "friends": ["Ron"]}
  ],
  "history": [
    {"id": "h_106", "date": "2026-08-03", "session_type": "crossfit",
     "title": "CrossFit — Neve Tzedek", "status": "missed", "summary": "Registered, did not attend"}
  ],
  "lifts": [
    {"name": "Deadlift", "entries": [
      {"date": "2026-05-10", "load": "140 kg", "reps": "3 × 5", "note": "New best.", "pr": true},
      {"date": "2026-07-08", "load": "125 kg", "reps": "3 × 5"}
    ]}
  ]
}
"""

class FitnessDtoTest {

    private val tile: FitnessTileDto =
        protocolJson.decodeFromString(FitnessTileDto.serializer(), TILE_JSON)

    @Test
    fun `the snake_case wire names reach their camelCase fields`() {
        assertEquals("2025-08-01", tile.weeksStart)
        assertEquals("crossfit", tile.upcoming.single().sessionType)
        assertEquals("2026-08-06T18:00:00+03:00", tile.upcoming.single().startsAt)
    }

    @Test
    fun `a plan arrives whole`() {
        val plan = tile.plans.single()

        assertEquals("CrossFit Plan", plan.name)
        assertEquals("CrossFit", plan.short)
        assertEquals(4, plan.target)
        assertEquals(3, plan.done)
        assertEquals(43, plan.streak)
        assertEquals(listOf(0, 1, 2, 3), plan.weeks)
    }

    @Test
    fun `an upcoming session has a start and no date, a logged one the reverse`() {
        // Which of the two is populated is what says which direction a session faces, so a
        // shape that filled both would make the distinction unreadable.
        assertNull(tile.upcoming.single().date)
        assertNull(tile.history.single().startsAt)
        assertEquals("2026-08-03", tile.history.single().date)
    }

    @Test
    fun `an omitted pr flag is false rather than absent`() {
        val entries = tile.lifts.single().entries

        assertTrue(entries.first().pr)
        assertEquals(false, entries.last().pr)
        assertNull(entries.last().note)
    }

    @Test
    fun `a tile carrying nothing but today is legitimate, not a parse failure`() {
        val empty: FitnessTileDto =
            protocolJson.decodeFromString(FitnessTileDto.serializer(), """{"today":"2026-08-06"}""")

        assertEquals("2026-08-06", empty.today)
        assertTrue(empty.plans.isEmpty())
        assertTrue(empty.upcoming.isEmpty())
        assertTrue(empty.history.isEmpty())
        assertTrue(empty.lifts.isEmpty())
    }

    @Test
    fun `a field this build does not read does not break the parse`() {
        // The payload is the agent's and will grow fields ahead of the client reading them;
        // `ignoreUnknownKeys` is what makes that cost no coordinated release.
        val widened = """{"today":"2026-08-06","plans":[],"something_new":{"a":1}}"""

        val parsed: FitnessTileDto =
            protocolJson.decodeFromString(FitnessTileDto.serializer(), widened)

        assertEquals("2026-08-06", parsed.today)
    }
}
