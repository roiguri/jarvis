"""Channel-specific tests for jarvis_app device signal hydration and routing."""

from __future__ import annotations

import asyncio
from datetime import datetime, timezone
from unittest.mock import AsyncMock

import pytest

from gateway.channels.jarvis_app.router import JarvisAppInboundRouter
from timeutils import ISRAEL_TZ


@pytest.mark.asyncio
async def test_router_hydrates_and_routes_device_signals() -> None:
    now = datetime(2026, 11, 29, 23, 0, tzinfo=timezone.utc)
    sig = {
        "device_id": "dev_phone",
        "kind": "next_alarm",
        "payload": {
            "next_alarm_at": datetime(2026, 11, 30, 7, 0, tzinfo=ISRAEL_TZ).isoformat(),
            "timezone": "Asia/Jerusalem",
        },
        "observed_at": now.isoformat(),
        "updated_at": now.isoformat(),
    }

    client = AsyncMock()
    client.get_health = AsyncMock(return_value={})
    client.declare_commands = AsyncMock()
    client.declare_apps = AsyncMock()
    client.get_signals = AsyncMock(return_value=[sig])

    on_signal = AsyncMock()
    on_sync = AsyncMock()
    router = JarvisAppInboundRouter(
        channel=AsyncMock(),
        client=client,
        on_message=AsyncMock(),
        confirmation_ui=AsyncMock(),
        on_device_signal=on_signal,
        on_signals_sync=on_sync,
    )

    await router._sync_signals()
    on_sync.assert_awaited_once_with([sig])

    # Route a live device_signal update through _signal_queue.
    await router._signal_queue.put(
        {
            "update_id": 1,
            "type": "device_signal",
            "device_id": "dev_phone",
            "kind": "next_alarm",
            "signal": None,
        }
    )
    loop_task = asyncio.create_task(router._signal_loop())
    await router._signal_queue.join()
    loop_task.cancel()
    with pytest.raises(asyncio.CancelledError):
        await loop_task

    on_signal.assert_awaited_once_with("dev_phone", "next_alarm", None)
