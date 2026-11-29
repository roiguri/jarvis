"""SQLite persistence for `device_signals`.

Upserts and deletes enqueue `bot_updates` inside the same transaction so the
stored snapshot and the agent's update stream never drift apart. An unchanged
payload still refreshes `observed_at` and `updated_at` in SQLite but skips
enqueuing a redundant `bot_updates` row.
"""

from __future__ import annotations

import json
import sqlite3
from datetime import UTC, datetime

from .. import db
from ..bot.db import enqueue_device_signal_update
from .models import DeviceSignal, NextAlarmPayload, SignalKind


def _iso_utc(dt: datetime) -> str:
    return dt.astimezone(UTC).isoformat(timespec="microseconds").replace("+00:00", "Z")


def _signal_from_row(row: sqlite3.Row) -> DeviceSignal:
    return DeviceSignal(
        device_id=row["device_id"],
        kind=row["kind"],
        payload=NextAlarmPayload.model_validate_json(row["payload"]),
        observed_at=datetime.fromisoformat(row["observed_at"]),
        updated_at=datetime.fromisoformat(row["updated_at"]),
    )


def _canonical_payload_json(payload: NextAlarmPayload) -> str:
    data = {
        "next_alarm_at": _iso_utc(payload.next_alarm_at)
        if payload.next_alarm_at is not None
        else None,
        "timezone": payload.timezone,
    }
    return json.dumps(data, sort_keys=True, separators=(",", ":"))


def upsert_signal(
    conn: sqlite3.Connection,
    *,
    device_id: str,
    kind: SignalKind,
    payload: NextAlarmPayload,
    observed_at: datetime,
) -> tuple[DeviceSignal, bool]:
    """Insert or update `(device_id, kind)`.

    Returns `(signal, enqueued)` where `enqueued` is True iff the payload
    changed (or this is a new row) and a `device_signal` update was queued.
    """
    now = datetime.now(UTC)
    payload_json = _canonical_payload_json(payload)
    observed_iso = _iso_utc(observed_at)
    updated_iso = _iso_utc(now)

    with db.transaction(conn):
        existing = conn.execute(
            "SELECT payload FROM device_signals WHERE device_id = ? AND kind = ?",
            (device_id, kind),
        ).fetchone()

        changed = existing is None or existing["payload"] != payload_json

        conn.execute(
            """
            INSERT INTO device_signals (device_id, kind, payload, observed_at, updated_at)
            VALUES (?, ?, ?, ?, ?)
            ON CONFLICT(device_id, kind) DO UPDATE SET
                payload = excluded.payload,
                observed_at = excluded.observed_at,
                updated_at = excluded.updated_at
            """,
            (device_id, kind, payload_json, observed_iso, updated_iso),
        )

        signal = DeviceSignal(
            device_id=device_id,
            kind=kind,
            payload=NextAlarmPayload.model_validate_json(payload_json),
            observed_at=datetime.fromisoformat(observed_iso),
            updated_at=datetime.fromisoformat(updated_iso),
        )
        if changed:
            enqueue_device_signal_update(conn, device_id=device_id, kind=kind, signal=signal)

    return signal, changed


def delete_signal(conn: sqlite3.Connection, *, device_id: str, kind: SignalKind) -> bool:
    """Remove `(device_id, kind)`. Returns True iff a row existed and an update was queued."""
    with db.transaction(conn):
        cur = conn.execute(
            "DELETE FROM device_signals WHERE device_id = ? AND kind = ?",
            (device_id, kind),
        )
        deleted = cur.rowcount > 0
        if deleted:
            enqueue_device_signal_update(conn, device_id=device_id, kind=kind, signal=None)
    return deleted


def list_active_signals(conn: sqlite3.Connection) -> list[DeviceSignal]:
    """Return latest signals for all non-revoked devices, ordered deterministically."""
    rows = conn.execute(
        """
        SELECT s.device_id, s.kind, s.payload, s.observed_at, s.updated_at
        FROM device_signals s
        JOIN devices d ON d.device_id = s.device_id
        WHERE d.revoked_at IS NULL
        ORDER BY s.kind ASC, s.updated_at DESC, s.device_id ASC
        """
    ).fetchall()
    return [_signal_from_row(row) for row in rows]
