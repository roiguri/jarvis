"""The bot API (`Bearer <AGENT_TOKEN>`, architecture §5) — the agent-facing
surface.

`GET /bot/v1/updates` is the agent's long-poll: it hands back whatever is queued
and, when the queue is empty, hangs up to `timeout` seconds for one to arrive
rather than returning empty at once. The offset *is* the ack: polling past an
update stamps `delivered_at` on its message and emits `message_updated`, which
is what drives the client's ✓✓. The agent opts into nothing — the poll it
already makes is the signal.

The wait is a real `await` on the shared `UpdateNotifier`, so it yields the one
event loop the whole hub runs on (§4); a busy-wait here would freeze every SSE
stream and every other request at once.
"""

from __future__ import annotations

import asyncio
import sqlite3

from fastapi import APIRouter, Depends, Query, Request, status
from starlette.concurrency import run_in_threadpool

from ..auth.agent import require_agent
from ..auth.dependencies import auth_conn
from ..bot import db as bot_db
from ..bot.models import BotEvent, BotPatchRequest, BotSendRequest, BotUpdate
from ..commands import Command
from ..errors import ApiException
from ..messages.db import insert_message, message_from_row, update_message_blocks
from ..messages.models import Message

router = APIRouter()


@router.get("/updates", response_model=list[BotUpdate])
async def get_updates(
    request: Request,
    offset: int = Query(default=0, ge=0),
    timeout: float = Query(default=25.0, ge=0),
    _: None = Depends(require_agent),
    conn: sqlite3.Connection = Depends(auth_conn),
) -> list[BotUpdate]:
    hub = request.app.state.event_hub
    notifier = request.app.state.update_notifier
    loop = asyncio.get_running_loop()
    deadline = loop.time() + timeout

    while True:
        # Read the notify sequence BEFORE the queue check, so a send that lands
        # while we are off in the threadpool is not missed when we come to wait.
        seq = notifier.sequence()

        # The stamp/delete/select touch SQLite and can wait on the write lock,
        # so they run off the loop — same discipline as every DB handler (§4).
        newly_stamped, updates = await run_in_threadpool(bot_db.fetch_and_ack, conn, offset)

        # Back on the loop, the one place the event hub may be touched: each
        # message this poll acked gets its delivered_at receipt as a
        # message_updated. `fetch_and_ack` already built these off the loop.
        for msg in newly_stamped:
            hub.publish(
                {"id": msg.id, "type": "message_updated", "data": msg.model_dump(mode="json")}
            )

        if updates:
            return [
                BotUpdate(
                    update_id=row["id"],
                    type=row["type"],
                    message=Message.model_validate_json(row["payload"]),
                )
                for row in updates
            ]

        remaining = deadline - loop.time()
        if remaining <= 0:
            return []
        await notifier.wait(seq, remaining)


@router.post("/messages", response_model=Message, status_code=status.HTTP_201_CREATED)
async def bot_send(
    body: BotSendRequest,
    request: Request,
    _: None = Depends(require_agent),
    conn: sqlite3.Connection = Depends(auth_conn),
) -> Message:
    def _write() -> Message:
        row = insert_message(
            conn,
            client_msg_id=None,
            role="assistant",
            text=body.text,
            blocks=[b.model_dump(mode="json") for b in body.blocks] if body.blocks else None,
            meta=body.meta.model_dump(),
            client_ts=None,
        )
        # Reads the attachments table (always empty for an agent message
        # today — nothing yet lets the agent upload one), so it belongs in
        # here, off the loop, same as the row fetch above it.
        return message_from_row(conn, row)

    message = await run_in_threadpool(_write)
    # Back on the loop: the agent's message reaches the phone as a
    # message_created, the same event a client send publishes. It is not
    # enqueued as a bot_update — the agent wrote it; it does not poll for it.
    request.app.state.event_hub.publish(
        {"id": message.id, "type": "message_created", "data": message.model_dump(mode="json")}
    )
    return message


@router.patch("/messages/{message_id}", response_model=Message)
async def bot_patch(
    message_id: int,
    body: BotPatchRequest,
    request: Request,
    _: None = Depends(require_agent),
    conn: sqlite3.Connection = Depends(auth_conn),
) -> Message:
    blocks = [b.model_dump(mode="json") for b in body.blocks]

    def _write() -> Message | None:
        row = update_message_blocks(conn, message_id, blocks)
        return message_from_row(conn, row) if row is not None else None

    message = await run_in_threadpool(_write)
    if message is None:
        raise ApiException(404, "not_found", "No such message.")
    request.app.state.event_hub.publish(
        {"id": message.id, "type": "message_updated", "data": message.model_dump(mode="json")}
    )
    return message


@router.post("/events", status_code=status.HTTP_204_NO_CONTENT)
async def bot_event(
    body: BotEvent,
    request: Request,
    _: None = Depends(require_agent),
) -> None:
    # Ephemeral: fanned to connected client streams and never persisted, so there
    # is no DB work and no threadpool — just a publish on the loop. The event has
    # no "id" key, so the stream frames it without an id: line (no cursor).
    request.app.state.event_hub.publish({"type": body.type, "data": body.data})


@router.post("/commands", status_code=status.HTTP_204_NO_CONTENT)
async def declare_commands(
    commands: list[Command],
    request: Request,
    _: None = Depends(require_agent),
) -> None:
    # Replaces the whole menu: the agent posts its full command set, and a later
    # declaration supersedes this one.
    request.app.state.command_registry.declare(commands)
