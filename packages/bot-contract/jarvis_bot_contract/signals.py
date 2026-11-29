"""Device signal wire models shared by hub and agent.

Signals are typed, timestamped snapshots of device-observed state (starting
with `next_alarm`). Every timestamp on the wire must be timezone-aware so
staleness and wake-window comparisons never depend on a host's local clock.
"""

from __future__ import annotations

from datetime import datetime
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator

SignalKind = Literal["next_alarm"]


def _require_aware(value: datetime | None) -> datetime | None:
    if value is not None and (value.tzinfo is None or value.utcoffset() is None):
        raise ValueError("Timestamp must include a timezone offset.")
    return value


class NextAlarmPayload(BaseModel):
    """Next scheduled system alarm reported by a device (`next_alarm_at=None` means no alarm set)."""

    model_config = ConfigDict(extra="forbid")

    next_alarm_at: datetime | None = None
    timezone: str = Field(min_length=1)

    @field_validator("next_alarm_at")
    @classmethod
    def _aware_next_alarm(cls, value: datetime | None) -> datetime | None:
        return _require_aware(value)


class DeviceSignal(BaseModel):
    """Latest stored signal snapshot for one `(device_id, kind)` pair."""

    model_config = ConfigDict(extra="forbid")

    device_id: str
    kind: SignalKind
    payload: NextAlarmPayload
    observed_at: datetime
    updated_at: datetime

    @field_validator("observed_at", "updated_at")
    @classmethod
    def _aware_timestamps(cls, value: datetime) -> datetime:
        checked = _require_aware(value)
        assert checked is not None
        return checked


class DeviceSignalsResponse(BaseModel):
    """Response body of `GET /bot/v1/signals`: all active devices' latest signals."""

    model_config = ConfigDict(extra="forbid")

    signals: list[DeviceSignal]
