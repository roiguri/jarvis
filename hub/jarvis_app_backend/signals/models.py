"""Client-facing device signal wire models (`/v1/signals/*`).

`DeviceSignal` and `NextAlarmPayload` are shared with `/bot/v1/*` via
`jarvis_bot_contract` and registered on the client contract here alongside
`PutSignalRequest`.
"""

from __future__ import annotations

from datetime import datetime

from jarvis_bot_contract import (
    DeviceSignal,
    DeviceSignalsResponse,
    NextAlarmPayload,
    SignalKind,
)
from pydantic import BaseModel, ConfigDict, field_validator

from ..contract import contract_model

contract_model(NextAlarmPayload)
contract_model(DeviceSignal)


@contract_model
class PutSignalRequest(BaseModel):
    """Body of `PUT /v1/signals/{kind}`. The device comes from the bearer token."""

    model_config = ConfigDict(extra="forbid")

    payload: NextAlarmPayload
    observed_at: datetime

    @field_validator("observed_at")
    @classmethod
    def _aware_observed_at(cls, value: datetime) -> datetime:
        if value.tzinfo is None or value.utcoffset() is None:
            raise ValueError("Timestamp must include a timezone offset.")
        return value


__all__ = [
    "DeviceSignal",
    "DeviceSignalsResponse",
    "NextAlarmPayload",
    "PutSignalRequest",
    "SignalKind",
]
