"""Queries over the `bot_updates` queue.

The offset is the whole ack protocol (architecture §5). A poll at `offset=N`:

1. stamps `delivered_at` on the messages whose updates sit below N (the ack
   receipt the client reads as ✓✓);
2. deletes those updates (acked ⇒ gone; there is no `acked` column, and §7
   accepts that a crash between ack and turn loses the update);
3. returns the batch still at or above N.

The delete is what keeps a re-poll from re-delivering: once an update is acked
it is gone, so the next poll never sees it again (the `delivered_at IS NULL`
guard in `stamp_delivered` is a second, independent safety, not the mechanism).
Steps 1–2 are one transaction, so an ack and its deletes commit together;
`fetch_and_ack` runs them off the event loop (its caller wraps it in a
threadpool), then publishes `message_updated` for the newly-stamped rows back
on the loop, where the event hub may be touched.
"""

from __future__ import annotations

import json
import sqlite3

from .. import db
from ..messages.db import get_message, message_from_row, stamp_delivered
from ..messages.models import Message
from ..signals.models import DeviceSignal, SignalKind


def enqueue_message_update(conn: sqlite3.Connection, message_row: sqlite3.Row) -> int:
    """Queue a client message for the agent, returning the new `update_id`.

    Called inside the *same* transaction as the message insert (see the send
    route), so a message and its update commit together — never one without the
    other. The payload freezes `message` as stored (never rewriting `text`) and,
    when the message is a reply, attaches the full original `Message` as
    `reply_to_message` (one level deep) so the agent gets every attachment id,
    the full text, `created_at`, blocks and `meta.source`.
    """
    message = message_from_row(conn, message_row)
    reply_to_message: Message | None = None
    if message.meta.reply_to is not None:
        original = get_message(conn, message.meta.reply_to.id)
        if original is not None:
            reply_to_message = message_from_row(conn, original)
    payload = json.dumps(
        {
            "message": message.model_dump(mode="json"),
            "reply_to_message": (
                reply_to_message.model_dump(mode="json") if reply_to_message is not None else None
            ),
        }
    )
    cur = conn.execute(
        "INSERT INTO bot_updates (type, payload) VALUES (?, ?)", ("message", payload)
    )
    assert cur.lastrowid is not None
    return cur.lastrowid


def enqueue_action_update(
    conn: sqlite3.Connection,
    *,
    message_id: int,
    action_id: str,
    block_kind: str,
    callback_id: str | None,
    values: dict[str, str | int | float | None] | None = None,
) -> int:
    """Queue a validated tap for the agent, returning the new `update_id`.

    Called inside the *same* transaction as the current-block-state lookup
    that validated the tap (`routes/actions.py`), so `block_kind`,
    `callback_id` and `values` are stamped from that lookup rather than a
    second, possibly stale read — `values` was checked against the very fields
    that lookup returned, and a re-read could disagree with what was validated.

    `fetch_and_ack`'s ack-stamp path filters `type = 'message'`, so an
    `"action"` row here is acked and deleted like any other update but never
    mistaken for a message delivery.
    """
    payload = json.dumps(
        {
            "message_id": message_id,
            "action_id": action_id,
            "block_kind": block_kind,
            "callback_id": callback_id,
            "values": values,
        }
    )
    cur = conn.execute("INSERT INTO bot_updates (type, payload) VALUES (?, ?)", ("action", payload))
    assert cur.lastrowid is not None
    return cur.lastrowid


def enqueue_app_query_update(
    conn: sqlite3.Connection,
    *,
    query_id: str,
    ns: str,
    entry_id: str,
    params: dict[str, str],
) -> int:
    """Queue an app data request for the agent, returning the new `update_id`.

    Rides this queue rather than a side channel because the offset *is* the ack
    protocol: one integer over one id space, so a second queue with its own
    counter would either collide with these ids or break the rule that a poll
    acks everything below it.

    The consequence to be clear-eyed about is that this row is durable while the
    request waiting on it is not — it lives in the hub's memory and dies with a
    restart or a timeout. So the agent can fetch a question nobody is waiting
    for any more; the `results` call for it is refused, which costs the agent a
    wasted read and nothing else.
    """
    payload = json.dumps({"query_id": query_id, "ns": ns, "entry_id": entry_id, "params": params})
    cur = conn.execute(
        "INSERT INTO bot_updates (type, payload) VALUES (?, ?)", ("app_query", payload)
    )
    assert cur.lastrowid is not None
    return cur.lastrowid


def enqueue_device_signal_update(
    conn: sqlite3.Connection,
    *,
    device_id: str,
    kind: SignalKind,
    signal: DeviceSignal | None,
) -> int:
    """Queue a device signal change (or clear, when `signal` is None) for the agent.

    Called inside the same transaction as the `device_signals` write/delete so
    the stored snapshot and the agent's update stream commit together.
    """
    payload = json.dumps(
        {
            "device_id": device_id,
            "kind": kind,
            "signal": signal.model_dump(mode="json") if signal is not None else None,
        }
    )
    cur = conn.execute(
        "INSERT INTO bot_updates (type, payload) VALUES (?, ?)", ("device_signal", payload)
    )
    assert cur.lastrowid is not None
    return cur.lastrowid


def enqueue_live_session_update(
    conn: sqlite3.Connection,
    *,
    session_id: str,
    voice: str | None = None,
    call_id: str | None = None,
    mode: str | None = None,
) -> int:
    """Queue a client Live voice session request for the agent to attach via WS."""
    payload = json.dumps(
        {"session_id": session_id, "voice": voice, "call_id": call_id, "mode": mode}
    )
    cur = conn.execute(
        "INSERT INTO bot_updates (type, payload) VALUES (?, ?)",
        ("live_session_requested", payload),
    )
    assert cur.lastrowid is not None
    return cur.lastrowid


def fetch_and_ack(conn: sqlite3.Connection, offset: int) -> tuple[list[Message], list[sqlite3.Row]]:
    """Ack everything below `offset`, then return the batch at or above it.

    Returns `(newly_stamped_messages, updates)`: the messages this poll freshly
    stamped `delivered_at` on (for the caller to publish `message_updated`),
    already built into wire envelopes here — building one reads the
    attachments table, so it must happen inside this function's transaction,
    off the event loop, rather than in the route after this returns. `updates`
    are the raw rows to hand back to the agent. A poll at `offset=0` acks
    nothing and returns everything.
    """
    with db.transaction(conn):
        # The messages being acked — read their ids off the frozen payloads
        # before the delete removes them.
        acked = conn.execute(
            "SELECT payload FROM bot_updates WHERE id < ? AND type = 'message'", (offset,)
        ).fetchall()
        newly_stamped: list[Message] = []
        for r in acked:
            message_id = json.loads(r["payload"])["message"]["id"]
            stamped = stamp_delivered(conn, message_id)
            if stamped is not None:
                newly_stamped.append(message_from_row(conn, stamped))

        conn.execute("DELETE FROM bot_updates WHERE id < ?", (offset,))

        updates = conn.execute(
            "SELECT * FROM bot_updates WHERE id >= ? ORDER BY id ASC", (offset,)
        ).fetchall()

    return newly_stamped, updates
