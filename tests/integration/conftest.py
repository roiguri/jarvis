"""Cross-component integration test fixtures wiring the real agent gateway
(`agent/gateway/channels/jarvis_app/`) against the real hub FastAPI app
(`hub/jarvis_app_backend/`) in-process via `httpx.ASGITransport`.

Nothing here imports across `agent/` ↔ `hub/` inside either production package;
this suite lives outside both component trees and runs in its own CI job.
"""

from __future__ import annotations

import asyncio
import atexit
import contextlib
import os
import shutil
import sys
import tempfile
from collections.abc import Awaitable, Callable
from pathlib import Path
from typing import Any

import httpx
import pytest
from argon2 import PasswordHasher

REPO_ROOT = Path(__file__).resolve().parents[2]
AGENT_DIR = REPO_ROOT / "agent"
if str(AGENT_DIR) not in sys.path:
    sys.path.insert(0, str(AGENT_DIR))

# `agent/config.py` refuses to import without `JARVIS_ROOT` so tests can never
# accidentally touch a live instance's state directory.
if "JARVIS_ROOT" not in os.environ:
    _TEMP_JARVIS_ROOT = tempfile.mkdtemp(prefix="jarvis-integration-root-")
    os.environ["JARVIS_ROOT"] = _TEMP_JARVIS_ROOT
    atexit.register(shutil.rmtree, _TEMP_JARVIS_ROOT, True)

# Import hub app + db
# Import real agent gateway components + register real commands and apps
import config as agent_config
from gateway import outbox as outbox_mod
from gateway.base import InboundMessage
from gateway.channels.jarvis_app.channel import JarvisAppChannel
from gateway.channels.jarvis_app.client import HubClient
from gateway.channels.jarvis_app.confirmation import AppConfirmationUI
from gateway.channels.jarvis_app.router import JarvisAppInboundRouter
from gateway.commands import handlers as _command_handlers  # noqa: F401
from gateway.commands.router import try_handle_command
from gateway.confirmation.store import InMemoryConfirmationStore
from gateway.outbox import Outbox
from jarvis_app_backend import db as hub_db
from jarvis_app_backend.app import app as hub_app
from jarvis_app_backend.apps.registry import AppRegistry
from jarvis_app_backend.apps.relay import QueryRelay
from jarvis_app_backend.auth import db as hub_auth_db
from jarvis_app_backend.auth import passwords as hub_passwords
from jarvis_app_backend.auth.ratelimit import MAX_IP_FAILURES, RateLimiter
from jarvis_app_backend.auth.throttle import HashThrottle
from jarvis_app_backend.bot.notifier import UpdateNotifier
from jarvis_app_backend.commands import CommandRegistry
from jarvis_app_backend.config import load_config as load_hub_config
from jarvis_app_backend.events import EventHub
from jarvis_app_backend.push.sender import NoopSender

PASSWORD = "integration-test-password-123"
AGENT_TOKEN = "integration-test-agent-token"
OWNER_ID = "owner-1"


@pytest.fixture(autouse=True)
def _isolated_hub_and_agent_state(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> Path:
    """Give every test a fresh SQLite DB, attachments dir, hub in-memory state,
    and isolated agent MEMORY_DIR."""
    # Cheap Argon2 so login stays fast in tests
    cheap = PasswordHasher(time_cost=1, memory_cost=8, parallelism=1, hash_len=16, salt_len=8)
    monkeypatch.setattr(hub_passwords, "_hasher", cheap)
    hub_passwords._dummy_hash.cache_clear()

    # Fresh Hub storage & config
    storage_dir = tmp_path / "hub_storage"
    storage_dir.mkdir()
    config_file = tmp_path / "hub_config.yaml"
    config_file.write_text(f"storage_dir: {storage_dir}\nagent_token: {AGENT_TOKEN}\n")
    monkeypatch.setenv("JARVIS_APP_CONFIG", str(config_file))

    db_path = storage_dir / "jarvis.sqlite"
    hub_db.init_db(db_path)
    load_hub_config().attachments_dir.mkdir(parents=True, exist_ok=True)
    conn = hub_db.connect(db_path)
    try:
        hub_app.state.history_epoch = hub_db.read_history_epoch(conn)
    finally:
        conn.close()

    # Reset all process-lifetime Hub singletons
    hub_app.state.rate_limiter = RateLimiter()
    hub_app.state.ip_rate_limiter = RateLimiter(max_failures=MAX_IP_FAILURES)
    hub_app.state.hash_throttle = HashThrottle()
    hub_app.state.event_hub = EventHub()
    hub_app.state.update_notifier = UpdateNotifier()
    hub_app.state.command_registry = CommandRegistry()
    hub_app.state.app_registry = AppRegistry()
    hub_app.state.query_relay = QueryRelay()
    hub_app.state.push_sender = NoopSender()
    hub_app.state.push_tasks = set()

    # Isolate agent MEMORY_DIR so mini-app queries never touch real user files
    memory_dir = tmp_path / "memory"
    memory_dir.mkdir()
    monkeypatch.setattr(agent_config, "MEMORY_DIR", str(memory_dir))

    yield db_path

    hub_passwords._dummy_hash.cache_clear()


@pytest.fixture
def memory_dir(tmp_path: Path) -> Path:
    return tmp_path / "memory"


@pytest.fixture
async def device_client(_isolated_hub_and_agent_state: Path) -> httpx.AsyncClient:
    """Authenticated Android-like HTTP client against the in-process Hub."""
    db_path = _isolated_hub_and_agent_state
    conn = hub_db.connect(db_path)
    try:
        hub_auth_db.create_user(
            conn, "testuser", hub_passwords.hash_password(PASSWORD), "Test User"
        )
    finally:
        conn.close()

    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=hub_app), base_url="http://hub.test"
    ) as client:
        r = await client.post(
            "/v1/auth/login",
            json={"username": "testuser", "password": PASSWORD, "device_name": "Test Pixel"},
        )
        assert r.status_code == 200, r.text
        client.headers["Authorization"] = f"Bearer {r.json()['device_token']}"
        yield client


class IntegrationStack:
    """Holds the live agent-side gateway objects connected to the in-process Hub."""

    def __init__(
        self,
        hub_client: HubClient,
        channel: JarvisAppChannel,
        outbox: Outbox,
        confirmation_ui: AppConfirmationUI,
        confirmation_store: InMemoryConfirmationStore,
        router: JarvisAppInboundRouter,
        received_inbounds: list[InboundMessage],
    ) -> None:
        self.hub_client = hub_client
        self.channel = channel
        self.outbox = outbox
        self.confirmation_ui = confirmation_ui
        self.confirmation_store = confirmation_store
        self.router = router
        self.received_inbounds = received_inbounds


@contextlib.asynccontextmanager
async def running_agent_stack(
    llm_stub: Callable[[InboundMessage], Awaitable[str | None]] | None = None,
    *,
    poll_timeout: float = 1.5,
    on_device_signal: Callable[[str, str, dict | None], Awaitable[None]] | None = None,
    on_signals_sync: Callable[[list[dict]], Awaitable[None]] | None = None,
):
    """Boot the real agent jarvis-app stack against the in-process Hub."""
    received: list[InboundMessage] = []

    async def _default_llm(inbound: InboundMessage) -> str:
        return f"LLM reply to: {inbound.user_text}"

    llm = llm_stub or _default_llm

    async def on_message(inbound: InboundMessage) -> str | None:
        cmd_reply = await try_handle_command(inbound)
        if cmd_reply is not None:
            return cmd_reply
        received.append(inbound)
        return await llm(inbound)

    hub_client = HubClient("http://hub.test", AGENT_TOKEN, poll_timeout=poll_timeout)
    # Swap transport to in-process ASGI app while keeping real HubClient logic intact
    await hub_client._client.aclose()
    hub_client._client = httpx.AsyncClient(
        transport=httpx.ASGITransport(app=hub_app),
        base_url="http://hub.test",
        headers={"Authorization": f"Bearer {AGENT_TOKEN}"},
        timeout=None,
    )

    channel = JarvisAppChannel(hub_client, owner_id=OWNER_ID)
    outbox = Outbox(channel)
    outbox_mod.bind_loop(asyncio.get_running_loop())

    confirmation_ui = AppConfirmationUI(hub_client)
    confirmation_store = InMemoryConfirmationStore(
        ui=confirmation_ui,
        outbox=outbox,
        owner_thread_id=channel.owner_thread_id,
    )
    confirmation_ui.bind_store(confirmation_store)

    router = JarvisAppInboundRouter(
        channel=channel,
        client=hub_client,
        on_message=on_message,
        confirmation_ui=confirmation_ui,
        on_device_signal=on_device_signal,
        on_signals_sync=on_signals_sync,
    )

    task = asyncio.create_task(router.run())
    # Give router a moment to complete _check_contract + _declare_all + first poll
    await asyncio.sleep(0.1)
    stack = IntegrationStack(
        hub_client=hub_client,
        channel=channel,
        outbox=outbox,
        confirmation_ui=confirmation_ui,
        confirmation_store=confirmation_store,
        router=router,
        received_inbounds=received,
    )
    try:
        yield stack
    finally:
        router.request_stop()
        with contextlib.suppress(TimeoutError):
            await asyncio.wait_for(task, timeout=5.0)
        if not task.done():
            task.cancel()
            with contextlib.suppress(asyncio.CancelledError):
                await task
        await hub_client.aclose()


async def wait_for_messages(
    device_client: httpx.AsyncClient,
    predicate: Callable[[list[dict[str, Any]]], Any],
    *,
    timeout: float = 4.0,
) -> Any:
    """Poll `GET /v1/messages` until `predicate(items)` returns a non-None value."""
    loop = asyncio.get_running_loop()
    deadline = loop.time() + timeout
    while loop.time() < deadline:
        items = (await device_client.get("/v1/messages")).json()["items"]
        found = predicate(items)
        if found is not None:
            return found
        await asyncio.sleep(0.02)
    raise AssertionError("timed out waiting for expected message state on hub")
