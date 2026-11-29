"""End-to-end Hub ↔ Agent integration tests for Device Signals and the `wake_up` gate.

Wires the real Hub FastAPI app (`PUT`/`DELETE /v1/signals/next_alarm`,
`GET /bot/v1/signals`, `GET /bot/v1/updates`) to the real Agent
`JarvisAppInboundRouter`, `SignalStore`, `triggers.gates.notify_signal`, and
`signals.wake_up` gate in-process.
"""

from __future__ import annotations

import asyncio
from datetime import datetime, timedelta, timezone
from pathlib import Path

import heartbeat_state
import httpx
import pytest
from signals import default_signal_store
from signals import wake_up as wake_up_gate
from timeutils import ISRAEL_TZ
from triggers import gates, scheduler, store

from conftest import running_agent_stack


async def _wait_until(predicate, *, timeout: float = 4.0):
    loop = asyncio.get_running_loop()
    deadline = loop.time() + timeout
    while loop.time() < deadline:
        val = predicate()
        if val:
            return val
        await asyncio.sleep(0.02)
    raise AssertionError("timed out waiting for expected trigger state")


@pytest.fixture
def _isolated_wake_up(tmp_path: Path, memory_dir: Path, monkeypatch: pytest.MonkeyPatch):
    hb = memory_dir / "HEARTBEAT.md"
    hb.write_text(
        "- **morning-brief** | every 1h | gate: wake_up | notes: `heartbeat/morning-brief.md`\n"
        "  Write morning brief.\n",
        encoding="utf-8",
    )
    monkeypatch.setattr(heartbeat_state, "HEARTBEAT_PATH", str(hb))
    monkeypatch.setattr(heartbeat_state, "_parse_cache", None)
    monkeypatch.setattr(store, "STORE_PATH", str(tmp_path / "triggers.json"))
    monkeypatch.setattr(scheduler, "arm", lambda trigger, **kw: None)
    monkeypatch.setattr(scheduler, "disarm", lambda trigger_id: None)
    monkeypatch.setattr(wake_up_gate, "_latest_sleep_end_local", lambda nights=1: None)

    now = datetime(2026, 11, 29, 23, 0, tzinfo=ISRAEL_TZ).astimezone(timezone.utc)
    monkeypatch.setattr(wake_up_gate, "_now_utc", lambda: now)

    signal_store = default_signal_store()
    signal_store.reset()
    signal_store.add_listener(gates.notify_signal)
    yield signal_store, now
    signal_store.remove_listener(gates.notify_signal)
    signal_store.reset()


@pytest.mark.asyncio
async def test_live_alarm_put_move_and_delete_roundtrip(
    device_client: httpx.AsyncClient, _isolated_wake_up
) -> None:
    signal_store, now = _isolated_wake_up

    async with running_agent_stack(
        on_device_signal=signal_store.apply_update,
        on_signals_sync=signal_store.apply_snapshot,
    ):
        # 1. Device publishes 07:00 alarm → Agent schedules 07:10 wake trigger.
        alarm1 = datetime(2026, 11, 30, 7, 0, tzinfo=ISRAEL_TZ)
        r1 = await device_client.put(
            "/v1/signals/next_alarm",
            json={
                "payload": {"next_alarm_at": alarm1.isoformat(), "timezone": "Asia/Jerusalem"},
                "observed_at": now.isoformat(),
            },
        )
        assert r1.status_code == 200

        trig = await _wait_until(lambda: store.get_by_key("morning-brief:wake_up:2026-11-30"))
        assert trig.when.instant == (alarm1 + timedelta(minutes=10)).astimezone(timezone.utc)

        # 2. Device moves alarm to 07:45 → Agent replaces trigger in place at 07:55.
        alarm2 = datetime(2026, 11, 30, 7, 45, tzinfo=ISRAEL_TZ)
        expected2 = (alarm2 + timedelta(minutes=10)).astimezone(timezone.utc)
        r2 = await device_client.put(
            "/v1/signals/next_alarm",
            json={
                "payload": {"next_alarm_at": alarm2.isoformat(), "timezone": "Asia/Jerusalem"},
                "observed_at": now.isoformat(),
            },
        )
        assert r2.status_code == 200

        await _wait_until(
            lambda: (
                (t := store.get_by_key("morning-brief:wake_up:2026-11-30")) is not None
                and t.when.instant == expected2
            )
        )
        assert len(store.all_triggers()) == 1

        # 3. Device opts out (DELETE) → Agent cancels scheduled trigger.
        r3 = await device_client.delete("/v1/signals/next_alarm")
        assert r3.status_code == 204

        await _wait_until(lambda: store.get_by_key("morning-brief:wake_up:2026-11-30") is None)
        assert store.all_triggers() == []


@pytest.mark.asyncio
async def test_startup_hydration_reconciles_existing_alarm(
    device_client: httpx.AsyncClient, _isolated_wake_up
) -> None:
    signal_store, now = _isolated_wake_up

    # Alarm is published BEFORE the agent starts.
    alarm = datetime(2026, 11, 30, 7, 15, tzinfo=ISRAEL_TZ)
    r = await device_client.put(
        "/v1/signals/next_alarm",
        json={
            "payload": {"next_alarm_at": alarm.isoformat(), "timezone": "Asia/Jerusalem"},
            "observed_at": now.isoformat(),
        },
    )
    assert r.status_code == 200

    # Agent connects, hydrates from GET /bot/v1/signals, and schedules the wake.
    async with running_agent_stack(
        on_device_signal=signal_store.apply_update,
        on_signals_sync=signal_store.apply_snapshot,
    ):
        trig = await _wait_until(lambda: store.get_by_key("morning-brief:wake_up:2026-11-30"))
        assert trig.when.instant == (alarm + timedelta(minutes=10)).astimezone(timezone.utc)
