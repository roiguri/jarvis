"""Unit tests for Slice 2: JarvisLiveBridge, HubClient WS URLs, router dispatch,
and Agent Live prompt/flush helpers."""

from __future__ import annotations

import asyncio
import json
from contextlib import asynccontextmanager
from types import SimpleNamespace
from unittest.mock import AsyncMock

import pytest
from langchain_core.messages import AIMessage, HumanMessage
from websockets.exceptions import ConnectionClosed
from websockets.frames import Close

from gateway.channels.jarvis_app.client import HubClient
from gateway.channels.jarvis_app.live import (
    FRAME_MIC_PCM_16K,
    FRAME_VOICE_PCM_24K,
    WS_CLOSE_UNKNOWN_SESSION,
    JarvisLiveBridge,
    LiveCallbacks,
)
from gateway.channels.jarvis_app.router import JarvisAppInboundRouter


class _FakeHubWS:
    def __init__(self, incoming: list[bytes | str]) -> None:
        self._incoming = list(incoming)
        self.sent: list[bytes | str] = []

    def __aiter__(self):
        return self

    async def __anext__(self) -> bytes | str:
        if not self._incoming:
            await asyncio.sleep(0.05)
            raise StopAsyncIteration
        return self._incoming.pop(0)

    async def send(self, data: bytes | str) -> None:
        self.sent.append(data)


class _FakeGeminiSession:
    def __init__(self, responses: list[object]) -> None:
        self._responses = list(responses)
        self.realtime_inputs: list[dict] = []
        self.tool_responses: list[object] = []
        self.client_contents: list[dict] = []

    async def send_realtime_input(self, **kwargs) -> None:
        self.realtime_inputs.append(kwargs)

    async def send_tool_response(self, **kwargs) -> None:
        self.tool_responses.append(kwargs)

    async def send_client_content(self, **kwargs) -> None:
        self.client_contents.append(kwargs)

    async def receive(self):
        while self._responses:
            yield self._responses.pop(0)
        await asyncio.sleep(0.2)


def _make_fake_genai(session: _FakeGeminiSession):
    class _FakeLive:
        @asynccontextmanager
        async def connect(self, *, model: str, config):
            self.last_model = model
            self.last_config = config
            yield session

    live = _FakeLive()
    client = SimpleNamespace(aio=SimpleNamespace(live=live))
    return lambda _api_key: client, live


def test_hub_client_live_ws_url() -> None:
    c_https = HubClient("https://hub.example.ts.net/", "tok")
    assert c_https.live_ws_url("live_123") == "wss://hub.example.ts.net/bot/v1/live/live_123"
    assert c_https.ws_auth_headers() == {"Authorization": "Bearer tok"}

    c_http = HubClient("http://127.0.0.1:8000", "tok")
    assert c_http.live_ws_url("live_123") == "ws://127.0.0.1:8000/bot/v1/live/live_123"


@pytest.mark.asyncio
async def test_bridge_voice_only_turn_audio_and_flush() -> None:
    hub_client = SimpleNamespace(
        live_ws_url=lambda sid: f"ws://hub/bot/v1/live/{sid}",
        ws_auth_headers=lambda: {"Authorization": "Bearer tok"},
        send_message=AsyncMock(),
        download_attachment=AsyncMock(),
    )
    flushed: list[list[tuple[str, str]]] = []

    async def _build_prompt() -> str:
        return "You are Jarvis."

    async def _run_turn(req: str, prior: list[tuple[str, str]]) -> str:
        raise AssertionError("ask_jarvis should not run on chitchat turn")

    async def _flush_turns(turns: list[tuple[str, str]]) -> int:
        flushed.append(turns)
        return len(turns)

    hub_ws = _FakeHubWS([bytes([FRAME_MIC_PCM_16K]) + b"\x01\x02\x03\x04"])
    gemini_session = _FakeGeminiSession(
        [
            SimpleNamespace(
                server_content=SimpleNamespace(
                    model_turn=SimpleNamespace(
                        parts=[SimpleNamespace(inline_data=SimpleNamespace(data=b"\xaa\xbb"))]
                    ),
                    input_transcription=SimpleNamespace(text="Hey Jarvis"),
                    output_transcription=SimpleNamespace(text="Hey Roi, how can I help?"),
                    interrupted=False,
                    turn_complete=True,
                ),
                tool_call=None,
            )
        ]
    )
    genai_factory, fake_live = _make_fake_genai(gemini_session)

    @asynccontextmanager
    async def _fake_ws_connect(url, additional_headers=None):
        yield hub_ws

    bridge = JarvisLiveBridge(
        hub_client,
        LiveCallbacks(build_prompt=_build_prompt, run_turn=_run_turn, flush_turns=_flush_turns),
        model="gemini-4-live",
        api_key="test-key",
        ws_connector=_fake_ws_connect,
        genai_client_factory=genai_factory,
    )
    await bridge.run_session("live_01", voice="Orus")

    assert fake_live.last_model == "gemini-4-live"
    assert any(isinstance(m, str) and json.loads(m).get("type") == "ready" for m in hub_ws.sent)
    assert bytes([FRAME_VOICE_PCM_24K]) + b"\xaa\xbb" in hub_ws.sent
    assert len(gemini_session.realtime_inputs) == 1
    assert gemini_session.realtime_inputs[0]["audio"].data == b"\x01\x02\x03\x04"

    # Voice-only turn posted to unified timeline and flushed on session end
    posted = [call.args[0] for call in hub_client.send_message.call_args_list]
    assert posted == [
        {"role": "user", "meta": {"source": "live"}, "text": "Hey Jarvis"},
        {"role": "assistant", "meta": {"source": "live"}, "text": "Hey Roi, how can I help?"},
    ]
    assert flushed == [[("Hey Jarvis", "Hey Roi, how can I help?")]]


@pytest.mark.asyncio
async def test_bridge_ask_jarvis_tool_ordering_no_double_flush_and_image_vision() -> None:
    events: list[str] = []
    hub_client = SimpleNamespace(
        live_ws_url=lambda sid: f"ws://hub/bot/v1/live/{sid}",
        ws_auth_headers=lambda: {"Authorization": "Bearer tok"},
        send_message=AsyncMock(side_effect=lambda p: events.append(f"post:{p['role']}")),
        download_attachment=AsyncMock(return_value=(b"\xff\xd8jpeg", "image/jpeg")),
    )
    seen_prior: list[list[tuple[str, str]]] = []

    async def _run_turn(req: str, prior: list[tuple[str, str]]) -> str:
        events.append(f"run_turn:{req}")
        seen_prior.append(prior)
        return "Severance S02E09 is ready on Plex."

    hub_ws = _FakeHubWS(
        [json.dumps({"type": "image_attachment", "attachment_id": "att_01J0000000000000000000000"})]
    )
    gemini_session = _FakeGeminiSession(
        [
            # 1. Prior chitchat turn
            SimpleNamespace(
                server_content=SimpleNamespace(
                    model_turn=None,
                    input_transcription=SimpleNamespace(text="Hi there"),
                    output_transcription=SimpleNamespace(text="Hi Roi!"),
                    interrupted=False,
                    turn_complete=True,
                ),
                tool_call=None,
            ),
            # 2. Tool-backed turn
            SimpleNamespace(
                server_content=SimpleNamespace(
                    model_turn=None,
                    input_transcription=SimpleNamespace(text="Check Severance"),
                    output_transcription=None,
                    interrupted=False,
                    turn_complete=False,
                ),
                tool_call=SimpleNamespace(
                    function_calls=[
                        SimpleNamespace(
                            id="call_1",
                            name="ask_jarvis",
                            args={"request": "Check if Severance downloaded"},
                        )
                    ]
                ),
            ),
        ]
    )
    genai_factory, _ = _make_fake_genai(gemini_session)

    @asynccontextmanager
    async def _fake_ws_connect(url, additional_headers=None):
        yield hub_ws

    bridge = JarvisLiveBridge(
        hub_client,
        LiveCallbacks(
            build_prompt=AsyncMock(return_value="prompt"),
            run_turn=_run_turn,
            flush_turns=AsyncMock(return_value=0),
        ),
        api_key="test-key",
        ws_connector=_fake_ws_connect,
        genai_client_factory=genai_factory,
    )
    await bridge.run_session("live_02")

    # Photo bytes sent to Gemini native vision via send_client_content
    assert any(
        getattr(part, "inline_data", None) is not None
        for call in gemini_session.client_contents
        for turn in (call.get("turns") or [])
        for part in (getattr(turn, "parts", None) or [])
    )
    # User utterance posted BEFORE run_turn; assistant result posted AFTER
    assert events.index("post:user") < events.index("run_turn:Check if Severance downloaded")
    assert events[-1] == "post:assistant"
    # Only the prior chitchat turn was passed to run_turn (never the triggering utterance)
    assert seen_prior == [[("Hi there", "Hi Roi!")]]


@pytest.mark.asyncio
async def test_bridge_4404_stale_session_is_harmless() -> None:
    hub_client = SimpleNamespace(
        live_ws_url=lambda sid: f"ws://hub/bot/v1/live/{sid}",
        ws_auth_headers=lambda: {"Authorization": "Bearer tok"},
        send_message=AsyncMock(),
    )

    @asynccontextmanager
    async def _fail_4404(url, additional_headers=None):
        raise ConnectionClosed(Close(WS_CLOSE_UNKNOWN_SESSION, "unknown_session"), None)
        yield  # pragma: no cover

    bridge = JarvisLiveBridge(
        hub_client,
        LiveCallbacks(
            build_prompt=AsyncMock(return_value="p"),
            run_turn=AsyncMock(return_value="ok"),
            flush_turns=AsyncMock(return_value=0),
        ),
        api_key="test-key",
        ws_connector=_fail_4404,
    )
    # Should return cleanly without raising
    await bridge.run_session("live_stale")


@pytest.mark.asyncio
async def test_router_dispatches_live_session_immediately() -> None:
    started: list[tuple[str, str | None]] = []
    ready = asyncio.Event()

    async def _on_live(sid: str, voice: str | None) -> None:
        started.append((sid, voice))
        ready.set()

    router = JarvisAppInboundRouter(
        channel=SimpleNamespace(),
        client=SimpleNamespace(),
        on_message=AsyncMock(),
        confirmation_ui=SimpleNamespace(),
        on_live_session=_on_live,
    )
    router._dispatch_live_session(
        {"type": "live_session_requested", "session_id": "live_abc", "voice": "Charon"}
    )
    await asyncio.wait_for(ready.wait(), timeout=2.0)
    assert started == [("live_abc", "Charon")]


def test_build_live_system_prompt_excludes_skills_and_flush_writes_pairs(monkeypatch) -> None:
    import agent as agent_mod

    prompt = agent_mod.build_live_system_prompt()
    assert "--- Live Voice Mode ---" in prompt
    assert "activate_skill" not in prompt

    captured: list[tuple[dict, dict, str]] = []

    def _fake_update_state(cfg, values, as_node=None):
        captured.append((cfg, values, as_node))

    monkeypatch.setattr(agent_mod.agent_executor, "update_state", _fake_update_state)
    monkeypatch.setattr(agent_mod.episodes_record, "turn_input", lambda **kw: None)
    monkeypatch.setattr(agent_mod.episodes_record, "turn_steps", lambda **kw: None)

    count = agent_mod.flush_live_turns(
        "owner",
        [("Hey Jarvis", "Hey Roi"), ("", "ignored")],
        channel="jarvis-app",
    )
    assert count == 1
    assert len(captured) == 1
    cfg, values, as_node = captured[0]
    assert cfg == {"configurable": {"thread_id": "owner"}}
    assert as_node == "llm"
    msgs = values["messages"]
    assert len(msgs) == 2
    assert isinstance(msgs[0], HumanMessage)
    assert isinstance(msgs[1], AIMessage)
    assert "Hey Jarvis" in msgs[0].content
    assert msgs[1].content == "Hey Roi"


@pytest.mark.asyncio
async def test_proactive_voice_hook_injects_without_double_posting_and_is_error_safe() -> None:
    from gateway.channels.jarvis_app.channel import JarvisAppChannel

    hub_client = SimpleNamespace(
        live_ws_url=lambda sid: f"ws://hub/bot/v1/live/{sid}",
        ws_auth_headers=lambda: {"Authorization": "Bearer tok"},
        send_message=AsyncMock(),
    )
    bridge = JarvisLiveBridge(
        hub_client,
        LiveCallbacks(
            build_prompt=AsyncMock(return_value="p"),
            run_turn=AsyncMock(return_value="ok"),
            flush_turns=AsyncMock(return_value=0),
        ),
        api_key="test-key",
    )
    # Inactive bridge returns False cleanly
    assert await bridge.inject_proactive("Meeting in 10 min", event="reminder") is False

    # Active bridge injects client content and sets proactive_turn=True
    fake_gemini = SimpleNamespace(send_client_content=AsyncMock())
    state = {"user_buf": "", "assistant_buf": "", "used_tool": False, "proactive_turn": False}
    bridge._active_gemini = fake_gemini
    bridge._active_ws_closed = asyncio.Event()
    bridge._active_state = state

    assert await bridge.inject_proactive("Meeting in 10 min", event="reminder") is True
    assert state["proactive_turn"] is True
    fake_gemini.send_client_content.assert_awaited_once()

    # Channel.send_to_owner posts to Hub and swallows any hook exception
    async def _boom(text: str, event: str | None) -> None:
        raise RuntimeError("ws dropped")

    channel = JarvisAppChannel(hub_client, "owner", on_proactive_send=_boom)
    await channel.send_to_owner("Take out trash", event="reminder")
    await channel.send("owner", "Logged Test Form")
    await asyncio.sleep(0)  # let fire-and-forget tasks run
    assert hub_client.send_message.await_count == 2


def test_build_live_config_sets_language_hints_and_vad(monkeypatch):
    from google.genai import types

    from gateway.channels.jarvis_app.live import _build_live_config

    monkeypatch.delenv("JARVIS_LIVE_LANGUAGES", raising=False)
    cfg = _build_live_config("You are Jarvis", "Charon")
    assert cfg.input_audio_transcription.language_codes == ["en-US", "he-IL", "es-ES"]
    assert cfg.output_audio_transcription.language_codes == ["en-US", "he-IL", "es-ES"]
    aad = cfg.realtime_input_config.automatic_activity_detection
    assert aad.start_of_speech_sensitivity == types.StartSensitivity.START_SENSITIVITY_LOW
    assert aad.prefix_padding_ms == 300
    assert aad.silence_duration_ms is None

    monkeypatch.setenv("JARVIS_LIVE_LANGUAGES", "en-US, he-IL")
    cfg_override = _build_live_config("You are Jarvis", "Charon")
    assert cfg_override.input_audio_transcription.language_codes == ["en-US", "he-IL"]
