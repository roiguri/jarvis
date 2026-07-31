"""Tickles every active push registration after an agent message lands.

Called from `routes.bot.bot_send` as a fire-and-forget task, scheduled after
that handler's own response is already decided — nothing here may ever make
the agent's `POST` wait on a push send.
"""

from __future__ import annotations

import logging

from starlette.concurrency import run_in_threadpool

from .. import db
from ..config import load_config
from ..messages.models import Message
from .db import ActiveRegistration, get_active_registrations

_log = logging.getLogger(__name__)


async def notify_new_message(app, message: Message) -> None:
    """Best-effort (architecture §6b: "failure means late, never lost") —
    nothing in here may propagate. The `role` guard is repeated here even
    though the only call site is already agent-only, so a `role: "user"`
    message never tickles its own sender's phone even if this helper is
    ever reused from somewhere else."""
    if message.role == "user":
        return
    try:

        def _read_active_registrations() -> list[ActiveRegistration]:
            # The request that created `message` has already returned its
            # response and closed its own connection by the time this task
            # runs, so this opens a short-lived connection of its own rather
            # than reusing one that may no longer exist.
            conn = db.connect(load_config().db_path)
            try:
                return get_active_registrations(conn)
            finally:
                conn.close()

        registrations = await run_in_threadpool(_read_active_registrations)
        sender = app.state.push_sender
        for registration in registrations:
            await sender.send(registration.token, {"type": "sync"}, high_priority=True)
        _log.info("push: tickled %d device(s)", len(registrations))
    except Exception:
        _log.exception("push: notify_new_message failed")
