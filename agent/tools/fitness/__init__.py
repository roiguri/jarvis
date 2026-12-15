"""Fitness skill — Arbox classes, workout logging, running, training plans.

One module per concern, so a tool and the rows it owns stay together; `_db.py`
holds the schema and the helpers they share, `_arbox.py` the gym's API surface.
Importing this package imports each module, running its ``@tool_register``
side-effects (and ``gates.py``'s gate registration).
"""

from tools.fitness import gates
from tools.fitness.classes import (
    fetch_upcoming_arbox_classes,
    fetch_weekly_gym_schedule,
    get_daily_programming,
)
from tools.fitness.logs import (
    get_today_workout_id,
    log_cardio_stats,
    log_exercise_stats,
    log_wod_result,
    log_workout,
    query_exercise_history,
)
from tools.fitness.plans import manage_fitness_plan
from tools.fitness.query import query_fitness_db
from tools.fitness.reports import (
    get_adherence_report,
    get_weekly_fitness_summary,
)

__all__ = [
    "fetch_upcoming_arbox_classes",
    "fetch_weekly_gym_schedule",
    "get_adherence_report",
    "get_daily_programming",
    "get_today_workout_id",
    "get_weekly_fitness_summary",
    "log_cardio_stats",
    "log_exercise_stats",
    "log_wod_result",
    "log_workout",
    "manage_fitness_plan",
    "query_exercise_history",
    "query_fitness_db",
]
