"""Unit tests for parameterized Live callbacks, generalized pipeline prompt, and HTTP/WS server."""

from __future__ import annotations

import os
import subprocess
import sys
from pathlib import Path

import httpx
import pytest

import main as main_mod
import principals

AGENT_DIR = Path(__file__).resolve().parents[1]


class _DummyNotifier:
    async def reset_timer(self, key: str) -> None:
        pass


def test_live_pipeline_prompt_is_caller_agnostic() -> None:
    text = (AGENT_DIR / "prompts" / "live_pipeline.md").read_text(encoding="utf-8")
    assert "the caller cut in" in text
    assert "Roi" not in text


@pytest.mark.asyncio
async def test_make_live_callbacks_routes_household_caller_and_channel(monkeypatch) -> None:
    captured: list[dict] = []

    async def _fake_run_owner_turn(user_text: str, thread_id: str, **kwargs) -> str:
        captured.append({"user_text": user_text, "thread_id": thread_id, **kwargs})
        return "Lights are on."

    monkeypatch.setattr(main_mod, "run_owner_turn", _fake_run_owner_turn)

    household_caller = principals.Caller(
        id="ipad_wall",
        tier="household",
        display_name="Living Room",
        room="living_room",
    )
    callbacks = main_mod.make_live_callbacks(caller=household_caller, channel="live_ws")
    assert callbacks.run_pipeline_turn is not None
    reply = await callbacks.run_pipeline_turn("turn on the lights", [])
    assert reply == "Lights are on."
    assert len(captured) == 1
    assert captured[0]["thread_id"] == household_caller.thread_id
    assert captured[0]["channel"] == "live_ws"
    assert captured[0]["caller"] is household_caller
    assert captured[0]["source"] == "live_pipeline"

    # Gemini-Live-only owner hooks fail closed for non-owner callers.
    with pytest.raises(ValueError, match="owner-only"):
        await callbacks.build_prompt()
    with pytest.raises(ValueError, match="owner-only"):
        await callbacks.record_turns([("hi", "hello")])


@pytest.mark.asyncio
async def test_make_live_callbacks_defaults_to_owner_on_jarvis_app(monkeypatch) -> None:
    captured: list[dict] = []

    async def _fake_run_owner_turn(user_text: str, thread_id: str, **kwargs) -> str:
        captured.append({"user_text": user_text, "thread_id": thread_id, **kwargs})
        return "Done."

    monkeypatch.setattr(main_mod, "run_owner_turn", _fake_run_owner_turn)

    callbacks = main_mod.make_live_callbacks()
    assert callbacks.run_pipeline_turn is not None
    await callbacks.run_pipeline_turn("hello", [])
    assert captured[0]["thread_id"] == "owner"
    assert captured[0]["channel"] == "jarvis-app"
    assert captured[0]["caller"].is_owner is True


@pytest.mark.asyncio
async def test_create_http_app_matrix() -> None:
    notifier = _DummyNotifier()

    # Neither enabled -> no server.
    assert (
        main_mod.create_http_app(notifier=notifier, webhook_enabled=False, live_ws_enabled=False)
        is None
    )

    # Webhooks only -> /webhook/arr mounted.
    wh_only = main_mod.create_http_app(
        notifier=notifier, webhook_enabled=True, live_ws_enabled=False
    )
    assert wh_only is not None
    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=wh_only), base_url="http://agent.test"
    ) as client:
        r = await client.post("/webhook/arr", json={"eventType": "Test"})
        assert r.status_code == 200

    # Live WS only (staging mode) -> FastAPI app created, /webhook/arr NOT mounted.
    lws_only = main_mod.create_http_app(
        notifier=notifier, webhook_enabled=False, live_ws_enabled=True
    )
    assert lws_only is not None
    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=lws_only), base_url="http://agent.test"
    ) as client:
        r = await client.post("/webhook/arr", json={"eventType": "Test"})
        assert r.status_code == 404

    # Both enabled (prod mode) -> /webhook/arr mounted.
    both = main_mod.create_http_app(notifier=notifier, webhook_enabled=True, live_ws_enabled=True)
    assert both is not None
    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=both), base_url="http://agent.test"
    ) as client:
        r = await client.post("/webhook/arr", json={"eventType": "Test"})
        assert r.status_code == 200


def test_config_http_port_and_live_ws_env_precedence(tmp_path) -> None:
    def _probe(extra_env: dict[str, str]) -> str:
        env = {
            k: v
            for k, v in os.environ.items()
            if k not in ("JARVIS_HTTP_PORT", "JARVIS_WEBHOOK_PORT", "JARVIS_LIVE_WS_ENABLED")
        }
        env["JARVIS_ROOT"] = str(tmp_path)
        env.update(extra_env)
        out = subprocess.check_output(
            [
                sys.executable,
                "-c",
                "import config; print(config.LIVE_WS_ENABLED, config.HTTP_PORT, config.WEBHOOK_PORT)",
            ],
            cwd=str(AGENT_DIR),
            env=env,
            text=True,
        )
        return out.strip()

    assert _probe({}) == "False 8000 8000"
    assert _probe({"JARVIS_WEBHOOK_PORT": "8090"}) == "False 8090 8090"
    assert (
        _probe(
            {
                "JARVIS_WEBHOOK_PORT": "8090",
                "JARVIS_HTTP_PORT": "8001",
                "JARVIS_LIVE_WS_ENABLED": "true",
            }
        )
        == "True 8001 8001"
    )


def test_provenance_block_includes_live_ws_and_keeps_anchor() -> None:
    block = main_mod._provenance_block(
        {
            "branch": "main",
            "sha": "abc1234",
            "dirty": False,
            "subject": "test",
            "date": "2026-12-27",
            "deploy": "none",
            "detached": False,
            "root": "/tmp/jarvis",
            "instance": "staging",
            "heartbeat": False,
            "reminders": False,
            "webhook": False,
            "live_ws": True,
            "http_port": 8001,
            "webhook_port": 8001,
        }
    )
    assert block.startswith("Running code:\n")
    assert "webhook=off live_ws=on :8001" in block
