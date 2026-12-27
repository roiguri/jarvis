"""Executes a fired trigger.

``send`` delivers fixed text through the Outbox, with no model. A trigger is
removed from the store only after a successful send; a failed send is retried
a few times, and the stored trigger survives a restart either way.

``turn`` wakes Jarvis: a heartbeat-scope turn with the trigger's instruction,
run by heartbeat.run_wake (which owns the heartbeat thread and its delivery).
"""

import asyncio
import logging
from datetime import UTC, datetime, timedelta

from timeutils import ISRAEL_TZ
from triggers import store
from triggers.model import Trigger, Turn

logger = logging.getLogger(__name__)

# A send that fails is retried; past the cap the trigger is dropped so a
# permanently failing send can't reschedule itself forever.
_RETRY_DELAY = timedelta(minutes=5)
_MAX_RETRIES = 3
# Sent this late or later, the text says when it was meant for.
_LATE_AFTER = timedelta(seconds=60)


async def run(trigger: Trigger, attempt: int = 0) -> None:
    if isinstance(trigger.action, Turn):
        from heartbeat import run_wake

        await run_wake(trigger)
        return
    await _send(trigger, attempt)


async def _send(trigger: Trigger, attempt: int) -> None:
    from episodes import record as episodes_record
    from gateway.factory import default_outbox, outbox_for
    from gateway.outbox import EVENT_REMINDER, SendOutcome

    text = trigger.action.text
    if datetime.now(UTC) - trigger.when.instant > _LATE_AFTER:
        scheduled_local = trigger.when.instant.astimezone(ISRAEL_TZ).strftime("%H:%M Israel time")
        text = f"[Originally scheduled for {scheduled_local}]\n{text}"

    logger.info(
        "Trigger: firing id=%s at=%s text=%r",
        trigger.id,
        trigger.when.instant.isoformat(),
        text[:80],
    )
    is_target = bool(trigger.action.channel and trigger.action.reply_target)
    if is_target:
        try:
            target_outbox = outbox_for(trigger.action.channel)
        except RuntimeError as e:
            outcome = SendOutcome(ok=False, error=str(e))
        else:
            outcome = await target_outbox.send_to_target(trigger.action.reply_target, text)
    else:
        outcome = await default_outbox().notify_owner(text, event=EVENT_REMINDER)
    if outcome.ok:
        if is_target and trigger.tier == "household":
            # Surface household reminders in home_today() without mirroring into
            # the owner's private pending_mirrors block.
            await asyncio.to_thread(
                episodes_record.turn_input,
                turn_id=f"reminder_{trigger.id}",
                thread_id="household",
                scope="user",
                channel=trigger.action.channel,
                role="jarvis",
                source="reminder",
                content=f"[Reminder] {text}",
                actor_id=trigger.actor_id,
                tier=trigger.tier,
            )
        await asyncio.to_thread(store.remove, trigger.id)
        logger.info("Trigger: id=%s sent and removed", trigger.id)
        return

    if attempt >= _MAX_RETRIES:
        logger.error(
            "Trigger: id=%s undeliverable after %d retries (%s) — dropping",
            trigger.id,
            attempt,
            outcome.error,
        )
        await asyncio.to_thread(store.remove, trigger.id)
        return
    retry(trigger, attempt, outcome.error)


def retry(trigger: Trigger, attempt: int, error: str | None) -> None:
    """Re-arm a stored send after a failed delivery, ``_RETRY_DELAY`` from now."""
    from triggers import scheduler

    retry_at = datetime.now(UTC) + _RETRY_DELAY
    scheduler.arm(trigger, run_date=retry_at, attempt=attempt + 1)
    logger.warning(
        "Trigger: id=%s send failed (%s) — retry %d/%d at %s",
        trigger.id,
        error,
        attempt + 1,
        _MAX_RETRIES,
        retry_at.isoformat(timespec="seconds"),
    )
