import asyncio
import logging
import os
import signal
import subprocess
from uuid import uuid4

import uvicorn
from dotenv import load_dotenv
from fastapi import APIRouter, FastAPI

# Instance paths — first project import (validates JARVIS_ROOT, derives every path).
import config
import dream
import heartbeat_state
import live_session
import principals
from agent import ask_jarvis, ask_jarvis_once, keep_db_small, maybe_reset_idle_thread
from episodes import record as episodes_record
from files import attachments as file_attachments
from files import startup as file_startup
from files import store as file_store
from files import worker as file_worker
from gateway.base import OWNER_THREAD_ID, InboundMessage, ReplyContext
from gateway.commands import try_handle_command
from gateway.factory import (
    LIVE_WS_PING_INTERVAL_S,
    LiveCallbacks,
    build_stack,
    create_live_ws_router,
    default_outbox,
)
from gateway.outbox import Outbox
from gateway.webhook.notifier import MediaNotificationManager
from gateway.webhook.server import create_webhook_router
from heartbeat import run_heartbeat
from observability import store as telemetry_store
from signals import default_signal_store
from tools.core import (
    NOTIFICATION_LOG,
    async_append_notification_log,
    trim_log,
)
from tools.mcp import client as mcp_client
from triggers import gates as trigger_gates
from triggers.scheduler import (
    add_dream,
    add_heartbeat,
    add_weekly_dream,
    init_scheduler,
    restore_pending,
)

# 1. Enable logging for debugging and monitoring
logging.basicConfig(
    format="%(asctime)s - %(name)s - %(levelname)s - %(message)s", level=logging.INFO
)
# Suppress noisy polling and ASGI request logs. google-genai sends its requests through
# httpx2, everything else through httpx.
logging.getLogger("httpx").setLevel(logging.WARNING)
logging.getLogger("httpx2").setLevel(logging.WARNING)
logging.getLogger("uvicorn.access").setLevel(logging.WARNING)
logger = logging.getLogger(__name__)

# 2. Load environment variables securely from this instance's secrets dir. Channel
# -specific config (bot token, owner id) is read by the channel factory, not here.
load_dotenv(config.ENV_FILE)


# One turn at a time per conversation thread. Different threads (e.g. "owner"
# and "household:kitchen") run in parallel; same-thread turns serialize.
_thread_locks: dict[str, asyncio.Lock] = {}


def _lock_for(thread_id: str) -> asyncio.Lock:
    lock = _thread_locks.get(thread_id)
    if lock is None:
        lock = asyncio.Lock()
        _thread_locks[thread_id] = lock
    return lock


async def process_inbound_message(inbound: InboundMessage) -> str | None:
    """Domain-level processing: slash commands + agent call. No channel-specific parsing here."""
    head = (inbound.user_text or "").strip().split(None, 1)
    cmd_name = head[0].split("@", 1)[0].lower() if head else ""
    if cmd_name in ("/clear", "/compact"):
        async with _lock_for(inbound.thread_id):
            command_reply = await try_handle_command(inbound)
    else:
        command_reply = await try_handle_command(inbound)
    if command_reply is not None:
        caller = inbound.caller
        await asyncio.to_thread(
            episodes_record.slash_command,
            thread_id=inbound.thread_id,
            channel=inbound.channel or None,
            command=inbound.user_text,
            reply=command_reply,
            actor_id=getattr(caller, "id", None),
            tier=getattr(caller, "tier", None),
        )
        return command_reply

    # Files are saved before waiting for the turn lock, so they are kept even if
    # the queued turn later fails; the turn id is minted here so each file names
    # the turn it arrived in.
    turn_id = uuid4().hex
    records, notes = await asyncio.to_thread(
        file_attachments.save_attachments,
        inbound.attachments,
        caption=inbound.user_text,
        turn_id=turn_id,
    )
    user_text = "\n".join([inbound.user_text, *notes]).strip()

    return await run_owner_turn(
        user_text,
        inbound.thread_id,
        channel=inbound.channel or None,
        files=records or None,
        turn_id=turn_id,
        reply_to=inbound.reply_to,
        caller=inbound.caller,
        reply_target=inbound.reply_target,
    )


def _resolve_live_caller(caller=None):
    return caller if caller is not None else principals.get_registry().owner_caller()


async def _build_live_prompt(*, caller=None, channel: str = "jarvis-app") -> str:
    resolved = _resolve_live_caller(caller)
    if not resolved.is_owner:
        raise ValueError(
            "Gemini Live prompt assembly is owner-only; use run_pipeline_turn for non-owner callers"
        )
    async with _lock_for(resolved.thread_id):
        return await asyncio.to_thread(
            live_session.build_live_system_prompt, resolved.thread_id, channel=channel
        )


async def _record_live_turns(
    turns: list[tuple[str, str]], *, caller=None, channel: str = "jarvis-app"
) -> int:
    resolved = _resolve_live_caller(caller)
    if not resolved.is_owner:
        raise ValueError(
            "Gemini Live turn recording is owner-only; use run_pipeline_turn for non-owner callers"
        )
    async with _lock_for(resolved.thread_id):
        return await asyncio.to_thread(
            live_session.flush_live_turns,
            resolved.thread_id,
            turns,
            channel=channel,
            caller=resolved,
        )


async def _save_live_attachment(
    data: bytes, mime_type: str, origin_id: str, *, channel: str = "jarvis-app"
) -> tuple[str, str] | None:
    """Persist a Live-shared photo into the canonical file store (Artifact-First Single-Ingress).

    Idempotent by `(channel, origin_id)` so re-delivery or later quoting reuses the same
    record. Returns `(file_id, marker)` or `None` if storage failed.
    """

    def _save() -> tuple[str, str] | None:
        existing = file_store.get_by_origin(channel, origin_id)
        if existing is not None and existing.state != "missing":
            return existing.id, existing.marker()
        records, notes = file_attachments.save_attachments(
            [
                {
                    "kind": "image",
                    "mime_type": mime_type,
                    "data": data,
                    "filename": None,
                    "source": channel,
                    "origin_id": origin_id,
                }
            ]
        )
        if not records:
            logger.warning("live image %s was not kept: %s", origin_id, " ".join(notes))
            return None
        return records[0].id, records[0].marker()

    saved = await asyncio.to_thread(_save)
    if saved is not None:
        file_worker.kick()
    return saved


async def _run_live_owner_turn(
    request_text: str,
    spoken: str,
    file_ids: list[str] | None = None,
    *,
    caller=None,
    channel: str = "jarvis-app",
) -> str:
    """Run a Live `ask_jarvis` tool call through the standard turn path."""
    resolved = _resolve_live_caller(caller)
    records = None
    if file_ids:
        records = await asyncio.to_thread(
            lambda: [r for fid in file_ids if (r := file_store.get(fid)) is not None]
        )
    return await run_owner_turn(
        live_session.format_live_turn_input(request_text, spoken),
        resolved.thread_id,
        channel=channel,
        files=records or None,
        source="live",
        caller=resolved,
    )


async def _run_live_pipeline_turn(
    user_text: str,
    file_ids: list[str] | None = None,
    *,
    caller=None,
    channel: str = "jarvis-app",
    initial_skills: set[str] | None = None,
) -> str:
    """Run a Live one-brain pipeline turn directly through the standard turn path."""
    resolved = _resolve_live_caller(caller)
    records = None
    if file_ids:
        records = await asyncio.to_thread(
            lambda: [r for fid in file_ids if (r := file_store.get(fid)) is not None]
        )
    return await run_owner_turn(
        user_text,
        resolved.thread_id,
        channel=channel,
        files=records or None,
        source="live_pipeline",
        caller=resolved,
        initial_skills=initial_skills,
    )


def make_live_callbacks(
    *,
    caller=None,
    channel: str = "jarvis-app",
    initial_skills: set[str] | None = None,
) -> LiveCallbacks:
    """Build channel- and caller-scoped `LiveCallbacks` for any Live voice surface."""

    async def _build_prompt() -> str:
        return await _build_live_prompt(caller=caller, channel=channel)

    async def _run_turn(request_text: str, spoken: str, file_ids: list[str]) -> str:
        return await _run_live_owner_turn(
            request_text, spoken, file_ids, caller=caller, channel=channel
        )

    async def _record_turns(turns: list[tuple[str, str]]) -> int:
        return await _record_live_turns(turns, caller=caller, channel=channel)

    async def _save_attachment(
        data: bytes, mime_type: str, origin_id: str
    ) -> tuple[str, str] | None:
        return await _save_live_attachment(data, mime_type, origin_id, channel=channel)

    async def _run_pipeline(user_text: str, file_ids: list[str]) -> str:
        return await _run_live_pipeline_turn(
            user_text,
            file_ids,
            caller=caller,
            channel=channel,
            initial_skills=initial_skills,
        )

    return LiveCallbacks(
        build_prompt=_build_prompt,
        run_turn=_run_turn,
        record_turns=_record_turns,
        save_attachment=_save_attachment,
        run_pipeline_turn=_run_pipeline,
    )


def _live_ws_callbacks(caller, initial_skills: set[str] | None = None) -> LiveCallbacks:
    return make_live_callbacks(
        caller=caller,
        channel="live_ws",
        initial_skills=initial_skills,
    )


_LIVE_CALLBACKS = make_live_callbacks(channel="jarvis-app")


def create_http_app(
    *,
    notifier: MediaNotificationManager | None = None,
    webhook_enabled: bool | None = None,
    live_ws_enabled: bool | None = None,
    live_ws_router: APIRouter | None = None,
) -> FastAPI | None:
    """Build the Agent's shared FastAPI HTTP/WS server when any HTTP surface is enabled.

    Returns `None` when both webhooks and Live WS are disabled so staging/local runs
    without either surface bind no port.
    """
    use_webhook = config.WEBHOOK_ENABLED if webhook_enabled is None else webhook_enabled
    use_live_ws = config.LIVE_WS_ENABLED if live_ws_enabled is None else live_ws_enabled
    if not use_webhook and not use_live_ws:
        return None
    app = FastAPI(title="Jarvis Agent Server", docs_url=None, redoc_url=None)
    if use_webhook:
        if notifier is None:
            raise ValueError("notifier is required when webhook_enabled is True")
        app.include_router(create_webhook_router(notifier))
    if use_live_ws:
        router = (
            live_ws_router
            if live_ws_router is not None
            else create_live_ws_router(callbacks_factory=_live_ws_callbacks)
        )
        app.include_router(router)
    return app


async def run_owner_turn(
    user_text: str,
    thread_id: str,
    *,
    channel: str | None = None,
    files: list | None = None,
    input_role: str | None = None,
    turn_id: str | None = None,
    reply_to: ReplyContext | None = None,
    source: str | None = None,
    caller=None,
    reply_target: str | None = None,
    initial_skills: set[str] | None = None,
) -> str:
    """One user-scope turn under its per-thread lock; the single path every
    conversational caller goes through. Returns the reply — for a turn that did
    not finish, the runtime's honest account of what happened and what already
    landed."""
    async with _lock_for(thread_id):
        if caller is not None and not caller.is_owner:
            await asyncio.to_thread(maybe_reset_idle_thread, thread_id, caller.idle_reset_minutes)
        outcome = await asyncio.to_thread(
            ask_jarvis,
            user_text,
            thread_id,
            channel=channel,
            files=files,
            input_role=input_role,
            turn_id=turn_id,
            reply_to=reply_to,
            source=source,
            caller=caller,
            reply_target=reply_target,
            initial_skills=initial_skills,
        )
    if thread_id == OWNER_THREAD_ID:
        _schedule_compaction(thread_id)
    file_worker.kick()
    return outcome.text


_compacting: set[str] = set()


def _schedule_compaction(thread_id: str) -> None:
    """After a turn, compact the thread in the background if it has grown past
    the limit. Prepared (with its model call) outside the thread lock, applied
    under it, and only if no turn changed the thread in between."""
    if thread_id in _compacting:
        return

    async def run() -> None:
        import compaction
        from observability import telemetry

        def prepare():
            with telemetry.job("compaction"):
                return compaction.prepare(thread_id)

        _compacting.add(thread_id)
        try:
            plan = await asyncio.to_thread(prepare)
            if plan is not None:
                async with _lock_for(thread_id):
                    await asyncio.to_thread(compaction.apply, plan)
        except Exception:
            logger.exception("Background compaction failed for %s", thread_id)
        finally:
            _compacting.discard(thread_id)

    asyncio.get_running_loop().create_task(run())


def _running_provenance() -> dict:
    """Git identity + instance root of the tree this process is running from — for
    the startup log, so the journal always answers 'what code, which instance?'. The
    git lookups never raise: any failure (git absent, not a repo) degrades to
    'unknown' rather than blocking startup. root/instance come from config and are
    always present. Returns fields; main() formats them."""
    repo = os.path.dirname(os.path.abspath(__file__))

    def _git(*args: str) -> str:
        return subprocess.run(
            ["git", "-C", repo, *args],
            capture_output=True,
            text=True,
            timeout=5,
        ).stdout.strip()

    try:
        # --exact-match exits non-zero (empty stdout) when HEAD is not on an agent deploy tag.
        # --match scopes to agent-deploy-* so a hub-deploy-* tag on the same SHA cannot collide.
        tag = _git("describe", "--tags", "--exact-match", "--match", "agent-deploy-*", "HEAD")
        return {
            "branch": _git("rev-parse", "--abbrev-ref", "HEAD") or "unknown",
            "sha": _git("rev-parse", "--short", "HEAD") or "unknown",
            "dirty": bool(_git("status", "--porcelain", "--", ".")),
            "subject": _git("log", "-1", "--format=%s") or "unknown",
            "date": _git("log", "-1", "--format=%cs") or "unknown",  # %cs = YYYY-MM-DD
            "deploy": tag if tag.startswith("agent-deploy-") else "none",
            # Detached HEAD = a rollback (rollback.sh checks out a deploy tag). Loud
            # in the block so a rolled-back prod says so on every boot, not silently.
            "detached": not _git("symbolic-ref", "-q", "HEAD"),
            "root": config.ROOT,
            "instance": config.INSTANCE,
            "heartbeat": config.HEARTBEAT_ENABLED,
            "reminders": config.REMINDERS_ENABLED,
            "webhook": config.WEBHOOK_ENABLED,
            "live_ws": config.LIVE_WS_ENABLED,
            "http_port": config.HTTP_PORT,
            "webhook_port": config.WEBHOOK_PORT,
        }
    except Exception:
        return {
            "branch": "unknown",
            "sha": "unknown",
            "dirty": False,
            "subject": "unknown",
            "date": "unknown",
            "deploy": "none",
            "detached": False,
            "root": config.ROOT,
            "instance": config.INSTANCE,
            "heartbeat": config.HEARTBEAT_ENABLED,
            "reminders": config.REMINDERS_ENABLED,
            "webhook": config.WEBHOOK_ENABLED,
            "live_ws": config.LIVE_WS_ENABLED,
            "http_port": config.HTTP_PORT,
            "webhook_port": config.WEBHOOK_PORT,
        }


def _provenance_block(p: dict) -> str:
    """Multi-line, labelled startup readout — legible in the journal/terminal tail.

    STABLE LOG ANCHOR: the ``Running code:`` header is a contract, not just a
    label — ``scripts/jrestart.sh`` greps it to capture the block, and it is the
    last startup line by design. Do not rename it or move it off the tail;
    adding labelled rows below is fine (slices 2-3 do exactly that)."""
    sha = p["sha"] + (" (uncommitted)" if p["dirty"] else "")
    hb = "on" if p["heartbeat"] else "off"
    rem = "on" if p["reminders"] else "off"
    port = p.get("http_port", p["webhook_port"])
    wh = f"on :{port}" if p["webhook"] else "off"
    lws = f"on :{port}" if p.get("live_ws") else "off"
    block = (
        "Running code:\n"
        f"    branch    : {p['branch']} @ {sha}\n"
        f"    commit    : {p['subject']} — {p['date']}\n"
        f"    deploy    : {p['deploy']}\n"
        f"    root      : {p['root']}  (instance: {p['instance']})\n"
        f"    proactive : heartbeat={hb} reminders={rem} webhook={wh} live_ws={lws}"
    )
    if p.get("detached"):
        block += (
            "\n    !! HEADS UP : HEAD is DETACHED (rolled back) — deploy.sh needs --force to leave"
        )
    return block


async def main() -> None:
    """
    Starts the channel stack and the FastAPI webhook server inside a single
    asyncio event loop, so they share the stack without inter-process
    communication.
    """
    provenance = _running_provenance()
    logger.info("Starting Jarvis...")
    # Compact identity early, so a startup that crashes before 'online' still
    # says what code it was. The full block is logged last (tail-visible).
    logger.info(
        "Running: %s @ %s%s",
        provenance["branch"],
        provenance["sha"],
        " (uncommitted)" if provenance["dirty"] else "",
    )

    try:
        logger.info("Telemetry store trimmed: %s", telemetry_store.trim())
    except Exception:
        logger.exception("Telemetry store maintenance failed")
    keep_db_small()
    try:
        logger.info("File store: %s", await asyncio.to_thread(file_startup.prepare))
    except Exception:
        logger.exception("File store upkeep failed")
    try:
        mcp_status = await mcp_client.astartup()
        if mcp_status:
            logger.info("MCP servers initialized: %s", mcp_status)
    except Exception:
        logger.exception("MCP server initialization failed")

    async def log_notification(event: str, text: str, metadata: dict) -> None:
        """Every delivered proactive send: the JSONL log and the episode store."""
        await async_append_notification_log(event, text, metadata)
        await asyncio.to_thread(episodes_record.notification, event, text, metadata)

    async def save_sent_file(attachment: dict, caption: str | None):
        return await asyncio.to_thread(file_attachments.save_sent, attachment, caption)

    async def link_file_origin(file_id: str, channel: str, origin_id: str) -> None:
        await asyncio.to_thread(file_store.link_origin, file_id, channel, origin_id)

    trim_log(NOTIFICATION_LOG)
    logger.info("Log trimmed: %s", NOTIFICATION_LOG)

    async def on_confirmation_outcome(
        system_text: str,
        thread_id: str,
        outbox: Outbox,
        *,
        caller=None,
        reply_target: str | None = None,
        channel: str | None = None,
    ) -> None:
        """Feed a resolved confirmation back through the agent on the ORIGIN
        thread with its caller and channel preserved, then reply to that origin surface."""
        try:
            reply = await run_owner_turn(
                system_text,
                thread_id,
                channel=channel,
                input_role="system",
                caller=caller,
                reply_target=reply_target,
            )
            if reply:
                if caller is not None and not caller.is_owner and reply_target:
                    await outbox.send_to_target(reply_target, reply)
                else:
                    # Conversational reply, already in the episode store — no notification event.
                    await outbox.notify_owner(reply)
        except Exception:
            logger.exception("Failed to deliver confirmation outcome")

    # Build and wire the channel stack (channel + router + confirmation
    # store/UI + outbox + host). Registers the defaults for proactive sends
    # and the confirmation backend for destructive tools; reads its own
    # config env.
    stack = build_stack(
        "telegram",
        on_message=process_inbound_message,
        on_confirmation_outcome=on_confirmation_outcome,
        log_sink=log_notification,
        save_file=save_sent_file,
        link_origin=link_file_origin,
    )

    signal_store = default_signal_store()

    # Optional second channel: the jarvis-app hub, built only when APP_HUB_URL is
    # set — an instance without it (prod today) constructs nothing and is
    # byte-identical to before. A misconfigured app channel must never take down
    # the primary channel, so a build failure logs and continues without it.
    app_stack = None
    if os.getenv("APP_HUB_URL"):
        try:
            app_stack = build_stack(
                "jarvis-app",
                on_message=process_inbound_message,
                on_confirmation_outcome=on_confirmation_outcome,
                log_sink=log_notification,
                save_file=save_sent_file,
                link_origin=link_file_origin,
                resolve_attachment=file_attachments.resolve_origin_attachment,
                on_device_signal=signal_store.apply_update,
                on_signals_sync=signal_store.apply_snapshot,
                live_callbacks=_LIVE_CALLBACKS,
            )
        except Exception:
            logger.exception("jarvis-app channel misconfigured — continuing without it")

    async def _llm_format(prompt: str) -> str:
        return await asyncio.to_thread(ask_jarvis_once, prompt)

    notifier = MediaNotificationManager(default_outbox, llm_format=_llm_format)

    # Shared FastAPI HTTP/WS server — started whenever webhooks or Live WS are enabled.
    # Prod runs both on :8000; staging can run Live WS alone on :8001 (WEBHOOK_ENABLED=false)
    # without colliding with prod's :8000. When both are off, a stop-signal wait owns lifecycle.
    http_server = None
    fastapi_app = create_http_app(notifier=notifier)
    if fastapi_app is not None:
        http_server = uvicorn.Server(
            uvicorn.Config(
                fastapi_app,
                host="0.0.0.0",
                port=config.HTTP_PORT,
                log_level="warning",
                ws_ping_interval=LIVE_WS_PING_INTERVAL_S,
                ws_ping_timeout=LIVE_WS_PING_INTERVAL_S,
            )
        )

    # Init APScheduler and register the heartbeat job before the channel comes
    # up, so an inbound turn can never observe a missing scheduler. Jobs don't
    # run until scheduler.start() below.
    scheduler = init_scheduler()
    if config.HEARTBEAT_ENABLED:
        add_heartbeat(run_heartbeat)
        add_dream(dream.run_scheduled)
        add_weekly_dream(dream.run_weekly_scheduled)
        signal_store.add_listener(trigger_gates.notify_signal)

    # Channel up: binds the outbox loop and starts inbound handling, so
    # everything after this point (past-due reminders, scheduler jobs) can send.
    await stack.start()

    # Second channel, if built: start its poll loop (a background task). The
    # primary channel's start() already bound the shared outbox loop.
    if app_stack is not None:
        await app_stack.start()
        logger.info("jarvis-app channel active (hub polling).")

    records_worker = None
    try:
        # Re-arm stored triggers. Skipped when reminders are disabled — staging
        # must not re-fire the owner's real events. Hold references to past-due
        # runs so they can't be GC'd.
        _past_due_tasks = restore_pending() if config.REMINDERS_ENABLED else []

        scheduler.start()
        records_worker = file_worker.start()
        # A restart across the morning slot would otherwise skip the day's
        # log and suggestions: APScheduler keeps no record of a run it never saw. The
        # reference keeps the task from being collected.
        _catch_up = None
        if config.HEARTBEAT_ENABLED and dream.catch_up_due():
            _catch_up = asyncio.get_running_loop().create_task(dream.run_scheduled())
        _weekly_catch_up = None
        if config.HEARTBEAT_ENABLED and dream.weekly_catch_up_due():
            _weekly_catch_up = asyncio.get_running_loop().create_task(dream.run_weekly_scheduled())
        if config.HEARTBEAT_ENABLED:
            # Next fire time in the boot block: makes the phase checkable at a
            # glance instead of waiting for the first tick to hit the journal.
            next_run = getattr(scheduler.get_job("heartbeat"), "next_run_time", None)
            logger.info(
                "Scheduler started. Heartbeat every %dh on the hour (UTC); next tick %s.",
                heartbeat_state.TICK_INTERVAL_HOURS,
                next_run.isoformat() if next_run else "unknown",
            )
        else:
            logger.info("Scheduler started. Heartbeat disabled.")
        if http_server is not None:
            surfaces = [
                name
                for name, on in (
                    ("webhook", config.WEBHOOK_ENABLED),
                    ("live_ws", config.LIVE_WS_ENABLED),
                )
                if on
            ]
            logger.info(
                "Jarvis is online. Channel active. HTTP server (%s) on :%d.",
                "+".join(surfaces),
                config.HTTP_PORT,
            )
        else:
            logger.info("Jarvis is online. Channel active. HTTP server disabled.")
        # The full provenance block is the LAST startup line, so `journalctl -n`/
        # `systemctl status` show it in the tail without scrolling past boot noise.
        logger.info("%s", _provenance_block(provenance))

        if http_server is not None:
            # uvicorn owns the process lifecycle: serve() blocks until SIGINT/SIGTERM.
            await http_server.serve()
        else:
            # No webhook to block on — wait on a stop signal so the channel and
            # scheduler keep running, then fall through to graceful shutdown.
            stop = asyncio.Event()
            loop = asyncio.get_running_loop()
            for sig in (signal.SIGINT, signal.SIGTERM):
                loop.add_signal_handler(sig, stop.set)
            await stop.wait()
    finally:
        logger.info("Shutdown signal received. Stopping channel...")
        scheduler.shutdown(wait=False)
        if records_worker is not None:
            records_worker.cancel()
        if app_stack is not None:
            await app_stack.stop()
        await stack.stop()

    logger.info("Jarvis shut down cleanly.")


if __name__ == "__main__":
    asyncio.run(main())
