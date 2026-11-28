"""Generate (or check) golden Hub -> Android wire fixtures in `docs/contracts/fixtures/`.

Drives the real FastAPI `app` + SQLite DB in-process via `httpx.ASGITransport`
and captures real Hub-emitted JSON payloads for `/v1/*` endpoints and SSE events.
Android JVM tests read these exact committed files through the real Kotlinx
Serialization DTOs and `ChatEventHandler`, catching Hub -> Android wire drift
without needing a live Hub or Android emulator in CI.

Usage:
    python scripts/export_wire_fixtures.py           # write fixtures
    python scripts/export_wire_fixtures.py --check   # exit 1 if any fixture drifted
"""

from __future__ import annotations

import asyncio
import difflib
import json
import os
import re
import sys
import tempfile
from pathlib import Path
from typing import Any

import httpx
from argon2 import PasswordHasher

from jarvis_app_backend import db
from jarvis_app_backend.app import app
from jarvis_app_backend.apps.registry import AppRegistry
from jarvis_app_backend.apps.relay import QueryRelay
from jarvis_app_backend.auth import db as auth_db
from jarvis_app_backend.auth import passwords
from jarvis_app_backend.auth.ratelimit import MAX_IP_FAILURES, RateLimiter
from jarvis_app_backend.auth.throttle import HashThrottle
from jarvis_app_backend.bot.notifier import UpdateNotifier
from jarvis_app_backend.commands import CommandRegistry
from jarvis_app_backend.config import load_config
from jarvis_app_backend.events import EventHub
from jarvis_app_backend.push.sender import NoopSender

REPO_ROOT = Path(__file__).resolve().parents[2]
FIXTURES_DIR = REPO_ROOT / "docs" / "contracts" / "fixtures"

_AGENT_TOKEN = "wire-fixture-agent-token"
_PASSWORD = "wire-fixture-password"
_FIXED_EPOCH = "00000000-0000-4000-8000-000000000001"
_FIXED_TS = "2026-11-28T12:00:00+00:00"
_ATT_RE = re.compile(r"^att_[0-9A-HJKMNP-TV-Z]{26}$")
_ISO_TS_RE = re.compile(r"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?(?:Z|[+-]\d{2}:\d{2})$")

# Minimal valid 1x1 PNG (67 bytes)
_PNG_1X1 = (
    b"\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR\x00\x00\x00\x01\x00\x00\x00\x01"
    b"\x08\x02\x00\x00\x00\x90wS\xde\x00\x00\x00\x0cIDATx\x9cc\xf8\xcf\xc0"
    b"\x00\x00\x03\x01\x01\x00\x18\xdd\x8d\xb0\x00\x00\x00\x00IEND\xaeB`\x82"
)


def _normalize(value: Any, att_map: dict[str, str]) -> Any:
    """Stabilize only non-deterministic timestamps and generated ULIDs so
    fixtures stay deterministic across runs while preserving wire shapes."""
    if isinstance(value, dict):
        return {k: _normalize(v, att_map) for k, v in value.items()}
    if isinstance(value, list):
        return [_normalize(v, att_map) for v in value]
    if isinstance(value, str):
        if _ATT_RE.match(value):
            if value not in att_map:
                att_map[value] = f"att_01J000000000000000000000{len(att_map) + 1:02d}"
            return att_map[value]
        if _ISO_TS_RE.match(value):
            return _FIXED_TS
    return value


async def _collect_fixtures() -> dict[str, Any]:
    prev_config = os.environ.get("JARVIS_APP_CONFIG")
    prev_hasher = passwords._hasher
    prev_publish = app.state.event_hub.publish

    with tempfile.TemporaryDirectory(prefix="jarvis-wire-fixtures-") as td:
        root = Path(td)
        storage_dir = root / "storage"
        storage_dir.mkdir()
        config_file = root / "config.yaml"
        config_file.write_text(
            f"storage_dir: {storage_dir}\nagent_token: {_AGENT_TOKEN}\n",
            encoding="utf-8",
        )
        os.environ["JARVIS_APP_CONFIG"] = str(config_file)
        passwords._hasher = PasswordHasher(
            time_cost=1, memory_cost=8, parallelism=1, hash_len=16, salt_len=8
        )
        passwords._dummy_hash.cache_clear()

        try:
            db_path = storage_dir / "jarvis.sqlite"
            db.init_db(db_path)
            load_config().attachments_dir.mkdir(parents=True, exist_ok=True)

            conn = db.connect(db_path)
            try:
                auth_db.create_user(
                    conn, "fixture_user", passwords.hash_password(_PASSWORD), "Fixture User"
                )
            finally:
                conn.close()

            # Reset process singletons and pin deterministic history_epoch
            app.state.rate_limiter = RateLimiter()
            app.state.ip_rate_limiter = RateLimiter(max_failures=MAX_IP_FAILURES)
            app.state.hash_throttle = HashThrottle()
            app.state.event_hub = EventHub()
            app.state.update_notifier = UpdateNotifier()
            app.state.command_registry = CommandRegistry()
            app.state.app_registry = AppRegistry()
            app.state.query_relay = QueryRelay()
            app.state.push_sender = NoopSender()
            app.state.push_tasks = set()
            app.state.history_epoch = _FIXED_EPOCH

            published_events: list[dict[str, Any]] = []
            app.state.event_hub.publish = published_events.append

            async with (
                httpx.AsyncClient(
                    transport=httpx.ASGITransport(app=app),
                    base_url="http://hub.fixture",
                ) as device,
                httpx.AsyncClient(
                    transport=httpx.ASGITransport(app=app),
                    base_url="http://hub.fixture",
                    headers={"Authorization": f"Bearer {_AGENT_TOKEN}"},
                ) as bot,
            ):
                # 1. Health
                health = (await device.get("/v1/health")).json()

                # Login device
                login = await device.post(
                    "/v1/auth/login",
                    json={
                        "username": "fixture_user",
                        "password": _PASSWORD,
                        "device_name": "Fixture Pixel",
                    },
                )
                assert login.status_code == 200, login.text
                device.headers["Authorization"] = f"Bearer {login.json()['device_token']}"

                # 2. Commands
                r = await bot.post(
                    "/bot/v1/commands",
                    json=[
                        {"name": "help", "description": "Show available commands"},
                        {"name": "clear", "description": "Start a fresh conversation"},
                    ],
                )
                assert r.status_code == 204, r.text
                commands = (await device.get("/v1/commands")).json()

                # 3. Apps
                r = await bot.post(
                    "/bot/v1/apps",
                    json=[
                        {
                            "ns": "memory",
                            "name": "Memory",
                            "entries": [
                                {"id": "list", "method": "GET", "params": ["path"]},
                                {"id": "read", "method": "GET", "params": ["path"]},
                            ],
                        }
                    ],
                )
                assert r.status_code == 204, r.text
                apps = (await device.get("/v1/apps")).json()

                # 4. Messages + attachments + blocks + reply quote + SSE events
                upload = await device.post(
                    "/v1/attachments",
                    files={"file": ("photo.png", _PNG_1X1, "image/png")},
                    data={"width": "320", "height": "240", "blur_preview": "AA=="},
                )
                assert upload.status_code == 201, upload.text
                att_id = upload.json()["id"]

                user_msg = await device.post(
                    "/v1/messages",
                    json={
                        "client_msg_id": "11111111-1111-4111-8111-111111111111",
                        "client_ts": _FIXED_TS,
                        "text": "Check this photo",
                        "attachment_ids": [att_id],
                    },
                )
                assert user_msg.status_code == 201, user_msg.text

                # Fetch & ack update so delivered_at is stamped and message_updated fires
                updates = (
                    await bot.get("/bot/v1/updates", params={"offset": 0, "timeout": 0})
                ).json()
                assert len(updates) == 1
                next_offset = updates[-1]["update_id"] + 1
                await bot.get("/bot/v1/updates", params={"offset": next_offset, "timeout": 0})

                # Ephemeral events
                await bot.post(
                    "/bot/v1/events",
                    json={"type": "agent_thinking", "data": {"ttl_ms": 10000}},
                )
                await bot.post(
                    "/bot/v1/events",
                    json={
                        "type": "tool_call_started",
                        "data": {"id": "tc_1", "name": "memory_search"},
                    },
                )
                await bot.post(
                    "/bot/v1/events",
                    json={
                        "type": "tool_call_result",
                        "data": {"id": "tc_1", "name": "memory_search", "status": "ok"},
                    },
                )

                # Assistant card block
                r = await bot.post(
                    "/bot/v1/messages",
                    json={
                        "text": "Summary ready.",
                        "meta": {"source": "agent"},
                        "blocks": [
                            {
                                "kind": "card",
                                "summary": "Tokyo Trip — Nov 28 - Dec 4",
                                "payload": {
                                    "title": "Tokyo Trip",
                                    "subtitle": "Nov 28 - Dec 4",
                                    "body": "Flight and hotel details ready.",
                                    "actions": [
                                        {"action_id": "open", "label": "View itinerary"},
                                    ],
                                },
                            }
                        ],
                    },
                )
                assert r.status_code == 201, r.text
                card_msg = r.json()

                # Assistant confirmation block (then resolved to confirmed)
                r = await bot.post(
                    "/bot/v1/messages",
                    json={
                        "blocks": [
                            {
                                "kind": "confirmation",
                                "summary": "Delete draft?",
                                "payload": {
                                    "callback_id": "cb-fixture-1",
                                    "body": "Delete draft?",
                                },
                            }
                        ]
                    },
                )
                assert r.status_code == 201, r.text
                confirm_msg = r.json()
                r = await bot.patch(
                    f"/bot/v1/messages/{confirm_msg['id']}",
                    json={"state": "confirmed"},
                )
                assert r.status_code == 200, r.text

                # Assistant form block (pending)
                r = await bot.post(
                    "/bot/v1/messages",
                    json={
                        "text": "Log your workout:",
                        "blocks": [
                            {
                                "kind": "form",
                                "summary": "Push day workout form",
                                "payload": {
                                    "callback_id": "form-fixture-1",
                                    "title": "Push day",
                                    "submit_label": "Log workout",
                                    "rows": [
                                        {
                                            "label": "Bench press",
                                            "fields": [
                                                {
                                                    "field_id": "reps",
                                                    "type": "number",
                                                    "unit": "reps",
                                                    "default": 8,
                                                }
                                            ],
                                        }
                                    ],
                                },
                            }
                        ],
                    },
                )
                assert r.status_code == 201, r.text

                # User reply quoting the card message
                r = await device.post(
                    "/v1/messages",
                    json={
                        "client_msg_id": "22222222-2222-4222-8222-222222222222",
                        "client_ts": _FIXED_TS,
                        "text": "Looks great!",
                        "reply_to": card_msg["id"],
                    },
                )
                assert r.status_code == 201, r.text

                history_page = (await device.get("/v1/messages")).json()

                # 5. Error envelope (real 422 validation error)
                bad = await device.post("/v1/messages", json={"unexpected_field": True})
                assert bad.status_code == 422
                error_envelope = bad.json()

            att_map: dict[str, str] = {}
            return {
                "health.json": _normalize(health, att_map),
                "commands.json": _normalize(commands, att_map),
                "apps.json": _normalize(apps, att_map),
                "history_page.json": _normalize(history_page, att_map),
                "error_envelope.json": _normalize(error_envelope, att_map),
                "sse_events.json": _normalize(published_events, att_map),
            }
        finally:
            app.state.event_hub.publish = prev_publish
            passwords._hasher = prev_hasher
            passwords._dummy_hash.cache_clear()
            if prev_config is None:
                os.environ.pop("JARVIS_APP_CONFIG", None)
            else:
                os.environ["JARVIS_APP_CONFIG"] = prev_config


def generate_fixtures() -> dict[str, str]:
    raw = asyncio.run(_collect_fixtures())
    return {name: json.dumps(payload, indent=2) + "\n" for name, payload in raw.items()}


def main(argv: list[str] | None = None) -> int:
    args = argv if argv is not None else sys.argv[1:]
    check = "--check" in args

    rendered = generate_fixtures()

    if check:
        drifted: list[str] = []
        for name, expected in sorted(rendered.items()):
            path = FIXTURES_DIR / name
            if not path.is_file():
                drifted.append(f"missing: {path.relative_to(REPO_ROOT)}")
                continue
            actual = path.read_text(encoding="utf-8")
            if actual != expected:
                diff = "".join(
                    difflib.unified_diff(
                        actual.splitlines(keepends=True),
                        expected.splitlines(keepends=True),
                        fromfile=f"{path.relative_to(REPO_ROOT)} (committed)",
                        tofile=f"{path.relative_to(REPO_ROOT)} (live hub)",
                    )
                )
                drifted.append(diff)
        if drifted:
            print(
                "Hub wire fixtures drifted from live Hub output. "
                "Regenerate with: python hub/scripts/export_wire_fixtures.py",
                file=sys.stderr,
            )
            for item in drifted:
                print(item, file=sys.stderr)
            return 1
        print(f"OK: {len(rendered)} Hub wire fixtures match live Hub output.")
        return 0

    FIXTURES_DIR.mkdir(parents=True, exist_ok=True)
    for name, content in sorted(rendered.items()):
        (FIXTURES_DIR / name).write_text(content, encoding="utf-8")
    print(f"Wrote {len(rendered)} Hub wire fixtures to {FIXTURES_DIR.relative_to(REPO_ROOT)}/")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
