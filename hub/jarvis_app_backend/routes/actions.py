"""`POST /v1/actions` — a tap on a live interactive block.

The hub never resolves a block (architecture §5, §10 D13) — it validates the
tap against the block's *current* stored state and relays it to the agent as
a `bot_updates` row; the agent decides the outcome and PATCHes the block
later. So there are three checks here, and only one of them is generic:
staleness reads off the base envelope (`state is not None` means resolved,
for every kind that will ever exist); whether `action_id` names a real
affordance is per-kind — the reserved `confirm`/`cancel` for `confirmation`
and `submit` for `form`, neither of which declares actions of its own, and
whatever ids `card`/`buttons` actually declared; and whether the tap may carry
`values` at all, which only a `form` may. The lookup, all three checks and the
enqueue run inside one transaction, since `block_kind`, `callback_id` and
`values` on the enqueued update are stamped straight from the same row the
checks read — a second, later read could see a different state than the one
just validated, and `values` was checked against the very fields that row
declared.
"""

from __future__ import annotations

import sqlite3

from fastapi import APIRouter, Depends, Request, status
from starlette.concurrency import run_in_threadpool

from .. import db
from ..auth.dependencies import AuthContext, auth_conn, require_device
from ..bot.db import enqueue_action_update
from ..errors import ApiException
from ..messages.db import get_message_block, stamp_block_values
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


def _validate_form_values(block: dict, values: dict | None) -> None:
    """`values` must name every declared field and nothing else.

    Both halves are refusals rather than repairs. An **unknown** key is the same
    class of mistake as an undeclared `action_id` and gets the same answer. A
    **missing** one is refused because the alternative is worse than strictness:
    a field left empty travels as an explicit `null`, so the agent can tell
    *"seen and left blank"* from *"the app never sent it"* — and that only holds
    if absence is impossible. Accepting a partial body would collapse the two
    into one indistinguishable case, permanently.
    """
    declared = {field["field_id"] for row in block["payload"]["rows"] for field in row["fields"]}
    submitted = set(values or {})
    unknown = sorted(submitted - declared)
    if unknown:
        raise ApiException(
            422,
            "validation_error",
            f"Unknown field(s) for this form: {', '.join(f'`{f}`' for f in unknown)}.",
        )
    missing = sorted(declared - submitted)
    if missing:
        raise ApiException(
            422,
            "validation_error",
            f"Missing field(s) for this form: {', '.join(f'`{f}`' for f in missing)}. "
            "A field left empty is sent as `null`, never omitted.",
        )


def _has_outstanding_action(conn: sqlite3.Connection, message_id: int) -> bool:
    """Whether a tap on this block is already queued and not yet acked.

    **The check the client cannot make for itself.** A block resolves once, so
    one outstanding tap is the most that can ever be meaningful — but the
    device that sent it cannot tell a hub that never received it from a hub
    that received it and whose `202` was lost, since a request timeout looks
    identical from there. Both settle as a failure that correctly returns the
    card to live controls (architecture §4), so an ordinary retry is enough to
    send a second tap for one decision. Only the hub can arbitrate it, because
    only the hub holds the queue.

    **Without this the agent receives one decision twice** — already wrong, and
    unsurvivable once `values` are stored: whichever write lands last decides
    what the card displays, so the agent can act on the first submission while
    the block shows the second under the word `logged`.

    An acked update is deleted (`bot.db`), so presence *is* outstanding-ness
    and no `acked` column is needed. Matching on the payload's `message_id`
    rather than a column, for the same reason the queue stores payloads as
    JSON at all: `bot_updates` is one queue over several update shapes, and
    only an `action` carries a block to collide on.
    """
    row = conn.execute(
        """
        SELECT 1 FROM bot_updates
        WHERE type = 'action' AND json_extract(payload, '$.message_id') = ?
        LIMIT 1
        """,
        (message_id,),
    ).fetchone()
    return row is not None


def _validate_tap(block: dict, action_id: str, values: dict | None) -> None:
    """Two rules, and only one of them is about the tap's own kind.

    `values` belongs to a `form` and to nothing else, so a tap on any other kind
    carrying it is refused here rather than quietly relayed — that is the same
    strictness `extra="forbid"` gives a payload, applied to a field the request
    body cannot type on its own, since the body does not know the kind until
    this lookup does.
    """
    kind = block["kind"]
    if kind == "form":
        if action_id != "submit":
            raise ApiException(
                422,
                "validation_error",
                f"Unknown action `{action_id}` for a form.",
            )
        _validate_form_values(block, values)
        return
    if values is not None:
        raise ApiException(
            422,
            "validation_error",
            f"A `{kind}` block declares no fields, so this tap may carry no `values`.",
        )
    if kind == "confirmation":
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
            # **Resolved is checked first, and the order is load-bearing.** The two
            # overlap for real: an agent PATCHes and only acks its update on the
            # next poll, so a resolved block can still carry an unacked action.
            # Answering `already_pending` there would report a wait while holding
            # the actual outcome — and `already_resolved` carries that outcome in
            # `detail` precisely so the client can lock to it without a refetch.
            # Terminal truth beats transient truth.
            if block["state"] is not None:
                raise ApiException(
                    422,
                    "already_resolved",
                    "This block has already been resolved.",
                    detail={"state": block["state"]},
                )
            if _has_outstanding_action(conn, body.message_id):
                raise ApiException(
                    422,
                    "already_pending",
                    "A tap on this block is already awaiting the agent.",
                )
            _validate_tap(block, body.action_id, body.values)
            if body.values is not None:
                # In the same transaction as the enqueue below, from the dict
                # just validated — so the agent can never receive a tap whose
                # values were not stored, nor the reverse.
                stamp_block_values(conn, body.message_id, block, body.values)
            enqueue_action_update(
                conn,
                message_id=body.message_id,
                action_id=body.action_id,
                block_kind=block["kind"],
                callback_id=block["payload"].get("callback_id"),
                values=body.values,
            )

    await run_in_threadpool(_write)
    # Back on the loop: wake any agent hanging on GET /bot/v1/updates, the same
    # signal a client send already gives it.
    await request.app.state.update_notifier.notify()
