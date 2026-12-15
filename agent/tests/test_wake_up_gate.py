"""Tests for SignalStore, signal-aware gates, last_wake_run, and the wake_up gate."""

from __future__ import annotations

from datetime import UTC, datetime, timedelta
from unittest.mock import patch

import pytest

from signals import SignalStore, default_signal_store
from signals import wake_up as wake_up_gate
from timeutils import ISRAEL_TZ
from triggers import gates, scheduler, store
from triggers.model import At, Trigger, Turn


def _signal_dict(
    *,
    device_id: str = "dev_phone",
    next_alarm_at: datetime | None,
    observed_at: datetime,
    updated_at: datetime | None = None,
    tz_name: str = "Asia/Jerusalem",
) -> dict:
    return {
        "device_id": device_id,
        "kind": "next_alarm",
        "payload": {
            "next_alarm_at": next_alarm_at.isoformat() if next_alarm_at else None,
            "timezone": tz_name,
        },
        "observed_at": observed_at.isoformat(),
        "updated_at": (updated_at or observed_at).isoformat(),
    }


@pytest.fixture(autouse=True)
def _clean_state(tmp_path, monkeypatch):
    monkeypatch.setattr(store, "STORE_PATH", str(tmp_path / "triggers.json"))
    default_signal_store().reset()
    # Stub scheduler arm/disarm so tests don't need a running APScheduler.
    monkeypatch.setattr(scheduler, "arm", lambda trigger, **kw: None)
    monkeypatch.setattr(scheduler, "disarm", lambda trigger_id: None)
    yield
    default_signal_store().reset()


def test_signal_store_staleness_dedup_and_snapshot() -> None:
    s = SignalStore()
    now = datetime(2026, 11, 30, 5, 0, tzinfo=UTC)
    alarm = datetime(2026, 11, 30, 7, 0, tzinfo=ISRAEL_TZ)

    assert s.update(
        "dev_1", "next_alarm", _signal_dict(device_id="dev_1", next_alarm_at=alarm, observed_at=now)
    )
    # Unchanged payload returns False.
    assert not s.update(
        "dev_1",
        "next_alarm",
        _signal_dict(
            device_id="dev_1", next_alarm_at=alarm, observed_at=now + timedelta(minutes=5)
        ),
    )
    assert (
        s.get("next_alarm", max_age=timedelta(hours=36), now=now + timedelta(hours=1)) is not None
    )
    # Stale beyond max_age returns None.
    assert s.get("next_alarm", max_age=timedelta(hours=36), now=now + timedelta(hours=37)) is None

    # Multi-device: freshest updated_at wins.
    newer_alarm = datetime(2026, 11, 30, 8, 0, tzinfo=ISRAEL_TZ)
    s.update(
        "dev_2",
        "next_alarm",
        _signal_dict(
            device_id="dev_2",
            next_alarm_at=newer_alarm,
            observed_at=now + timedelta(minutes=10),
            updated_at=now + timedelta(minutes=10),
        ),
    )
    best = s.get("next_alarm", now=now + timedelta(minutes=15))
    assert best is not None and best.device_id == "dev_2"

    # Clear removes entry.
    assert s.update("dev_2", "next_alarm", None)
    assert not s.update("dev_2", "next_alarm", None)
    assert s.get("next_alarm", now=now + timedelta(minutes=15)).device_id == "dev_1"

    # replace_all drops entries absent from the snapshot.
    changed = s.replace_all([])
    assert changed == {"next_alarm"}
    assert s.get("next_alarm", now=now + timedelta(minutes=15)) is None


@pytest.mark.asyncio
async def test_alarm_schedule_move_cancel_and_ignore_afternoon(monkeypatch) -> None:
    now = datetime(2026, 11, 29, 23, 0, tzinfo=ISRAEL_TZ).astimezone(UTC)
    monkeypatch.setattr(wake_up_gate, "_now_utc", lambda: now)
    monkeypatch.setattr(wake_up_gate, "_latest_sleep_end_local", lambda nights=1: None)

    # 1. Alarm at 07:00 → schedules morning-brief:wake_up:2026-11-30 at 07:10.
    alarm1 = datetime(2026, 11, 30, 7, 0, tzinfo=ISRAEL_TZ)
    default_signal_store().update(
        "dev_1", "next_alarm", _signal_dict(next_alarm_at=alarm1, observed_at=now)
    )
    assert await gates.evaluate("morning-brief", "wake_up")
    t = store.get_by_key("morning-brief:wake_up:2026-11-30")
    assert t is not None
    assert t.when.instant == (alarm1 + timedelta(minutes=10)).astimezone(UTC)
    assert isinstance(t.action, Turn) and t.action.task == "morning-brief"

    # 2. Alarm moved to 07:45 → replaces trigger in place (still only 1 trigger).
    alarm2 = datetime(2026, 11, 30, 7, 45, tzinfo=ISRAEL_TZ)
    default_signal_store().update(
        "dev_1", "next_alarm", _signal_dict(next_alarm_at=alarm2, observed_at=now)
    )
    assert await gates.evaluate("morning-brief", "wake_up")
    assert len(store.all_triggers()) == 1
    t2 = store.get_by_key("morning-brief:wake_up:2026-11-30")
    assert t2 is not None
    assert t2.when.instant == (alarm2 + timedelta(minutes=10)).astimezone(UTC)

    # 3. Alarm cleared (None) → cancels trigger.
    default_signal_store().update(
        "dev_1", "next_alarm", _signal_dict(next_alarm_at=None, observed_at=now)
    )
    assert await gates.evaluate("morning-brief", "wake_up")
    assert store.all_triggers() == []

    # 4. Afternoon alarm (17:00) → ignored.
    afternoon = datetime(2026, 11, 30, 17, 0, tzinfo=ISRAEL_TZ)
    default_signal_store().update(
        "dev_1", "next_alarm", _signal_dict(next_alarm_at=afternoon, observed_at=now)
    )
    assert await gates.evaluate("morning-brief", "wake_up")
    assert store.all_triggers() == []


@pytest.mark.asyncio
async def test_last_wake_run_prevents_double_fire_on_snooze_or_watch(monkeypatch) -> None:
    now = datetime(2026, 11, 30, 8, 0, tzinfo=ISRAEL_TZ).astimezone(UTC)
    monkeypatch.setattr(wake_up_gate, "_now_utc", lambda: now)
    monkeypatch.setattr(
        wake_up_gate,
        "_latest_sleep_end_local",
        lambda nights=1: datetime(2026, 11, 30, 7, 30, tzinfo=ISRAEL_TZ),
    )

    # Simulate run_wake having already run at 07:10 today.
    store.record_wake_run(
        "morning-brief", datetime(2026, 11, 30, 7, 10, tzinfo=ISRAEL_TZ).isoformat()
    )

    # Even with a snoozed alarm at 08:15 AND watch sleep ended today, nothing fires.
    snooze = datetime(2026, 11, 30, 8, 15, tzinfo=ISRAEL_TZ)
    default_signal_store().update(
        "dev_1", "next_alarm", _signal_dict(next_alarm_at=snooze, observed_at=now)
    )
    assert await gates.evaluate("morning-brief", "wake_up")
    assert store.all_triggers() == []


@pytest.mark.asyncio
async def test_watch_sleep_fallback_and_hard_fallback(monkeypatch) -> None:
    # 08:00, no alarm, no watch sleep yet → nothing scheduled.
    t_8am = datetime(2026, 11, 30, 8, 0, tzinfo=ISRAEL_TZ).astimezone(UTC)
    monkeypatch.setattr(wake_up_gate, "_now_utc", lambda: t_8am)
    monkeypatch.setattr(wake_up_gate, "_latest_sleep_end_local", lambda nights=1: None)
    assert await gates.evaluate("morning-brief", "wake_up")
    assert store.all_triggers() == []

    # 08:45, watch sleep ended at 08:40 → fires immediately.
    t_845 = datetime(2026, 11, 30, 8, 45, tzinfo=ISRAEL_TZ).astimezone(UTC)
    monkeypatch.setattr(wake_up_gate, "_now_utc", lambda: t_845)
    monkeypatch.setattr(
        wake_up_gate,
        "_latest_sleep_end_local",
        lambda nights=1: datetime(2026, 11, 30, 8, 40, tzinfo=ISRAEL_TZ),
    )
    assert await gates.evaluate("morning-brief", "wake_up")
    trig = store.get_by_key("morning-brief:wake_up:2026-11-30")
    assert trig is not None
    assert trig.when.instant == t_845
    assert "Pixel Watch" in trig.action.instruction

    # Clean store for hard fallback test: Google Health raises, 09:00 fires fallback.
    store.remove(trig.id)
    t_0900 = datetime(2026, 11, 30, 9, 0, tzinfo=ISRAEL_TZ).astimezone(UTC)
    monkeypatch.setattr(wake_up_gate, "_now_utc", lambda: t_0900)

    def _boom(nights=1):
        raise RuntimeError("health API down")

    monkeypatch.setattr(wake_up_gate, "_latest_sleep_end_local", _boom)
    assert await gates.evaluate("morning-brief", "wake_up")
    fb = store.get_by_key("morning-brief:wake_up:2026-11-30")
    assert fb is not None
    assert "Morning fallback" in fb.action.instruction


@pytest.mark.asyncio
async def test_tomorrows_alarm_does_not_block_todays_fallback(monkeypatch) -> None:
    t_9am = datetime(2026, 11, 30, 9, 0, tzinfo=ISRAEL_TZ).astimezone(UTC)
    monkeypatch.setattr(wake_up_gate, "_now_utc", lambda: t_9am)
    monkeypatch.setattr(
        wake_up_gate,
        "_latest_sleep_end_local",
        lambda nights=1: datetime(2026, 11, 30, 8, 30, tzinfo=ISRAEL_TZ),
    )
    tomorrow_alarm = datetime(2026, 12, 1, 7, 0, tzinfo=ISRAEL_TZ)
    default_signal_store().update(
        "dev_1", "next_alarm", _signal_dict(next_alarm_at=tomorrow_alarm, observed_at=t_9am)
    )

    assert await gates.evaluate("morning-brief", "wake_up")
    assert store.get_by_key("morning-brief:wake_up:2026-12-01") is not None
    assert store.get_by_key("morning-brief:wake_up:2026-11-30") is not None


@pytest.mark.asyncio
async def test_notify_signal_evaluates_only_unpaused_subscribed_tasks(
    tmp_path, monkeypatch
) -> None:
    hb = tmp_path / "HEARTBEAT.md"
    hb.write_text(
        "- **morning-brief** | every 1h | due: 06:00-11:30 | gate: wake_up\n"
        "  Send morning brief.\n"
        "- **paused-brief** | every 1h | paused | gate: wake_up\n"
        "  Paused task.\n",
        encoding="utf-8",
    )
    import heartbeat_state

    monkeypatch.setattr(heartbeat_state, "HEARTBEAT_PATH", str(hb))
    monkeypatch.setattr(heartbeat_state, "_parse_cache", None)
    now = datetime(2026, 11, 29, 23, 0, tzinfo=ISRAEL_TZ).astimezone(UTC)
    monkeypatch.setattr(wake_up_gate, "_now_utc", lambda: now)
    alarm = datetime(2026, 11, 30, 7, 0, tzinfo=ISRAEL_TZ)
    default_signal_store().update(
        "dev_1", "next_alarm", _signal_dict(next_alarm_at=alarm, observed_at=now)
    )

    evaluated = await gates.notify_signal("next_alarm")
    assert evaluated == ["morning-brief"]
    assert store.get_by_key("morning-brief:wake_up:2026-11-30") is not None
    assert store.get_by_key("paused-brief:wake_up:2026-11-30") is None


@pytest.mark.asyncio
async def test_run_wake_records_last_wake_run() -> None:
    import heartbeat

    trig = Trigger(
        id="wake0001",
        when=At(datetime.now(UTC)),
        action=Turn("Morning brief", task="morning-brief"),
        key="morning-brief:wake_up:2026-11-30",
    )
    store.add(trig)

    fake_outcome = type(
        "Outcome",
        (),
        {
            "finished": True,
            "ack": {"notify": False, "summary": "ok"},
            "committed_calls": [],
            "active_skills": [],
        },
    )()
    with patch("agent.ask_jarvis", return_value=fake_outcome):
        await heartbeat.run_wake(trig)

    assert store.last_wake_run("morning-brief") is not None


@pytest.mark.asyncio
async def test_post_ring_dismissal_keeps_todays_pending_wake_armed(monkeypatch) -> None:
    """When a 07:00 alarm rings and is dismissed at 07:00:30, Android immediately
    advances next_alarm to tomorrow (repeating) or None (one-shot). Today's
    07:10 wake must stay armed rather than being cancelled."""
    t_night = datetime(2026, 11, 29, 23, 0, tzinfo=ISRAEL_TZ).astimezone(UTC)
    alarm_today = datetime(2026, 11, 30, 7, 0, tzinfo=ISRAEL_TZ)
    monkeypatch.setattr(wake_up_gate, "_now_utc", lambda: t_night)
    monkeypatch.setattr(wake_up_gate, "_latest_sleep_end_local", lambda nights=1: None)

    default_signal_store().update(
        "dev_1", "next_alarm", _signal_dict(next_alarm_at=alarm_today, observed_at=t_night)
    )
    assert await gates.evaluate("morning-brief", "wake_up")
    today_trig = store.get_by_key("morning-brief:wake_up:2026-11-30")
    assert today_trig is not None

    # Case A: Repeating alarm dismissed at 07:00:30 → next_alarm advances to tomorrow 07:00.
    t_after_ring = datetime(2026, 11, 30, 7, 0, 30, tzinfo=ISRAEL_TZ).astimezone(UTC)
    alarm_tomorrow = datetime(2026, 12, 1, 7, 0, tzinfo=ISRAEL_TZ)
    monkeypatch.setattr(wake_up_gate, "_now_utc", lambda: t_after_ring)
    default_signal_store().update(
        "dev_1", "next_alarm", _signal_dict(next_alarm_at=alarm_tomorrow, observed_at=t_after_ring)
    )
    assert await gates.evaluate("morning-brief", "wake_up")
    assert store.get_by_key("morning-brief:wake_up:2026-11-30") is not None
    assert store.get_by_key("morning-brief:wake_up:2026-12-01") is not None

    # Case B: One-shot alarm dismissed at 07:00:30 → next_alarm clears to None.
    store.remove(store.get_by_key("morning-brief:wake_up:2026-12-01").id)
    store.set_gate_state(
        "morning-brief",
        {
            "scheduled": {
                "date": "2026-11-30",
                "at": (alarm_today + timedelta(minutes=10)).astimezone(UTC).isoformat(),
                "source": "alarm",
            }
        },
    )
    default_signal_store().update(
        "dev_1", "next_alarm", _signal_dict(next_alarm_at=None, observed_at=t_after_ring)
    )
    assert await gates.evaluate("morning-brief", "wake_up")
    assert store.get_by_key("morning-brief:wake_up:2026-11-30") is not None
