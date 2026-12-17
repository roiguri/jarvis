"""The FastAPI application factory: the error envelope, the request-size
valve, the lifespan that opens the database, and the mounted routes.

It wires; it does not decide. Anything with a policy of its own — how a
password is checked, what a cursor means, who may read a message — belongs in
the module that owns it, so that this file stays a readable list of what the
server is made of.
"""

from __future__ import annotations

import logging
from contextlib import asynccontextmanager

from fastapi import FastAPI

from . import db
from .apps.registry import AppRegistry
from .apps.relay import QueryRelay
from .auth.ratelimit import MAX_IP_FAILURES, RateLimiter
from .auth.throttle import HashThrottle
from .bot.notifier import UpdateNotifier
from .commands import CommandRegistry
from .config import load_config
from .errors import install_error_handlers
from .events import EventHub
from .live import LiveRelay
from .live import bot_router as live_bot_router
from .live import client_router as live_client_router
from .middleware import MAX_REQUEST_BYTES, MaxRequestSizeMiddleware
from .push.sender import NoopSender, build_push_sender
from .routes import (
    actions,
    apps,
    attachments,
    auth,
    bot,
    commands,
    events,
    health,
    messages,
    push,
    search,
    signals,
)

_log = logging.getLogger(__name__)


def _configure_logging() -> None:
    """Every module in this package logs through `logging.getLogger(__name__)`,
    which propagates to the root logger — and uvicorn's own logging setup only
    ever touches its own `uvicorn`/`uvicorn.access` loggers, never root. Left
    unconfigured, root stays at the library default of WARNING, so this
    package's own INFO lines (the push tickle count in `push/notify.py`, the
    backend name logged at startup below) are silently dropped even though
    uvicorn's access log keeps printing. `basicConfig` fixes that with one
    stream handler at INFO; the three HTTP/OAuth clients the push path drives
    are pinned back to WARNING so this doesn't also start printing their INFO
    chatter.
    """
    logging.basicConfig(level=logging.INFO)
    for _noisy in ("httpx", "google.auth", "urllib3"):
        logging.getLogger(_noisy).setLevel(logging.WARNING)


_configure_logging()


@asynccontextmanager
async def _lifespan(app: FastAPI):
    # Deferred to ASGI startup rather than run at import time: `load_config()`
    # raises if config.yaml does not exist yet, and importing this module must
    # not depend on an operator having created one already.
    config = load_config()
    db.init_db(config.db_path)
    config.attachments_dir.mkdir(parents=True, exist_ok=True)
    # Read once, not per-request: the epoch is process-constant (a rebuild
    # needs the service stopped), and `/v1/health` is on the hot connect path
    # (§4 — nothing blocking on the loop for every client connect).
    conn = db.connect(config.db_path)
    try:
        app.state.history_epoch = db.read_history_epoch(conn)
    finally:
        conn.close()
    # Overrides the `NoopSender` default `create_app` set below, now that a
    # config exists to read `push_backend` off.
    app.state.push_sender = build_push_sender(config)
    _log.info("push backend: %s", config.push_backend)
    yield


def create_app() -> FastAPI:
    # FastAPI's own interactive docs are a second, framework-generated
    # rendering of the contract `docs/CONTRACT.md` already is — leaving them
    # on would put their routes in the endpoint list this file exports, and
    # a second contract surface on a publicly reachable hub (architecture §4)
    # that nothing here asks for.
    app = FastAPI(
        title="jarvis-app hub",
        docs_url=None,
        redoc_url=None,
        openapi_url=None,
        lifespan=_lifespan,
    )
    install_error_handlers(app)
    app.add_middleware(MaxRequestSizeMiddleware, max_bytes=MAX_REQUEST_BYTES)
    # Process-lifetime, not per-request: a login flood must be seen as one
    # attacker across every request, not reset each time a handler runs. Set
    # here rather than in the lifespan, which `ASGITransport`-based tests never
    # execute.
    app.state.rate_limiter = RateLimiter()  # per username (primary)
    app.state.ip_rate_limiter = RateLimiter(
        max_failures=MAX_IP_FAILURES
    )  # per client IP (secondary)
    app.state.hash_throttle = HashThrottle()
    # Same process-lifetime reasoning as the limiters above: every SSE
    # subscriber and every `message_created` publish must reach the one
    # registry, not a fresh one per request.
    app.state.event_hub = EventHub()
    # Likewise one waiter: a hanging bot poll and the send that must wake it
    # have to meet on the same `asyncio.Condition`, not a per-request one.
    app.state.update_notifier = UpdateNotifier()
    # And one command menu: what the agent declares on `/bot/v1/commands` is what
    # the client reads on `/v1/commands` — the same in-memory registry.
    app.state.command_registry = CommandRegistry()
    # The apps the agent publishes, on the same terms: declared on
    # `/bot/v1/apps`, read on `/v1/apps`, and gone on restart until re-declared.
    app.state.app_registry = AppRegistry()
    # And one relay: a parked client query and the agent's `results` POST that
    # answers it are two different requests, so they can only meet on a shared
    # object with the process's lifetime.
    app.state.query_relay = QueryRelay()
    app.state.live_relay = LiveRelay()
    # A safe default so an `ASGITransport`-based test — which never runs the
    # lifespan above — still has a sender to read; `_lifespan` overrides it
    # with whatever `config.push_backend` names once one exists.
    app.state.push_sender = NoopSender()
    # A fire-and-forget push notify holds no other reference once its
    # scheduling coroutine returns, so this is what keeps it alive until it
    # finishes — `asyncio` itself only holds a weak one on a bare
    # `create_task` result. Emptied of each task by its own done-callback.
    app.state.push_tasks = set()
    app.include_router(health.router, prefix="/v1", tags=["health"])
    app.include_router(auth.router, prefix="/v1", tags=["auth"])
    app.include_router(messages.router, prefix="/v1", tags=["messages"])
    app.include_router(search.router, prefix="/v1", tags=["search"])
    app.include_router(attachments.router, prefix="/v1", tags=["attachments"])
    app.include_router(actions.router, prefix="/v1", tags=["actions"])
    app.include_router(events.router, prefix="/v1", tags=["events"])
    app.include_router(commands.router, prefix="/v1", tags=["commands"])
    app.include_router(apps.router, prefix="/v1", tags=["apps"])
    app.include_router(push.router, prefix="/v1", tags=["push"])
    app.include_router(signals.router, prefix="/v1", tags=["signals"])
    app.include_router(live_client_router, prefix="/v1", tags=["live"])
    app.include_router(bot.router, prefix="/bot/v1", tags=["bot"])
    app.include_router(live_bot_router, prefix="/bot/v1", tags=["bot"])
    return app


# A module-level instance: what `uvicorn jarvis_app_backend.app:app` serves,
# and what `contract.py` reads the mounted route list off.
app = create_app()
