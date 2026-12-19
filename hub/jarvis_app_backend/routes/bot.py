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

`POST`/`GET /bot/v1/attachments` let the agent upload and re-fetch bytes under
this same bearer, reusing `routes/attachments.py`'s streaming core rather than
a second copy of it (§4 still applies: nothing here buffers or blocks either).
"""

from __future__ import annotations

import asyncio
import contextlib
import json
import logging
import sqlite3
import threading

from fastapi import APIRouter, Depends, File, Form, Query, Request, UploadFile, status
from fastapi.responses import FileResponse
from starlette.concurrency import run_in_threadpool

from .. import db
from ..apps.models import AppManifests, AppQueryResult
from ..attachments.db import get_attachments_by_ids, link_attachments_to_message
from ..attachments.models import Attachment
from ..auth.agent import require_agent
from ..auth.dependencies import auth_conn
from ..bot import db as bot_db
from ..bot.models import (
    ActionUpdate,
    AppQueryUpdate,
    BotEvent,
    BotPatchRequest,
    BotSendRequest,
    BotUpdate,
    DeviceSignalUpdate,
    LiveSessionRequestedUpdate,
    MessageUpdate,
)
from ..commands import Command
from ..config import load_config
from ..errors import ApiException
from ..messages.db import (
    find_message_by_client_request,
    insert_message,
    message_from_row,
    stamp_delivered,
    update_message_blocks,
)
from ..messages.models import Block, FormBlock, Message
from ..push.notify import notify_new_message
from ..signals.db import list_active_signals
from ..signals.models import DeviceSignalsResponse
from .attachments import download_attachment_core, upload_attachment_core

router = APIRouter()
_log = logging.getLogger(__name__)


def _forget_push_task(app, task: asyncio.Task[None]) -> None:
    """`app.state.push_tasks` is the only strong reference keeping a
    scheduled notify alive; drop it here, once the task is actually done,
    and surface anything it raised — an exception on a task nobody ever
    awaits is otherwise dropped in silence rather than raised anywhere."""
    app.state.push_tasks.discard(task)
    if not task.cancelled() and (exc := task.exception()) is not None:
        _log.error("push: notify task failed", exc_info=exc)


def _validate_bot_attachment_ids(
    conn: sqlite3.Connection,
    attachment_ids: list[str],
    *,
    allow_device_owned: bool = False,
) -> None:
    """Mirrors `routes.messages._validate_attachment_ids`, scoped to the
    agent's own uploads rather than a device's: a bot-uploaded row's
    `device_id` is `None` (the agent authenticates as one static credential,
    not a per-row identity — see `schema.sql`'s comment on `attachments`), so
    "belongs to the caller" here means the row was never claimed by a
    device's own upload.

    When `allow_device_owned` is True (strictly for `role="user"` messages
    with `meta.source="live"`), the agent may link an attachment uploaded by
    the owner's device via `POST /v1/attachments` during a Live call.
    """
    by_id = {row["id"]: row for row in get_attachments_by_ids(conn, attachment_ids)}
    for attachment_id in attachment_ids:
        row = by_id.get(attachment_id)
        if row is None:
            raise ApiException(422, "validation_error", f"Unknown attachment `{attachment_id}`.")
        if row["device_id"] is not None:
            if not allow_device_owned:
                raise ApiException(
                    422,
                    "validation_error",
                    f"Attachment `{attachment_id}` does not belong to the agent.",
                )
            if row["message_id"] is not None:
                raise ApiException(
                    422,
                    "validation_error",
                    f"Attachment `{attachment_id}` is already linked to a message.",
                )


async def _fetch_and_ack_uncancellable(
    conn: sqlite3.Connection, offset: int, loop: asyncio.AbstractEventLoop
) -> tuple[list[Message], list[sqlite3.Row]]:
    """`fetch_and_ack`, dispatched to the threadpool, with a guarantee the
    worker has actually finished with `conn` before this returns — even if
    the wait for it is cancelled.

    Cancelling the coroutine awaiting a dispatched threadpool call cancels
    the `Future` it is suspended on; it does not stop the worker thread or
    wait for it, and the thread keeps running against `conn` regardless. Let
    that cancellation propagate immediately and `conn`'s owner (`auth_conn`)
    can close it while the worker is still mid-statement on it — the defect
    this exists to close. `done` is set by the worker itself once it is
    truly finished, success or exception, so it is the one signal that means
    "the thread is done with `conn`" rather than merely "we stopped waiting
    on it"; retrying the wait on a repeat cancellation is what makes that
    guarantee hold regardless of how many times this call is cancelled.
    """
    done = asyncio.Event()
    outcome: dict[str, object] = {}
    # Whether the worker has begun, decided under one lock by whichever of the worker and a
    # cancellation gets there first. A cancelled `await` also cancels the future the threadpool
    # will resolve, and a worker thread that has not yet picked the job up then *skips it* —
    # `_run` never executes, so `done` is never set. Waiting on `done` in that case waits forever,
    # and the hung task takes whatever awaits it with it (a graceful shutdown, a test teardown).
    # Skipped and started are the two outcomes, and only "started" means `conn` is in use.
    claim = threading.Lock()
    state = {"started": False, "stood_down": False}

    def _run() -> None:
        with claim:
            if state["stood_down"]:
                return  # cancelled before starting: `conn` is untouched and nobody is waiting
            state["started"] = True
        try:
            outcome["result"] = bot_db.fetch_and_ack(conn, offset)
        except BaseException as exc:  # re-raised below, once the loop is safe to resume on
            outcome["exc"] = exc
        finally:
            # Suppressed: if the loop is already closed, this raises instead of
            # scheduling, and there would be nobody left to set `done` — but
            # also nobody left waiting on it, since that wait can only happen
            # on this same loop.
            with contextlib.suppress(RuntimeError):
                loop.call_soon_threadsafe(done.set)

    try:
        await run_in_threadpool(_run)
    except asyncio.CancelledError:
        with claim:
            started = state["started"]
            if not started:
                # Never began, and never will: the worker will find this and return.
                state["stood_down"] = True
        # No timeout here, deliberately: cancelling again — as a graceful
        # shutdown's `.cancel()` does, without then waiting — just repeats
        # this loop rather than giving up, so how long it takes is unbounded,
        # including by ordinary SQLite write-lock contention. Bailing out
        # early has no safe form once the worker has started: it would hand
        # `conn` back to `auth_conn`'s `finally` while the worker is still
        # inside it, which is the crash this function exists to prevent.
        while started and not done.is_set():
            with contextlib.suppress(asyncio.CancelledError):
                await done.wait()
        raise

    if "exc" in outcome:
        raise outcome["exc"]  # type: ignore[misc]
    return outcome["result"]  # type: ignore[return-value]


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
        newly_stamped, updates = await _fetch_and_ack_uncancellable(conn, offset, loop)

        # Back on the loop, the one place the event hub may be touched: each
        # message this poll acked gets its delivered_at receipt as a
        # message_updated. `fetch_and_ack` already built these off the loop.
        for msg in newly_stamped:
            hub.publish(
                {"id": msg.id, "type": "message_updated", "data": msg.model_dump(mode="json")}
            )

        if updates:
            result: list[BotUpdate] = []
            for row in updates:
                # Dispatched by name rather than "message, else action": each
                # queued type has its own payload shape, so a row whose type is
                # not handled here must raise rather than be forced into the
                # last branch's model.
                if row["type"] == "message":
                    result.append(
                        MessageUpdate(
                            update_id=row["id"],
                            type="message",
                            **json.loads(row["payload"]),
                        )
                    )
                elif row["type"] == "action":
                    result.append(
                        ActionUpdate(
                            update_id=row["id"], type="action", **json.loads(row["payload"])
                        )
                    )
                elif row["type"] == "app_query":
                    result.append(
                        AppQueryUpdate(
                            update_id=row["id"], type="app_query", **json.loads(row["payload"])
                        )
                    )
                elif row["type"] == "device_signal":
                    result.append(
                        DeviceSignalUpdate(
                            update_id=row["id"],
                            type="device_signal",
                            **json.loads(row["payload"]),
                        )
                    )
                elif row["type"] == "live_session_requested":
                    result.append(
                        LiveSessionRequestedUpdate(
                            update_id=row["id"],
                            type="live_session_requested",
                            **json.loads(row["payload"]),
                        )
                    )
                else:
                    raise RuntimeError(f"unknown queued update type {row['type']!r}")
            return result

        remaining = deadline - loop.time()
        if remaining <= 0:
            return []
        await notifier.wait(seq, remaining)


def _refuse_client_authored_fields(blocks: list[Block] | None) -> None:
    """A `form`'s `values` is the user's submission, and an agent may not write it.

    **Not tidiness — this is what makes the field mean anything.** `values` is
    evidence of what was typed into a form, and evidence the agent can author
    is not evidence: without this an agent could send a form already stamped
    with a submission that never happened, and a client would render those
    numbers under the word `logged`. The block union validates structurally on
    the way in and cannot tell which direction a block is travelling, so the
    refusal has to live on the route that knows.

    **Refused rather than stripped**, for the same reason an unknown
    `action_id` is refused: silently dropping a field the caller meant to set
    tells them it worked. Its own code rather than `validation_error`, because
    the mistake is not a malformed payload — the field exists and is simply not
    the agent's to write, which is a different thing to explain.
    """
    for block in blocks or []:
        if isinstance(block, FormBlock) and block.values is not None:
            raise ApiException(
                422,
                "client_authored_field",
                "`values` records what a user submitted and is set by the hub on a tap, never on send.",
            )


@router.post("/messages", response_model=Message, status_code=status.HTTP_201_CREATED)
async def bot_send(
    body: BotSendRequest,
    request: Request,
    _: None = Depends(require_agent),
    conn: sqlite3.Connection = Depends(auth_conn),
) -> Message:
    cfg = load_config()
    if len(body.attachment_ids) > cfg.attachment_count_cap:
        raise ApiException(
            422,
            "validation_error",
            f"A message may carry at most {cfg.attachment_count_cap} attachments.",
        )
    _refuse_client_authored_fields(body.blocks)

    def _write() -> tuple[Message, bool]:
        with db.transaction(conn):
            if body.client_msg_id is not None:
                existing = find_message_by_client_request(conn, body.client_msg_id)
                if existing is not None:
                    return message_from_row(conn, existing), False
            if body.attachment_ids:
                _validate_bot_attachment_ids(
                    conn,
                    body.attachment_ids,
                    allow_device_owned=(body.role == "user" and body.meta.source == "live"),
                )
            row = insert_message(
                conn,
                client_msg_id=body.client_msg_id,
                role=body.role,
                text=body.text,
                blocks=[b.model_dump(mode="json") for b in body.blocks] if body.blocks else None,
                meta=body.meta.model_dump(),
                client_ts=None,
            )
            if body.role == "user":
                # Live user transcripts are already seen by the agent; stamp
                # `delivered_at` immediately so the client renders ✓✓ instead
                # of a permanent single check.
                stamped = stamp_delivered(conn, row["id"])
                if stamped is not None:
                    row = stamped
            if body.attachment_ids:
                link_attachments_to_message(conn, body.attachment_ids, row["id"])
            # Reads the attachments table, so it belongs in here, off the
            # loop, same as the row fetch and the link call above it.
            return message_from_row(conn, row), True

    message, is_new = await run_in_threadpool(_write)
    if is_new:
        # Back on the loop: the agent's message reaches the phone as a
        # message_created, the same event a client send publishes. It is not
        # enqueued as a bot_update — the agent wrote it; it does not poll for it.
        request.app.state.event_hub.publish(
            {"id": message.id, "type": "message_created", "data": message.model_dump(mode="json")}
        )
        # Scheduled, never awaited: the agent's POST must return the moment its
        # own write is durable, not wait on a push send that may be slow or down.
        # `notify_new_message` declines `role: "user"` and `meta.source: "live"`
        # messages on its own, so Live transcripts never trigger a push tickle.
        task = asyncio.create_task(notify_new_message(request.app, message))
        request.app.state.push_tasks.add(task)
        task.add_done_callback(lambda t: _forget_push_task(request.app, t))
    return message


@router.patch("/messages/{message_id}", response_model=Message)
async def bot_patch(
    message_id: int,
    body: BotPatchRequest,
    request: Request,
    _: None = Depends(require_agent),
    conn: sqlite3.Connection = Depends(auth_conn),
) -> Message:
    """A guard-violating PATCH (an already-resolved block asked to change, an
    out-of-vocabulary `state`, a message with none) is refused by
    `update_message_blocks` itself, as an `ApiException` raised from inside
    `_write` — `run_in_threadpool` propagates it here unchanged, same as a
    stale tap in `routes/actions.py`, so the only case this handler checks
    for itself is the plain 404."""

    def _write() -> Message | None:
        row = update_message_blocks(conn, message_id, body.state)
        return message_from_row(conn, row) if row is not None else None

    message = await run_in_threadpool(_write)
    if message is None:
        raise ApiException(404, "not_found", "No such message.")
    request.app.state.event_hub.publish(
        {"id": message.id, "type": "message_updated", "data": message.model_dump(mode="json")}
    )
    return message


@router.post("/attachments", response_model=Attachment, status_code=status.HTTP_201_CREATED)
async def bot_upload_attachment(
    file: UploadFile = File(...),
    duration_ms: int | None = Form(default=None),
    width: int | None = Form(default=None),
    height: int | None = Form(default=None),
    blur_preview: str | None = Form(default=None),
    _: None = Depends(require_agent),
    conn: sqlite3.Connection = Depends(auth_conn),
) -> Attachment:
    # `device_id=None`: this row is not any device's — see
    # `_validate_bot_attachment_ids` for what that means at send time.
    return await upload_attachment_core(
        file=file,
        duration_ms=duration_ms,
        width=width,
        height=height,
        blur_preview=blur_preview,
        device_id=None,
        conn=conn,
    )


@router.get("/attachments/{attachment_id}")
async def bot_download_attachment(
    attachment_id: str,
    _: None = Depends(require_agent),
    conn: sqlite3.Connection = Depends(auth_conn),
) -> FileResponse:
    # Same permissive fetch as the device route: a valid agent token and a
    # known id is enough, regardless of who uploaded it — the agent may need
    # to re-read an attachment a device sent (Track B's inbound-media path),
    # not only ones it uploaded itself.
    return await download_attachment_core(attachment_id, conn)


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


@router.post("/apps", status_code=status.HTTP_204_NO_CONTENT)
async def declare_apps(
    apps: AppManifests,
    request: Request,
    _: None = Depends(require_agent),
) -> None:
    # Replaces the whole set, like the command menu above. The registry is held
    # in memory only, so an agent that declares once and never reconnects leaves
    # nothing behind a restart — re-declaring on every connect is what keeps the
    # client's list true.
    request.app.state.app_registry.declare(apps)


@router.post("/apps/{query_id}/results", status_code=status.HTTP_204_NO_CONTENT)
async def post_app_query_results(
    query_id: str,
    body: AppQueryResult,
    request: Request,
    _: None = Depends(require_agent),
) -> None:
    # Refused rather than absorbed when nobody is waiting: the id was never
    # issued, was already answered, or its request has since timed out or hung
    # up. An agent told its answer landed when it did not would have no way to
    # tell a delivered result from a discarded one.
    delivered = request.app.state.query_relay.resolve(query_id, body)
    if not delivered:
        raise ApiException(
            404,
            "unknown_query",
            "No query is waiting for that id — it may have timed out.",
        )


@router.get("/signals", response_model=DeviceSignalsResponse)
async def get_signals(
    _: None = Depends(require_agent),
    conn: sqlite3.Connection = Depends(auth_conn),
) -> DeviceSignalsResponse:
    """Return the latest device signals across all non-revoked devices."""
    signals = await run_in_threadpool(list_active_signals, conn)
    return DeviceSignalsResponse(signals=signals)
