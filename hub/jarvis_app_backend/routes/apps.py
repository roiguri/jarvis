"""`GET /v1/apps` — the apps the agent declared (architecture §5) — and the
query route that asks one of them for data.

Returns whatever the agent last posted to `POST /bot/v1/apps`, and an empty list
until it declares — the apps are the agent's, never the hub's, so there is
nothing to show before one connects (honest UX §7b).

A query is a relay, not a lookup: the hub holds none of an app's data and cannot
call the agent for it, so the request parks while the question rides the queue
the agent is already polling. Everything the hub can decide on its own — that
the app exists, that the entry does, that the verb and the parameter names match
what was declared — is decided before anything is enqueued, so a request that
was never going to work fails at once rather than after a round-trip.
"""

from __future__ import annotations

import sqlite3

from fastapi import APIRouter, Depends, Request
from starlette.concurrency import run_in_threadpool

from .. import db
from ..apps.models import AppEntry, AppManifest, AppQueryResult
from ..apps.relay import RelayBusy, RelayTimeout
from ..auth.dependencies import AuthContext, auth_conn, require_device
from ..bot.db import enqueue_app_query_update
from ..errors import ApiException
from ..ids import new_ulid

router = APIRouter()

# The longest a single parameter value may be. The hub does not interpret these
# — see `_collect_params` — so length is the only property it can judge without
# knowing what a value means, and bounding it is what stops an unbounded query
# string being written into the update queue and carried to the agent.
MAX_PARAM_VALUE_LEN = 1024

# An app error code the hub understands, and the status it answers with. Closed
# on purpose: relaying an arbitrary code would let an agent pick the hub's own
# status codes, including ones a client branches on. Anything outside this map
# still produces an answer, but a 502 — the agent replied with something the hub
# cannot honour.
_AGENT_ERROR_STATUS = {"not_found": 404, "invalid_request": 422}

# What an unmapped code answers with: the agent replied, but with something the
# hub has no contract for.
_UNMAPPED_AGENT_ERROR_STATUS = 502


@router.get("/apps", response_model=list[AppManifest])
def get_apps(
    request: Request,
    ctx: AuthContext = Depends(require_device),
) -> list[AppManifest]:
    return request.app.state.app_registry.all()


def _find_entry(request: Request, ns: str, entry_id: str) -> AppEntry:
    """The declared entry, or a 404 naming which half was missing."""
    for manifest in request.app.state.app_registry.all():
        if manifest.ns == ns:
            for entry in manifest.entries:
                if entry.id == entry_id:
                    return entry
            raise ApiException(404, "unknown_entry", f"App `{ns}` declares no entry `{entry_id}`.")
    raise ApiException(404, "unknown_app", f"No app `{ns}` is declared.")


def _collect_params(request: Request, entry: AppEntry) -> dict[str, str]:
    """The query string, filtered to what the entry declared.

    An undeclared name is refused rather than dropped: discarding it silently
    would hand the agent a question missing the parameter its caller believed
    they had asked with.

    **Values are not inspected beyond their length, and that is not an omission
    to be fixed here.** What a value addresses is the app's own business — a
    memory path, a search term, an id — and the hub cannot judge one without
    learning what the app means by it, which is the coupling this route exists
    to avoid. Whatever a value names, the agent is the only side that can
    resolve it safely, so the agent is where that check belongs.
    """
    declared = set(entry.params)
    params: dict[str, str] = {}
    for key, value in request.query_params.items():
        if key not in declared:
            raise ApiException(
                422, "validation_error", f"Entry `{entry.id}` declares no parameter `{key}`."
            )
        if len(value) > MAX_PARAM_VALUE_LEN:
            raise ApiException(
                422,
                "validation_error",
                f"Parameter `{key}` exceeds {MAX_PARAM_VALUE_LEN} characters.",
            )
        params[key] = value
    return params


async def _relay(
    request: Request,
    ns: str,
    entry_id: str,
    method: str,
    conn: sqlite3.Connection,
):
    entry = _find_entry(request, ns, entry_id)
    if entry.method != method:
        raise ApiException(
            405,
            "method_not_allowed",
            f"Entry `{entry_id}` is declared {entry.method}, not {method}.",
        )
    params = _collect_params(request, entry)

    relay = request.app.state.query_relay
    query_id = new_ulid("q_")
    try:
        # Parked before the question is enqueued, never after: the agent may be
        # polling at this instant, and an answer arriving before there is a
        # future to receive it would be refused as unknown.
        future = relay.park(query_id)
    except RelayBusy as exc:
        raise ApiException(
            503, "busy", "Too many app queries are already waiting on the agent."
        ) from exc

    def _write() -> None:
        with db.transaction(conn):
            enqueue_app_query_update(
                conn, query_id=query_id, ns=ns, entry_id=entry_id, params=params
            )

    try:
        # SQLite off the loop, like every other write (§4).
        await run_in_threadpool(_write)
        # Back on the loop, the only place the notifier may be touched — this
        # wakes a poll that is already hanging instead of leaving it to time out.
        await request.app.state.update_notifier.notify()

        result: AppQueryResult = await relay.wait(query_id, future)
    except RelayTimeout as exc:
        raise ApiException(504, "agent_timeout", "The agent did not answer in time.") from exc
    except BaseException:
        # Covers the client hanging up mid-query, and any failure between the
        # park and the wait. `wait` drops its own waiter; this is what keeps
        # every other path from leaving one parked against the in-flight cap.
        relay.discard(query_id)
        raise

    if result.error is not None:
        raise ApiException(
            _AGENT_ERROR_STATUS.get(result.error.code, _UNMAPPED_AGENT_ERROR_STATUS),
            result.error.code,
            result.error.message,
        )
    # The app's payload, raw. A second envelope here would carry nothing the
    # status code has not already said.
    return result.data


@router.get("/apps/{ns}/q/{entry_id}")
async def query_app(
    ns: str,
    entry_id: str,
    request: Request,
    ctx: AuthContext = Depends(require_device),
    conn: sqlite3.Connection = Depends(auth_conn),
):
    return await _relay(request, ns, entry_id, "GET", conn)


@router.post("/apps/{ns}/q/{entry_id}")
async def query_app_post(
    ns: str,
    entry_id: str,
    request: Request,
    ctx: AuthContext = Depends(require_device),
    conn: sqlite3.Connection = Depends(auth_conn),
):
    return await _relay(request, ns, entry_id, "POST", conn)
