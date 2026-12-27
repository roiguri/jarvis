"""
Channel-agnostic confirmation store.

Owns all bookkeeping for Plane 3: the pending-action table, TTL eviction, running
the action on approval, and dispatching the outcome. It delegates rendering to a
ConfirmationUI and posts a final outcome line to the owner via the Outbox. It
does not know about any channel, its native UI, or the agent.
"""

import asyncio
import concurrent.futures
import logging
import threading
import uuid
from collections.abc import Awaitable, Callable
from datetime import datetime

import turn_context
from gateway import outbox as outbox_mod
from gateway.confirmation.base import (
    Confirmation,
    ConfirmationOutcome,
    ConfirmationUI,
    PendingAction,
)
from gateway.outbox import Outbox

logger = logging.getLogger(__name__)

_SWEEP_INTERVAL_SECONDS = 60


class InMemoryConfirmationStore(Confirmation):
    """In-process confirmation registry shared by all destructive tools.

    Threading model: ``request_confirmation_sync`` is called from a sync tool
    worker thread and must not block. It registers the action and schedules the
    UI prompt onto the channel's event loop, returning a status string at once.
    ``resolve`` runs later on the event loop when the owner answers.
    """

    def __init__(
        self,
        ui: ConfirmationUI,
        outbox: Outbox,
        owner_thread_id: str,
        on_outcome: Callable[..., Awaitable[None]] | None = None,
        outbox_resolver: Callable[[str], Outbox] | None = None,
    ) -> None:
        self._ui = ui
        self._outbox = outbox
        # This store belongs to one channel; its owner thread and outbox are
        # that channel's, so a resolved confirmation acks on the same channel
        # the turn came from (origin routing) without any cross-channel lookup.
        self._owner_thread_id = owner_thread_id
        # Domain callback that turns a neutral outcome line into a
        # conversational acknowledgement on a given thread/outbox (runs the
        # agent + replies). Injected by the host so the gateway never imports
        # the agent layer. If unset, the outcome is posted to the owner verbatim.
        self._on_outcome = on_outcome
        self._outbox_resolver = outbox_resolver
        self._pending: dict[str, PendingAction] = {}
        self._lock = threading.Lock()
        self._sweeper: asyncio.Task | None = None

    def start_sweeper(self) -> None:
        """Begin the periodic TTL eviction task. Requires the outbox loop to
        be bound (main binds it at startup)."""
        if self._sweeper is None or self._sweeper.done():
            self._sweeper = asyncio.create_task(self._sweep_loop())

    # ------------------------------------------------------------------
    # Confirmation ABC
    # ------------------------------------------------------------------

    def request_confirmation_sync(
        self,
        description: str,
        action_fn: Callable[[], Awaitable[str]],
        result_ok_text: str = "Action completed.",
        result_cancel_text: str = "Action cancelled.",
    ) -> str:
        if not outbox_mod.loop_bound():
            return "Error: confirmation system not ready, cannot request approval."

        caller = turn_context.current_caller()
        is_household = caller is not None and not caller.is_owner
        prompt_desc = f"{caller.label} wants to:\n{description}" if is_household else description
        # Only preserve current_thread_id for household callers; background
        # scopes (heartbeat, dream) must resolve back onto the owner thread.
        origin_thread = (
            (turn_context.current_thread_id() or self._owner_thread_id)
            if is_household
            else self._owner_thread_id
        )
        origin_channel = turn_context.current_channel()
        origin_reply_target = turn_context.current_reply_target()

        callback_id = uuid.uuid4().hex[:8]
        with self._lock:
            self._pending[callback_id] = PendingAction(
                action_fn=action_fn,
                description=description,
                result_ok_text=result_ok_text,
                result_cancel_text=result_cancel_text,
                origin_thread_id=origin_thread,
                origin_channel=origin_channel,
                origin_reply_target=origin_reply_target,
                caller=caller,
            )

        future = outbox_mod.submit(self._ui.send_prompt(callback_id, prompt_desc))
        future.add_done_callback(lambda fut: self._on_prompt_done(callback_id, description, fut))
        if is_household:
            return f"Confirmation request sent to the owner for approval: {description}"
        return f"Confirmation request sent. Awaiting your approval to: {description}"

    def _on_prompt_done(
        self,
        callback_id: str,
        description: str,
        future: "concurrent.futures.Future[None]",
    ) -> None:
        """Backstop for send_prompt failures.

        If the UI couldn't deliver the prompt, the owner will never see a button
        and the pending action would otherwise sit until TTL eviction while the
        tool already returned an optimistic 'awaiting approval' string. Drop the
        pending action and notify the owner that nothing was scheduled.
        """
        try:
            exc = future.exception()
        except concurrent.futures.CancelledError:
            exc = None
        if exc is None:
            return
        logger.exception("Confirmation prompt delivery failed for %s", callback_id, exc_info=exc)
        with self._lock:
            action = self._pending.pop(callback_id, None)
        notice = (
            f"[System: The confirmation prompt could not be delivered. "
            f"Task: {description}. Action was NOT scheduled.]"
        )
        if outbox_mod.loop_bound():
            outbox_mod.submit(self._deliver_outcome(notice, action))

    # ------------------------------------------------------------------
    # Resolution — called on the event loop by the channel's callback handler
    # ------------------------------------------------------------------

    async def resolve(
        self, callback_id: str, confirmed: bool, *, resolver_is_owner: bool = False
    ) -> bool:
        if not resolver_is_owner:
            logger.warning(
                "Rejected non-owner confirmation tap for %s (pending untouched)", callback_id
            )
            return False

        with self._lock:
            action = self._pending.pop(callback_id, None)

        if action is None:
            await self._apply_outcome(
                callback_id,
                ConfirmationOutcome.ALREADY_HANDLED,
                "⚠️ This confirmation has already been handled or has expired.",
            )
            return False

        desc = action.description
        if not confirmed:
            await self._apply_outcome(
                callback_id, ConfirmationOutcome.CANCELLED, f"❌ {action.result_cancel_text}"
            )
            await self._deliver_outcome(
                f"[System: The user cancelled the requested action. Task: {desc}]", action
            )
            return True

        try:
            result = await action.action_fn()
            await self._apply_outcome(
                callback_id,
                ConfirmationOutcome.CONFIRMED,
                f"✅ {action.result_ok_text}\n{result}",
            )
            feedback = (
                f"[System: The user confirmed the requested action. Task: {desc}. Result: {result}]"
            )
        except Exception as e:
            logger.exception("Confirmed action raised")
            await self._apply_outcome(
                callback_id, ConfirmationOutcome.FAILED, f"❌ Action failed: {e}"
            )
            feedback = f"[System: The confirmed action failed. Task: {desc}. Error: {e}]"

        await self._deliver_outcome(feedback, action)
        return True

    async def _apply_outcome(
        self, callback_id: str, outcome: ConfirmationOutcome, outcome_text: str
    ) -> None:
        """Best-effort dispatch to the UI, isolated from the rest of resolve()'s
        control flow — a channel's outcome delivery failing must never skip the
        conversational follow-up that comes after it."""
        try:
            await self._ui.apply_outcome(callback_id, outcome, outcome_text)
        except Exception:
            logger.exception("UI.apply_outcome failed for %s", callback_id)

    def _origin_outbox(self, action: PendingAction | None) -> Outbox:
        if action and action.origin_channel and self._outbox_resolver is not None:
            try:
                return self._outbox_resolver(action.origin_channel)
            except Exception:
                logger.warning(
                    "Could not resolve origin outbox %r; falling back to store outbox",
                    action.origin_channel,
                )
        return self._outbox

    async def _deliver_outcome(self, system_text: str, action: PendingAction | None = None) -> None:
        """Hand the neutral outcome to the domain for a conversational
        acknowledgement, or post it verbatim if no handler is wired.
        Verbatim posts are conversation, not proactive pushes — no
        notification-log event."""
        thread_id = (action.origin_thread_id if action else None) or self._owner_thread_id
        outbox = self._origin_outbox(action)
        caller = action.caller if action else None
        reply_target = action.origin_reply_target if action else None
        origin_channel = action.origin_channel if action else None
        try:
            if self._on_outcome is not None:
                await self._on_outcome(
                    system_text,
                    thread_id,
                    outbox,
                    caller=caller,
                    reply_target=reply_target,
                    channel=origin_channel,
                )
            elif caller is not None and not caller.is_owner and reply_target:
                await outbox.send_to_target(reply_target, system_text)
            else:
                await outbox.notify_owner(system_text)
        except Exception:
            logger.exception("Failed to deliver confirmation outcome")

    # ------------------------------------------------------------------
    # TTL eviction
    # ------------------------------------------------------------------

    async def _sweep_loop(self) -> None:
        while True:
            try:
                await asyncio.sleep(_SWEEP_INTERVAL_SECONDS)
                await self._evict_expired()
            except asyncio.CancelledError:
                return
            except Exception:
                logger.exception("Confirmation TTL sweep failed")

    async def _evict_expired(self) -> None:
        now = datetime.utcnow()
        with self._lock:
            expired = [(k, v) for k, v in self._pending.items() if v.expires_at < now]
            for k, _ in expired:
                del self._pending[k]
        if not expired:
            return
        logger.info("Evicted %d expired confirmation(s)", len(expired))
        for callback_id, action in expired:
            try:
                await self._ui.expire(callback_id)
            except Exception:
                logger.exception("UI.expire failed for %s", callback_id)
            await self._deliver_outcome(
                f"[System: The confirmation request expired without a response. Task: {action.description}]",
                action,
            )
