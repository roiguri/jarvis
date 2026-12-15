"""Task-agnostic `wake_up` gate: fires any attached HEARTBEAT.md task once per
day when the owner wakes up.

Resolution order (pure Python, zero LLM cost):
  1. Fresh `next_alarm` device signal (within 36h) whose alarm lands inside the
     owner's local wake window (04:30–11:30 in `owner_tz()`) → keyed wake at
     `alarm + 10m`. Moving the alarm replaces the trigger; clearing/disabling
     it before its ring time cancels it (post-ring transitions to tomorrow's
     alarm or `None` leave today's pending `alarm + 10m` wake armed).
  2. No valid alarm for today (weekend / stale signal) during the wake window →
     Pixel Watch sleep-ended check via Google Health; fires immediately once a
     sleep session ending today appears.
  3. Hard fallback at 09:00 `owner_tz()` if neither an alarm nor a watch sleep
     sync fired today.

Per-day deduplication keys off `triggers.store.last_wake_run(task)` stamped by
`heartbeat.run_wake()`, so snoozes, alarm edits, or later watch syncs never
double-fire on the same calendar day.
"""

from __future__ import annotations

import logging
from datetime import UTC, date, datetime, time, timedelta

from signals.store import default_signal_store
from timeutils import owner_tz
from tools.google_health.google_health_tools import _latest_sleep_end_local
from triggers import gates, store
from triggers.gates import Cancel, GateResult, Upsert, gate, gate_handler
from triggers.model import Turn

logger = logging.getLogger(__name__)

GATE = "wake_up"
WAKE_WINDOW_START = time(4, 30)
WAKE_WINDOW_END = time(11, 30)
ALARM_OFFSET = timedelta(minutes=10)
SIGNAL_MAX_AGE = timedelta(hours=36)
HARD_FALLBACK_TIME = time(9, 0)


def _now_utc() -> datetime:
    return datetime.now(UTC)


def _key(task: str, day: date) -> str:
    return f"{task}:wake_up:{day.isoformat()}"


def _prefix(task: str) -> str:
    return f"{task}:wake_up:"


def _already_fired_today(task: str, today: date, tz) -> bool:
    raw = store.last_wake_run(task)
    if not raw:
        return False
    try:
        dt = datetime.fromisoformat(raw)
    except ValueError:
        return False
    return dt.astimezone(tz).date() == today


def _in_wake_window(t: time) -> bool:
    return WAKE_WINDOW_START <= t <= WAKE_WINDOW_END


def _check_watch_sleep_end() -> datetime | None:
    try:
        return _latest_sleep_end_local(nights=1)
    except Exception:
        logger.warning(
            "wake_up gate: Google Health sleep check failed; falling back", exc_info=True
        )
        return None


def _prev_alarm_has_not_rung(prev_sched: dict, now_utc: datetime) -> bool:
    """Return True iff `prev_sched` was an alarm whose ring time is still ahead.

    Once an alarm rings (at `scheduled_at - ALARM_OFFSET`), Android immediately
    advances `next_alarm` to tomorrow (repeating) or `None` (one-shot) while
    our `alarm + 10m` wake is still pending. We must only cancel a previous
    alarm trigger if it was moved or disabled *before* it rang.
    """
    if prev_sched.get("source") != "alarm" or not prev_sched.get("at"):
        return False
    try:
        prev_at = datetime.fromisoformat(prev_sched["at"]).astimezone(UTC)
    except ValueError:
        return False
    return now_utc < prev_at - ALARM_OFFSET


@gate(GATE, on_signals=("next_alarm",))
def check(state: dict | None) -> GateResult:
    task = gates.current_task()
    tz = owner_tz()
    now_utc = _now_utc()
    now_local = now_utc.astimezone(tz)
    today = now_local.date()
    prev = dict(state or {})
    fired_today = _already_fired_today(task, today, tz)

    # 1. Check for a fresh, in-window next_alarm signal.
    signal = default_signal_store().get("next_alarm", max_age=SIGNAL_MAX_AGE, now=now_utc)
    alarm_target: tuple[date, datetime, str] | None = None
    if signal is not None and signal.payload.next_alarm_at is not None:
        alarm_utc = signal.payload.next_alarm_at.astimezone(UTC)
        alarm_local = alarm_utc.astimezone(tz)
        alarm_day = alarm_local.date()
        target_utc = alarm_utc + ALARM_OFFSET
        if (
            _in_wake_window(alarm_local.time())
            and alarm_day >= today
            and target_utc > now_utc
            and not (alarm_day == today and fired_today)
        ):
            alarm_target = (
                alarm_day,
                target_utc,
                f"Wake-up alarm at {alarm_local.strftime('%H:%M')} local time",
            )

    prev_sched = prev.get("scheduled") or {}
    cancel_keys: list[str] = []
    upserts: list[tuple[str, datetime, str]] = []
    messages: list[str] = []
    new_sched: dict = {}

    alarm_for_today = False
    if alarm_target is not None:
        alarm_day, target_utc, reason = alarm_target
        alarm_for_today = alarm_day == today
        key = _key(task, alarm_day)
        new_sched = {"date": alarm_day.isoformat(), "at": target_utc.isoformat(), "source": "alarm"}
        existing = store.get_by_key(key)
        # Cancel any previous alarm-scheduled trigger for a different date,
        # unless that alarm has already rung and its +10m wake is about to fire.
        if (
            _prev_alarm_has_not_rung(prev_sched, now_utc)
            and prev_sched.get("date")
            and prev_sched["date"] != alarm_day.isoformat()
        ):
            old_key = f"{_prefix(task)}{prev_sched['date']}"
            if store.get_by_key(old_key) is not None:
                cancel_keys.append(old_key)
        if prev_sched != new_sched or existing is None:
            upserts.append((key, target_utc, f"Wake-up trigger ({reason})."))
            messages.append(
                f"{reason} → scheduled at {target_utc.astimezone(tz).strftime('%H:%M')}"
            )
    else:
        # No valid future alarm: cancel any pending alarm-scheduled trigger
        # only if the alarm was cleared before it rang.
        if _prev_alarm_has_not_rung(prev_sched, now_utc) and prev_sched.get("date"):
            old_key = f"{_prefix(task)}{prev_sched['date']}"
            if store.get_by_key(old_key) is not None:
                cancel_keys.append(old_key)
                messages.append("Wake-up alarm cleared — cancelling scheduled wake")

    # 2. Morning fallback for today when no valid alarm is scheduled for today.
    if not fired_today and not alarm_for_today and _in_wake_window(now_local.time()):
        today_key = _key(task, today)
        existing_today = None if today_key in cancel_keys else store.get_by_key(today_key)
        if existing_today is None:
            sleep_end = _check_watch_sleep_end()
            if sleep_end is not None:
                sleep_end = sleep_end.astimezone(tz)
            if (
                sleep_end is not None
                and sleep_end.date() == today
                and _in_wake_window(sleep_end.time())
            ):
                reason = f"Pixel Watch sleep ended at {sleep_end.strftime('%H:%M')} local time"
                upserts.append((today_key, now_utc, f"Wake-up trigger ({reason})."))
                messages.append(reason)
                if not new_sched:
                    new_sched = {
                        "date": today.isoformat(),
                        "at": now_utc.isoformat(),
                        "source": "watch",
                    }
            elif now_local.time() >= HARD_FALLBACK_TIME:
                reason = f"Morning fallback at {now_local.strftime('%H:%M')} local time"
                upserts.append((today_key, now_utc, f"Wake-up trigger ({reason})."))
                messages.append(reason)
                if not new_sched:
                    new_sched = {
                        "date": today.isoformat(),
                        "at": now_utc.isoformat(),
                        "source": "fallback",
                    }

    new_state = {"scheduled": new_sched} if new_sched else {}
    if cancel_keys or upserts:
        return GateResult(
            fire=True,
            state=new_state,
            message="; ".join(messages),
            data={"cancel_keys": cancel_keys, "upserts": upserts},
        )
    return GateResult(fire=False, state=new_state)


@gate_handler(GATE)
def apply(result: GateResult) -> list:
    followups = []
    data = result.data or {}
    for key in data.get("cancel_keys", []):
        followups.append(Cancel(key))
    for key, at, instruction in data.get("upserts", []):
        followups.append(Upsert(key, at, Turn(instruction)))
    return followups
