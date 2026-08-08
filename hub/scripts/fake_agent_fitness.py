"""Fitness fixtures for `fake_agent` — the five entries `gateway/apps/fitness.py` serves.

Split out of `fake_agent.py` because that file is the *protocol*: the poll loop, the
queues, the delivery. This is *data*, it is the half that grows every time a screen
needs a state to be seen, and the two were making each other harder to read.

**One workout is one dict, and both lists are projected from it.** `history` rows and
`session` detail used to be written separately and drifted immediately — five of nine
tappable rows had no detail behind them, so tapping them answered `not_found` for a
screen that works. Deriving both from `_WORKOUTS` makes that particular lie
inexpressible.

**`summary` is computed here the way the agent computes it** (a result, else notes, else
the posted WOD for a class; a composed duration/distance/pace/HR for a run) rather than
written by hand per row. A fixture whose summaries were hand-written would let the client
be built against a shape the agent never produces.

Timestamps are `YYYY-MM-DD HH:MM:SS`, naive, Asia/Jerusalem — the wire format, with no
offset and no `today` field, exactly as the agent sends it. Fixed rather than computed
from the clock so "Today · 19:00" is reproducible.
"""

from __future__ import annotations

from datetime import datetime, timedelta
from typing import Any

# Smaller than the agent's own 20 so the cursor can be paged by hand: 12 logged workouts
# over a page of 3 is four pages and a last-page state.
FITNESS_PAGE = 3

_MARKS_START = "2025-08-10"


def _marks(counts: str, first_week: str = _MARKS_START) -> list[dict[str, Any]]:
    """52 weekly marks from a digit-per-week string, oldest first.

    A digit string is readable as a shape where 52 dicts are not, and the dates are
    generated so they stay a real, gapless weekly series.
    """
    start = datetime.strptime(first_week, "%Y-%m-%d")
    return [
        {"week_start": (start + timedelta(weeks=i)).strftime("%Y-%m-%d"), "count": int(c)}
        for i, c in enumerate(counts)
    ]


_CROSSFIT_PLAN = {
    "plan_id": 1,
    "name": "Weekly CrossFit",
    "tracking_mode": "flexible_quota",
    "weekly_target_count": 2,
    "this_week_done": 1,
    "streak_weeks": 6,
    "total_year": 76,
    "marks": _marks("0011223343442344243424340334423444432344133442443433"),
}

# No weekly target: `weekly_target_count` and `streak_weeks` are null together and the
# client draws marks alone — no quota, no streak.
_RUNNING_PLAN = {
    "plan_id": 3,
    "name": "Base Building",
    "tracking_mode": "strict_sequential",
    "weekly_target_count": None,
    "this_week_done": 1,
    "streak_weeks": None,
    "total_year": 31,
    "marks": _marks("0001112212122211202122121212211220122112212212122122"),
}

# A plan sitting at zero: the flame is drawn dimmed rather than hidden, so this is the
# fixture that proves the difference between "no run going" and "no streak field".
_MOBILITY_PLAN = {
    "plan_id": 5,
    "name": "Mobility",
    "tracking_mode": "flexible_quota",
    "weekly_target_count": 3,
    "this_week_done": 0,
    "streak_weeks": 0,
    "total_year": 12,
    "marks": _marks("0000001010101000101010100010101000010101000101010100"),
}


# Three more, so the card is visibly taller than the grid beside it — which is the only way to
# see that it grows with its plans, that the page (not the list) scrolls, and that the grid is
# centred against the rows rather than hung from their top.
_SWIM_PLAN = {
    "plan_id": 7,
    "name": "Open Water Swim",
    "tracking_mode": "flexible_quota",
    "weekly_target_count": 1,
    "this_week_done": 1,
    "streak_weeks": 3,
    "total_year": 21,
    "marks": _marks("0000000101010101010101011010101010101010101010101011"),
}

# A long name, to prove the row ellipsises rather than shoving the numbers off the card.
_PHYSIO_PLAN = {
    "plan_id": 9,
    "name": "Shoulder Rehab & Prehab Programme",
    "tracking_mode": "flexible_quota",
    "weekly_target_count": 4,
    "this_week_done": 4,
    "streak_weeks": 11,
    "total_year": 44,
    "marks": _marks("0011112121212121221212121212212121212122121212121221"),
}

# **The largest streak the agent can emit**, so the row is seen against its own worst case rather
# than a comfortable one. `_STREAK_SAFETY_CAP` in `gateway/apps/fitness.py` bounds the walk at
# 1500 weeks, so four digits is reachable — and a streak longer than the 52-week marks window is
# correct rather than a bug, since the window is a display choice and the streak is uncapped.
_YOGA_PLAN = {
    "plan_id": 11,
    "name": "Yoga",
    "tracking_mode": "flexible_quota",
    "weekly_target_count": 1,
    "this_week_done": 0,
    "streak_weeks": 1490,
    "total_year": 52,
    "marks": _marks("1111111111111111111111111111111111111111111111111111"),
}


def _pace(seconds: int) -> str:
    return f"{seconds // 60}:{seconds % 60:02d}/km"


def _running_summary(cardio: dict[str, Any]) -> str:
    """Duration always; distance, pace and HR each independently optional — the agent's
    own rule, so a run logged from memory reads as one field and a watched one as four."""
    parts = [f"{cardio['duration_min']:.0f} min"]
    if cardio.get("distance_km"):
        parts.append(f"{cardio['distance_km']} km")
    if cardio.get("avg_pace_sec"):
        parts.append(_pace(cardio["avg_pace_sec"]))
    if cardio.get("avg_hr"):
        parts.append(f"HR {cardio['avg_hr']}")
    return " · ".join(parts)


def _crossfit_summary(workout: dict[str, Any]) -> str:
    """A logged result, else the notes, else the posted WOD — the agent's fallback chain.
    Roughly one real session in six has only the assigned text to show."""
    for candidate in (workout.get("wod_result"), workout.get("notes"), workout.get("description")):
        if candidate and candidate.strip():
            text = " ".join(candidate.split())
            return text if len(text) <= 70 else text[:69].rstrip() + "…"
    return "No result logged"


def _lift(
    name: str,
    weight: float | None,
    sets: int | None,
    reps: int | None,
    at: str,
    note: str | None = None,
):
    return {
        "exercise_name": name,
        "weight": weight,
        "sets": sets,
        "reps": reps,
        "notes": note,
        "logged_at": at,
    }


def _cardio(
    duration, distance=None, pace=None, hr=None, pain=None, prehab=0, prehab_notes=None, notes=None
):
    return {
        "duration_min": duration,
        "distance_km": distance,
        "avg_pace_sec": pace,
        "avg_hr": hr,
        "pain_level": pain,
        "prehab_done": prehab,
        "prehab_notes": prehab_notes,
        "notes": notes,
    }


# Newest first, the order the agent returns. Every tappable row on any screen is one of
# these, so no row can be opened and find nothing behind it.
_WORKOUTS: list[dict[str, Any]] = [
    # ── still ahead: status='scheduled', so these reach `upcoming` and never `history`
    {
        "workout_id": 1607,
        "plan_id": 1,
        "scheduled_time": "2026-08-11 19:00:00",
        "session_type": "crossfit",
        "status": "scheduled",
        "source": "arbox",
        # Arbox has not posted this one yet — a real state, drawn as "Not posted yet".
        "description": None,
        "notes": None,
        "wod_result": None,
        "exercise_logs": [],
        "cardio": None,
    },
    {
        "workout_id": 1606,
        "plan_id": 1,
        "scheduled_time": "2026-08-08 19:00:00",
        "session_type": "crossfit",
        "status": "scheduled",
        "source": "arbox",
        "description": (
            "[WOD NEVE TZEDEK] every 1:30 x 8 sets\n"
            "alternate between 12 wall balls and 8 hang power cleans"
        ),
        "notes": None,
        "wod_result": None,
        "exercise_logs": [],
        "cardio": None,
    },
    # ── logged
    {
        "workout_id": 1560,
        "plan_id": 3,
        "scheduled_time": "2026-08-06 06:30:00",
        "session_type": "running",
        "status": "completed",
        "source": "manual",
        "description": None,
        "notes": "Legs heavy from Tuesday, kept it honest.",
        "wod_result": None,
        "exercise_logs": [],
        "cardio": _cardio(40, 6.2, 387, 151, pain=1, prehab=1, prehab_notes="Calf raises before."),
    },
    {
        "workout_id": 1554,
        "plan_id": 1,
        "scheduled_time": "2026-08-05 20:00:00",
        "session_type": "crossfit",
        "status": "completed",
        "source": "arbox",
        "description": "[WOD] 5 rounds for time\n12 wall balls\n8 hang power cleans",
        "notes": "Wall balls unbroken for three rounds.",
        "wod_result": "18:24 Rx",
        "exercise_logs": [
            _lift("Hang Power Clean", 50.0, 5, 8, "2026-08-05 18:40:00", "Felt light throughout."),
            _lift("Wall Ball", 9.0, 5, 12, "2026-08-05 18:55:00"),
        ],
        "cardio": None,
    },
    {
        "workout_id": 1548,
        "plan_id": 5,
        "scheduled_time": "2026-08-04 07:15:00",
        "session_type": "mobility",
        "status": "completed",
        "source": "manual",
        # An unrecognised session_type: the kind pill must take the default rather than
        # inventing a colour from the name.
        "description": None,
        "notes": "Hips and thoracic. 20 minutes.",
        "wod_result": None,
        "exercise_logs": [_lift("Plank", None, 3, None, "2026-08-04 07:30:00", "60 second holds.")],
        "cardio": None,
    },
    {
        "workout_id": 1541,
        "plan_id": 1,
        "scheduled_time": "2026-08-03 20:00:00",
        "session_type": "crossfit",
        "status": "missed",
        "source": "arbox",
        "description": "[PUMP] 20 sec on / 20 sec off x 12",
        "notes": None,
        "wod_result": None,
        "exercise_logs": [],
        "cardio": None,
    },
    {
        "workout_id": 1533,
        "plan_id": 3,
        "scheduled_time": "2026-08-01 07:00:00",
        "session_type": "running",
        "status": "completed",
        "source": "manual",
        "description": None,
        # Only a duration — no watch. The cardio grid must draw one tile at half width
        # rather than stretching it across the row.
        "notes": "Just a long walk, no watch.",
        "wod_result": None,
        "exercise_logs": [],
        "cardio": _cardio(52),
    },
    {
        "workout_id": 1527,
        "plan_id": 1,
        "scheduled_time": "2026-07-30 20:00:00",
        "session_type": "crossfit",
        "status": "completed",
        "source": "arbox",
        "description": "[WOD] back squat 5x3 @80%\n12 min AMRAP: 200m run, 10 burpees",
        "notes": None,
        # No result and no notes: the summary falls through to the posted WOD, which is
        # roughly one real session in six.
        "wod_result": None,
        "exercise_logs": [
            _lift(
                "Back Squat",
                110.0,
                5,
                3,
                "2026-07-30 18:30:00",
                "Depth good, knees drifting on the last set.",
            ),
        ],
        "cardio": None,
    },
    {
        "workout_id": 1511,
        "plan_id": 1,
        "scheduled_time": "2026-07-28 20:00:00",
        "session_type": "crossfit",
        "status": "completed",
        "source": "arbox",
        "description": "[WOD NEVE TZEDEK] every 2:00 x 5 sets:\n5-4-3-3-3 push press",
        "notes": "Consistent 3 wall walks per round. Still doing single unders.",
        "wod_result": "3 Wall Walks per round (Single Unders)",
        "exercise_logs": [
            _lift(
                "Push Press",
                32.5,
                3,
                3,
                "2026-07-28 18:00:34",
                "Built to 32.5kg for the final sets.",
            ),
        ],
        "cardio": None,
    },
    {
        "workout_id": 1502,
        "plan_id": 3,
        "scheduled_time": "2026-07-22 06:30:00",
        "session_type": "running",
        "status": "completed",
        "source": "manual",
        "description": None,
        "notes": "Held the easy pace honestly.",
        "wod_result": None,
        "exercise_logs": [],
        "cardio": _cardio(32, 5.1, 376, 148, pain=1, prehab=1, prehab_notes="Calf raises before."),
    },
    {
        "workout_id": 1498,
        "plan_id": 1,
        "scheduled_time": "2026-07-21 20:00:00",
        "session_type": "crossfit",
        "status": "completed",
        "source": "arbox",
        "description": "[WOD] deadlift 3x5 building\n21-15-9 deadlift / box jump",
        "notes": None,
        "wod_result": "11:38",
        "exercise_logs": [
            _lift(
                "Deadlift",
                130.0,
                3,
                5,
                "2026-07-21 18:20:00",
                "Best to date — back stayed flat all five.",
            ),
        ],
        "cardio": None,
    },
    {
        # plan_id null: a class fetched while no plan was active.
        "workout_id": 1477,
        "plan_id": None,
        "scheduled_time": "2026-07-14 06:00:00",
        "session_type": "crossfit",
        "status": "completed",
        "source": "arbox",
        "description": "[WOD] power clean complex",
        "notes": None,
        "wod_result": "1.1 complex, building to 9 RPE",
        "exercise_logs": [
            _lift("Power Clean", 37.5, 5, 2, "2026-07-14 06:05:27", "Felt strong."),
            # The known prod duplicate-log artifact, kept so the client is seen against
            # real data rather than only tidy data.
            _lift("Power Clean", 37.5, 5, 2, "2026-07-14 06:05:12", "Felt strong."),
        ],
        "cardio": None,
    },
    {
        "workout_id": 1455,
        "plan_id": 3,
        "scheduled_time": "2026-07-08 07:00:00",
        "session_type": "running",
        "status": "completed",
        "source": "manual",
        "description": None,
        "notes": None,
        "wod_result": None,
        "exercise_logs": [],
        "cardio": _cardio(28, 4.1, 410, 139, pain=0),
    },
    {
        "workout_id": 1440,
        "plan_id": 3,
        "scheduled_time": "2026-07-02 07:00:00",
        "session_type": "running",
        "status": "missed",
        "source": "manual",
        "description": None,
        "notes": "Shin sore after Tuesday's class.",
        "wod_result": None,
        "exercise_logs": [],
        "cardio": None,
    },
]


def _summary(workout: dict[str, Any]) -> str:
    if workout["session_type"] == "running" and workout.get("cardio"):
        return _running_summary(workout["cardio"])
    return _crossfit_summary(workout)


def _history_row(workout: dict[str, Any]) -> dict[str, Any]:
    """The `history` projection — deliberately narrower than the detail. Notably there is
    **no title and no `source`**: the agent's history query selects neither."""
    return {
        "workout_id": workout["workout_id"],
        "plan_id": workout["plan_id"],
        "scheduled_time": workout["scheduled_time"],
        "session_type": workout["session_type"],
        "status": workout["status"],
        "summary": _summary(workout),
    }


def _upcoming_row(workout: dict[str, Any]) -> dict[str, Any]:
    """The `upcoming` projection. `source` rides here and nowhere else — which is exactly
    why a logged session cannot say where it came from."""
    return {
        "workout_id": workout["workout_id"],
        "scheduled_time": workout["scheduled_time"],
        "session_type": workout["session_type"],
        "description": workout["description"],
        "source": workout["source"],
    }


def _detail(workout: dict[str, Any]) -> dict[str, Any]:
    """The `session` projection — everything except `source`, which that query omits."""
    return {k: v for k, v in workout.items() if k != "source"}


# **Soonest first**, which is the opposite of everything else here: the agent orders
# upcoming ASC and history DESC, and `_WORKOUTS` is written newest-first for history's
# sake. Inheriting that order put next Tuesday's class above tonight's.
_UPCOMING = sorted(
    (_upcoming_row(w) for w in _WORKOUTS if w["status"] == "scheduled"),
    key=lambda r: r["scheduled_time"],
)
_LOGGED = [w for w in _WORKOUTS if w["status"] in ("completed", "missed")]
_HISTORY = [_history_row(w) for w in _LOGGED]
SESSIONS = {w["workout_id"]: _detail(w) for w in _WORKOUTS}


def _exercises_from_workouts() -> list[dict[str, Any]]:
    """Grouped case-insensitively, most recently used first — the agent's own rule, and
    derived from the logs so the browse list can never offer an exercise whose fetch
    would then answer `not_found`."""
    seen: dict[str, dict[str, Any]] = {}
    for workout in _WORKOUTS:
        for log in workout["exercise_logs"]:
            key = log["exercise_name"].strip().lower()
            entry = seen.get(key)
            if entry is None:
                seen[key] = {
                    "exercise_name": log["exercise_name"],
                    "last_logged_at": log["logged_at"],
                    "log_count": 1,
                }
            else:
                entry["log_count"] += 1
                entry["last_logged_at"] = max(entry["last_logged_at"], log["logged_at"])
    return sorted(seen.values(), key=lambda e: e["last_logged_at"], reverse=True)


def _logs_from_workouts() -> dict[str, list[dict[str, Any]]]:
    logs: dict[str, list[dict[str, Any]]] = {}
    for workout in _WORKOUTS:
        for log in workout["exercise_logs"]:
            entry = {k: v for k, v in log.items() if k != "exercise_name"}
            logs.setdefault(log["exercise_name"].strip().lower(), []).append(entry)
    for entries in logs.values():
        entries.sort(key=lambda e: e["logged_at"], reverse=True)
    return logs


# History carries lifts the workouts above do not, so an exercise's own log is longer
# than what any single session shows — which is the whole point of the second entry, and
# the only way a personal best older than the visible history can be drawn.
_OLDER_LIFTS = {
    "deadlift": [
        _lift("Deadlift", 140.0, 3, 5, "2026-05-10 18:00:00", "New best — clean lockout."),
        _lift("Deadlift", 125.0, 3, 5, "2026-04-02 18:00:00"),
    ],
    "back squat": [
        _lift("Back Squat", 120.0, 5, 3, "2026-06-02 18:00:00", "Best to date."),
        _lift("Back Squat", 105.0, 5, 5, "2026-05-06 18:00:00"),
    ],
    "push press": [_lift("Push Press", 35.0, 1, 1, "2026-06-11 18:00:00", "Heaviest single.")],
    "bench press": [
        _lift("Bench Press", 62.5, 3, 3, "2026-03-05 17:30:00"),
        _lift("Bench Press", 60.0, 3, 5, "2026-02-19 17:30:00", "Long gap — worth retesting."),
    ],
}

EXERCISES = _exercises_from_workouts()
LOGS = _logs_from_workouts()

for _name, _extra in _OLDER_LIFTS.items():
    _stripped = [{k: v for k, v in e.items() if k != "exercise_name"} for e in _extra]
    LOGS.setdefault(_name, []).extend(_stripped)
    LOGS[_name].sort(key=lambda e: e["logged_at"], reverse=True)
    _existing = next((e for e in EXERCISES if e["exercise_name"].lower() == _name), None)
    if _existing is None:
        EXERCISES.append(
            {
                "exercise_name": _extra[0]["exercise_name"],
                "last_logged_at": _extra[0]["logged_at"],
                "log_count": len(_extra),
            }
        )
    else:
        _existing["log_count"] += len(_extra)
EXERCISES.sort(key=lambda e: e["last_logged_at"], reverse=True)


# Every completed workout in the last 52 weeks, with no filter by plan or plan status.
# **Deliberately larger than the plans account for** — every workout belongs to at most one
# plan, so this must exceed their sum: the difference is training on plans since
# stopped and classes never attached to one, which appear in no plan's own array — so a client
# that summed the per-plan series could never reach this number, which is the bug the field
# exists to fix.
_YEAR_MARKS = _marks("5477433474655355575557643567674747736434446473577764")
_YEAR_TOTAL = sum(m["count"] for m in _YEAR_MARKS)


def _with_year(state: dict[str, Any]) -> dict[str, Any]:
    """A state with no plans has nothing logged either, so its year is empty too."""
    if not state["plans"]:
        return {**state, "total_year": 0, "marks": []}
    return {**state, "total_year": _YEAR_TOTAL, "marks": _YEAR_MARKS}


STATES: dict[str, dict[str, Any]] = {
    "full": {
        "plans": [
            _CROSSFIT_PLAN,
            _RUNNING_PLAN,
            _MOBILITY_PLAN,
            _SWIM_PLAN,
            _PHYSIO_PLAN,
            _YOGA_PLAN,
        ],
        "upcoming": _UPCOMING,
    },
    # Two plans and nothing booked — the state after the day's class has passed.
    "quiet": {"plans": [_CROSSFIT_PLAN, _RUNNING_PLAN], "upcoming": []},
    # A single plan with no target: marks alone, no quota, no streak.
    "untargeted": {"plans": [_RUNNING_PLAN], "upcoming": []},
    # Nothing tracked at all — legitimate and empty, not an error.
    "empty": {"plans": [], "upcoming": []},
}


def dashboard(state: str) -> dict[str, Any]:
    return _with_year(STATES.get(state, STATES["full"]))


def history(state: str, before: str) -> dict[str, Any]:
    """One page, newest first, cursored on `before` exactly as the agent does."""
    rows = [] if state == "empty" else _HISTORY
    if before:
        rows = [r for r in rows if r["scheduled_time"] < before]
    page = rows[:FITNESS_PAGE]
    has_more = len(rows) > FITNESS_PAGE
    return {
        "sessions": page,
        "next_before": page[-1]["scheduled_time"] if has_more and page else None,
    }


def exercises(state: str) -> dict[str, Any]:
    return {"exercises": [] if state == "empty" else EXERCISES}


def exercise_log(name: str) -> list[dict[str, Any]] | None:
    """Exact match, case-insensitive — the agent's rule, not the chat tool's substring
    LIKE. The client always got this name from an `exercises` row, so a near-miss here is
    a client bug worth seeing rather than papering over."""
    return LOGS.get(name.strip().lower())
