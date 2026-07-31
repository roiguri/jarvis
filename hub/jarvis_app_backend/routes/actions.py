"""`POST /v1/actions` — a tap on a live interactive block.

The hub never resolves a block (architecture §5, §10 D13) — it validates the
tap against the block's *current* stored state and relays it to the agent as
a `bot_updates` row; the agent decides the outcome and PATCHes the block
later. So there are two checks here, and only one of them is generic:
staleness reads off the base envelope (`state is not None` means resolved,
for every kind that will ever exist); whether `action_id` names a real
affordance is per-kind — the reserved `confirm`/`cancel` for `confirmation`,
since it declares none of its own, and whatever ids `card`/`buttons` actually
declared. The lookup, both checks and the enqueue run inside one transaction,
since `block_kind`/`callback_id` on the enqueued update are stamped straight
from the same row the checks read — a second, later read could see a
different state than the one just validated.
"""

from __future__ import annotations

import sqlite3

from fastapi import APIRouter, Depends, Request, status
from starlette.concurrency import run_in_threadpool

from .. import db
from ..auth.dependencies import AuthContext, auth_conn, require_device
from ..bot.db import enqueue_action_update
from ..errors import ApiException
from ..messages.db import get_message_block
from ..messages.models import ActionRequest

router = APIRouter()


def _declared_action_ids(block: dict) -> set[str]:
    """The affordances a `card`/`buttons` block actually declared. Empty for
    every other kind: `confirmation`'s two outcomes are reserved rather than
    declared (checked separately below), and `form` declares none at all."""
    payload = block["payload"]
    if block["kind"] == "card":
        return {a["action_id"] for a in payload["actions"]}
    if block["kind"] == "buttons":
        return {a["action_id"] for a in payload["options"]}
    return set()


def _validate_tap(block: dict, action_id: str) -> None:
    if block["kind"] == "confirmation":
        if action_id not in ("confirm", "cancel"):
            raise ApiException(
                422,
                "validation_error",
                f"Unknown action `{action_id}` for a confirmation.",
            )
        return
    if action_id not in _declared_action_ids(block):
        raise ApiException(422, "validation_error", f"Unknown action `{action_id}`.")


@router.post("/actions", status_code=status.HTTP_202_ACCEPTED)
async def post_action(
    body: ActionRequest,
    request: Request,
    _: AuthContext = Depends(require_device),
    conn: sqlite3.Connection = Depends(auth_conn),
) -> None:
    def _write() -> None:
        with db.transaction(conn):
            block = get_message_block(conn, body.message_id)
            if block is None:
                raise ApiException(404, "not_found", "No such message, or it carries no block.")
            if block["state"] is not None:
                # Carries the resolved state so the client can lock to the
                # right outcome without a refetch.
                raise ApiException(
                    422,
                    "already_resolved",
                    "This block has already been resolved.",
                    detail={"state": block["state"]},
                )
            _validate_tap(block, body.action_id)
            enqueue_action_update(
                conn,
                message_id=body.message_id,
                action_id=body.action_id,
                block_kind=block["kind"],
                callback_id=block["payload"].get("callback_id"),
            )

    await run_in_threadpool(_write)
    # Back on the loop: wake any agent hanging on GET /bot/v1/updates, the same
    # signal a client send already gives it.
    await request.app.state.update_notifier.notify()
