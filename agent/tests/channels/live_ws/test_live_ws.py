"""Unit & FastAPI TestClient WebSocket integration tests for `WS /v1/live`."""

from __future__ import annotations

import asyncio
import struct
from collections.abc import AsyncIterator
from datetime import UTC, datetime, timedelta
from typing import Any

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from langchain_core.messages import AIMessage
from starlette.websockets import WebSocketDisconnect

import agent as agent_mod
import main as main_mod
import principals
import turn_context
from files import store as file_store
from gateway import factory
from gateway import outbox as outbox_mod
from gateway.base import LiveCallbacks
from gateway.channels.live_ws import (
    CHANNEL_NAME,
    DEFAULT_INITIAL_SKILLS,
    MAX_BINARY_FRAME_BYTES,
    WS_CLOSE_FORBIDDEN,
    WS_CLOSE_FRAME_TOO_LARGE,
    WS_CLOSE_IDLE_TIMEOUT,
    WS_CLOSE_REPLACED,
    WS_CLOSE_UNAUTHORIZED,
    FastAPILiveTransport,
    LiveWSServer,
    parse_live_ws_tokens,
)
from gateway.confirmation.store import InMemoryConfirmationStore
from gateway.live.transport import FRAME_MIC_PCM_16K, FRAME_VOICE_PCM_24K
from observability import load_turns
from tests.fakes import FakeLLM, tool_call
from tools.core import scheduling
from tools.files import library as files_library
from voice.vad import EnergyUtteranceDetector

# ---------------------------------------------------------------------------
# Helpers & fakes
# ---------------------------------------------------------------------------


def _pcm16_tone(amplitude: int, duration_ms: int, sample_rate: int = 16_000) -> bytes:
    """Constant-amplitude signed 16-bit PCM (exact RMS = amplitude / 32768)."""
    n_samples = (sample_rate * duration_ms) // 1000
    return struct.pack(f"<{n_samples}h", *([amplitude] * n_samples))


def _pcm16_silence(duration_ms: int, sample_rate: int = 16_000) -> bytes:
    return b"\x00" * ((sample_rate * 2 * duration_ms) // 1000)


class _FakeSTT:
    def __init__(self, transcript: str = "turn on the living room lights") -> None:
        self.transcript = transcript
        self.calls: list[bytes] = []

    async def transcribe(self, pcm16k: bytes) -> str:
        self.calls.append(pcm16k)
        return self.transcript


class _FakeTTS:
    model = "fake-tts"

    def __init__(self, pcm_chunk: bytes = b"\x01\x02" * 240) -> None:
        self.pcm_chunk = pcm_chunk
        self.calls: list[tuple[str, str]] = []

    async def synthesize(self, text: str, *, voice: str) -> AsyncIterator[bytes]:
        self.calls.append((text, voice))
        yield self.pcm_chunk


def _make_registry(tmp_path, extra_yaml: str = "") -> principals.PrincipalRegistry:
    cfg = tmp_path / "principals.yaml"
    cfg.write_text(
        f"""
principals:
  - id: roi
    tier: owner
    display_name: Roi
    identities:
      - {{ channel: live_ws, sender_id: "owner_panel" }}
  - id: living_room_panel
    tier: household
    display_name: Household
    room: living_room
    identities:
      - {{ channel: live_ws, sender_id: "ipad_wall" }}
{extra_yaml}
""",
        encoding="utf-8",
    )
    return principals.PrincipalRegistry.from_file(str(cfg))


def _build_app(
    registry: principals.PrincipalRegistry,
    *,
    tokens: dict[str, str] | None = None,
    reply: str = "Done, lights are on.",
    idle_timeout_s: float = 5.0,
    max_frame_bytes: int = MAX_BINARY_FRAME_BYTES,
    speech_rms: float | None = None,
    barge_in_rms: float | None = None,
    default_initial_skills: tuple[str, ...] | None = None,
    stt: _FakeSTT | None = None,
    tts: _FakeTTS | None = None,
    vad_factory=None,
) -> tuple[FastAPI, LiveWSServer, list[dict[str, Any]]]:
    captured_calls: list[dict[str, Any]] = []

    def _callbacks_factory(
        caller: principals.Caller, initial_skills: set[str] | None
    ) -> LiveCallbacks:
        async def _run_pipeline(text: str, file_ids: list[str]) -> str:
            captured_calls.append(
                {
                    "caller": caller,
                    "initial_skills": initial_skills,
                    "text": text,
                    "file_ids": file_ids,
                }
            )
            return reply

        async def _unused(*_args, **_kwargs):
            raise AssertionError("not used in pipeline mode")

        return LiveCallbacks(
            build_prompt=_unused,
            run_turn=_unused,
            record_turns=_unused,
            run_pipeline_turn=_run_pipeline,
        )

    server = LiveWSServer(
        _callbacks_factory,
        tokens={"ipad_wall": "secret-1", "owner_panel": "owner-secret"}
        if tokens is None
        else tokens,
        registry_provider=lambda: registry,
        api_key="fake-key",
        idle_timeout_s=idle_timeout_s,
        max_frame_bytes=max_frame_bytes,
        speech_rms=speech_rms,
        barge_in_rms=barge_in_rms,
        default_initial_skills=default_initial_skills,
        stt_provider=stt or _FakeSTT(),
        tts_provider=tts or _FakeTTS(),
        vad_factory=vad_factory,
        pace_playback=False,
    )
    app = FastAPI()
    app.include_router(server.create_router())
    return app, server, captured_calls


# ---------------------------------------------------------------------------
# Token parsing & Auth tests
# ---------------------------------------------------------------------------


def test_parse_live_ws_tokens_handles_valid_and_malformed() -> None:
    assert parse_live_ws_tokens(None) == {}
    assert parse_live_ws_tokens("") == {}
    assert parse_live_ws_tokens(
        "panel_a:sec1, panel_b:sec:with:colons , bad_entry , :nosecret , nosender:"
    ) == {
        "panel_a": "sec1",
        "panel_b": "sec:with:colons",
    }


def test_auth_rejects_missing_invalid_and_empty_tokens(tmp_path) -> None:
    reg = _make_registry(tmp_path)
    app, _, _ = _build_app(reg)
    client = TestClient(app)

    # Missing header -> rejected (4401)
    with pytest.raises(WebSocketDisconnect) as exc_info:
        with client.websocket_connect("/v1/live"):
            pass
    assert exc_info.value.code == WS_CLOSE_UNAUTHORIZED

    # Wrong Bearer token -> rejected (4401)
    with pytest.raises(WebSocketDisconnect) as exc_info:
        with client.websocket_connect("/v1/live", headers={"Authorization": "Bearer wrong-secret"}):
            pass
    assert exc_info.value.code == WS_CLOSE_UNAUTHORIZED

    # Wrong X-Live-Token -> rejected (4401)
    with pytest.raises(WebSocketDisconnect) as exc_info:
        with client.websocket_connect("/v1/live", headers={"X-Live-Token": "wrong-secret"}):
            pass
    assert exc_info.value.code == WS_CLOSE_UNAUTHORIZED

    # Empty configured tokens -> rejected (4401)
    app_empty, _, _ = _build_app(reg, tokens={})
    with pytest.raises(WebSocketDisconnect) as exc_info:
        with TestClient(app_empty).websocket_connect(
            "/v1/live", headers={"Authorization": "Bearer secret-1"}
        ):
            pass
    assert exc_info.value.code == WS_CLOSE_UNAUTHORIZED


def test_auth_accepts_bearer_and_x_live_token(tmp_path) -> None:
    reg = _make_registry(tmp_path)
    app, _, _ = _build_app(reg)
    client = TestClient(app)

    with client.websocket_connect("/v1/live", headers={"Authorization": "Bearer secret-1"}) as ws:
        ready = ws.receive_json()
        assert ready["type"] == "ready"
        assert ready["model"] == "pipeline:fake-tts"

    with client.websocket_connect("/v1/live", headers={"X-Live-Token": "secret-1"}) as ws:
        ready = ws.receive_json()
        assert ready["type"] == "ready"


def test_principal_tier_guard_rejects_owner_and_unmapped_sender(tmp_path) -> None:
    reg = _make_registry(tmp_path)
    app, _, _ = _build_app(
        reg,
        tokens={
            "owner_panel": "owner-secret",
            "unmapped_sender": "unmapped-secret",
        },
    )
    client = TestClient(app)

    # Owner tier on live_ws -> forbidden (4403)
    with pytest.raises(WebSocketDisconnect) as exc_info:
        with client.websocket_connect("/v1/live", headers={"Authorization": "Bearer owner-secret"}):
            pass
    assert exc_info.value.code == WS_CLOSE_FORBIDDEN

    # Valid token but no principal mapping -> forbidden (4403)
    with pytest.raises(WebSocketDisconnect) as exc_info:
        with client.websocket_connect(
            "/v1/live", headers={"Authorization": "Bearer unmapped-secret"}
        ):
            pass
    assert exc_info.value.code == WS_CLOSE_FORBIDDEN


# ---------------------------------------------------------------------------
# Guardrails: eviction, 64 KB cap, idle/silence timeout, barge_in_rms
# ---------------------------------------------------------------------------


def test_duplicate_sender_evicts_previous_socket(tmp_path) -> None:
    reg = _make_registry(tmp_path)
    app, server, _ = _build_app(reg, idle_timeout_s=5.0)
    client = TestClient(app)

    with client.websocket_connect("/v1/live", headers={"Authorization": "Bearer secret-1"}) as ws1:
        assert ws1.receive_json()["type"] == "ready"
        assert "ipad_wall" in server._active

        with client.websocket_connect(
            "/v1/live", headers={"Authorization": "Bearer secret-1"}
        ) as ws2:
            assert ws2.receive_json()["type"] == "ready"
            # ws1 must have been evicted with WS_CLOSE_REPLACED (4001)
            with pytest.raises(WebSocketDisconnect) as exc_info:
                ws1.receive_json()
            assert exc_info.value.code == WS_CLOSE_REPLACED

            # ws2 remains alive and responds to ping
            ws2.send_json({"type": "ping"})
            assert ws2.receive_json() == {"type": "pong"}
            assert "ipad_wall" in server._active

    # After both close, active registry is clean
    assert "ipad_wall" not in server._active


class _FakeAsyncWebSocket:
    """Minimal async WebSocket fake for deterministic concurrency & cancellation tests."""

    def __init__(
        self,
        token: str = "secret-1",
        *,
        close_gate: asyncio.Event | None = None,
    ) -> None:
        self.headers = {"authorization": f"Bearer {token}"}
        self.accepted = False
        self.closed_codes: list[int] = []
        self.sent_texts: list[str] = []
        self.ready_received = asyncio.Event()
        self.close_entered = asyncio.Event()
        self.receive_started = asyncio.Event()
        self.receive_cancelled = False
        self._close_gate = close_gate
        self._disconnect = asyncio.Event()

    async def accept(self) -> None:
        self.accepted = True

    async def send_text(self, text: str) -> None:
        self.sent_texts.append(text)
        if '"ready"' in text:
            self.ready_received.set()

    async def send_bytes(self, data: bytes) -> None:
        pass

    async def receive(self) -> dict[str, Any]:
        self.receive_started.set()
        try:
            await self._disconnect.wait()
        except asyncio.CancelledError:
            self.receive_cancelled = True
            raise
        return {"type": "websocket.disconnect"}

    def disconnect(self) -> None:
        self._disconnect.set()

    async def close(self, code: int = 1000, reason: str = "") -> None:
        self.close_entered.set()
        if self._close_gate is not None:
            await self._close_gate.wait()
        self.closed_codes.append(code)
        self._disconnect.set()


@pytest.mark.asyncio
async def test_concurrent_double_connect_eviction_keeps_single_active_session(tmp_path) -> None:
    reg = _make_registry(tmp_path)
    _, server, _ = _build_app(reg, idle_timeout_s=5.0)

    evict_gate = asyncio.Event()
    ws1 = _FakeAsyncWebSocket(close_gate=evict_gate)
    ws2 = _FakeAsyncWebSocket()
    ws3 = _FakeAsyncWebSocket()

    t1 = asyncio.create_task(server.handle_websocket(ws1))  # type: ignore[arg-type]
    await asyncio.wait_for(ws1.ready_received.wait(), timeout=2.0)

    # ws2 starts evicting ws1 and suspends inside ws1.close()
    t2 = asyncio.create_task(server.handle_websocket(ws2))  # type: ignore[arg-type]
    await asyncio.wait_for(ws1.close_entered.wait(), timeout=2.0)

    # While ws2 is still awaiting ws1.evict(), ws3 connects for the same sender_id
    t3 = asyncio.create_task(server.handle_websocket(ws3))  # type: ignore[arg-type]
    await asyncio.wait_for(ws3.ready_received.wait(), timeout=2.0)

    # Release ws1.close() so ws2 resumes and observes it was superseded by ws3
    evict_gate.set()
    await asyncio.wait_for(asyncio.gather(t1, t2), timeout=2.0)

    assert ws1.closed_codes == [WS_CLOSE_REPLACED]
    assert ws2.closed_codes == [WS_CLOSE_REPLACED]
    assert ws3.closed_codes == []
    assert server._active["ipad_wall"].transport._ws is ws3

    ws3.disconnect()
    await asyncio.wait_for(t3, timeout=2.0)
    assert "ipad_wall" not in server._active


@pytest.mark.asyncio
async def test_setup_exception_cleans_up_active_registry_and_closes_socket(tmp_path) -> None:
    reg = _make_registry(tmp_path)

    def _boom(_caller, _skills):
        raise RuntimeError("callbacks init failed")

    server = LiveWSServer(
        _boom,
        tokens={"ipad_wall": "secret-1"},
        registry_provider=lambda: reg,
        api_key="fake-key",
        stt_provider=_FakeSTT(),
        tts_provider=_FakeTTS(),
        pace_playback=False,
    )
    ws = _FakeAsyncWebSocket()
    await asyncio.wait_for(server.handle_websocket(ws), timeout=2.0)  # type: ignore[arg-type]
    assert "ipad_wall" not in server._active
    assert ws.closed_codes == [WS_CLOSE_IDLE_TIMEOUT]


@pytest.mark.asyncio
async def test_transport_receive_external_cancellation_cancels_recv_task() -> None:
    ws = _FakeAsyncWebSocket()
    transport = FastAPILiveTransport(ws, sender_id="ipad_wall", idle_timeout_s=5.0)  # type: ignore[arg-type]

    async def _consume() -> None:
        async for _ in transport.receive():
            pass

    task = asyncio.create_task(_consume())
    await asyncio.wait_for(ws.receive_started.wait(), timeout=2.0)
    task.cancel()
    with pytest.raises(asyncio.CancelledError):
        await asyncio.wait_for(task, timeout=2.0)

    assert ws.receive_cancelled is True


def test_oversized_binary_frame_closes_with_1009(tmp_path) -> None:
    reg = _make_registry(tmp_path)
    app, _, _ = _build_app(reg, max_frame_bytes=MAX_BINARY_FRAME_BYTES)
    client = TestClient(app)

    with client.websocket_connect("/v1/live", headers={"Authorization": "Bearer secret-1"}) as ws:
        assert ws.receive_json()["type"] == "ready"
        # Exactly 64 KB is accepted
        ws.send_bytes(bytes([FRAME_MIC_PCM_16K]) + b"\x00" * (MAX_BINARY_FRAME_BYTES - 1))
        # Over 64 KB is rejected with 1009
        ws.send_bytes(bytes([FRAME_MIC_PCM_16K]) + b"\x00" * MAX_BINARY_FRAME_BYTES)
        with pytest.raises(WebSocketDisconnect) as exc_info:
            ws.receive_json()
        assert exc_info.value.code == WS_CLOSE_FRAME_TOO_LARGE


def test_idle_timeout_closes_silent_connection(tmp_path) -> None:
    reg = _make_registry(tmp_path)
    app, _, _ = _build_app(reg, idle_timeout_s=0.15)
    client = TestClient(app)

    # No frames at all -> closes after idle_timeout_s
    with client.websocket_connect("/v1/live", headers={"Authorization": "Bearer secret-1"}) as ws:
        assert ws.receive_json()["type"] == "ready"
        with pytest.raises(WebSocketDisconnect) as exc_info:
            ws.receive_json()
        assert exc_info.value.code == WS_CLOSE_IDLE_TIMEOUT


def test_idle_timeout_fires_during_continuous_silent_pcm(tmp_path) -> None:
    reg = _make_registry(tmp_path)
    app, _, _ = _build_app(reg, idle_timeout_s=0.15)
    client = TestClient(app)

    with client.websocket_connect("/v1/live", headers={"Authorization": "Bearer secret-1"}) as ws:
        assert ws.receive_json()["type"] == "ready"
        silent_frame = bytes([FRAME_MIC_PCM_16K]) + _pcm16_silence(20)
        closed_code = None
        for _ in range(30):
            try:
                ws.send_bytes(silent_frame)
            except WebSocketDisconnect as exc:
                closed_code = exc.code
                break
            import time

            time.sleep(0.02)
        if closed_code is None:
            with pytest.raises(WebSocketDisconnect) as exc_info:
                ws.receive_json()
            closed_code = exc_info.value.code
        assert closed_code == WS_CLOSE_IDLE_TIMEOUT


def test_barge_in_rms_passed_to_vad(tmp_path) -> None:
    reg = _make_registry(tmp_path)
    _, server, _ = _build_app(reg, speech_rms=0.025, barge_in_rms=0.075)
    vad = server._build_vad()
    assert isinstance(vad, EnergyUtteranceDetector)
    assert vad._speech_rms == pytest.approx(0.025)
    assert vad._barge_in_rms == pytest.approx(0.075)


def test_speech_rms_env_parsing_and_default(tmp_path, monkeypatch: pytest.MonkeyPatch) -> None:
    reg = _make_registry(tmp_path)

    # Unset -> EnergyUtteranceDetector default (0.015)
    monkeypatch.delenv("LIVE_WS_SPEECH_RMS", raising=False)
    _, server_default, _ = _build_app(reg)
    vad_default = server_default._build_vad()
    assert isinstance(vad_default, EnergyUtteranceDetector)
    assert vad_default._speech_rms == pytest.approx(0.015)

    # Positive float -> wired into VAD
    monkeypatch.setenv("LIVE_WS_SPEECH_RMS", "0.028")
    _, server_custom, _ = _build_app(reg)
    vad_custom = server_custom._build_vad()
    assert isinstance(vad_custom, EnergyUtteranceDetector)
    assert vad_custom._speech_rms == pytest.approx(0.028)

    # Non-positive or invalid -> falls back to default (0.015)
    for bad in ("0", "-0.02", "not-a-float"):
        monkeypatch.setenv("LIVE_WS_SPEECH_RMS", bad)
        _, server_bad, _ = _build_app(reg)
        vad_bad = server_bad._build_vad()
        assert isinstance(vad_bad, EnergyUtteranceDetector)
        assert vad_bad._speech_rms == pytest.approx(0.015)


def test_min_utterance_rms_env_parsing_and_default(
    tmp_path, monkeypatch: pytest.MonkeyPatch
) -> None:
    reg = _make_registry(tmp_path)

    # Unset -> None (PipelineLiveCall derives from vad.speech_rms)
    monkeypatch.delenv("LIVE_WS_MIN_UTTERANCE_RMS", raising=False)
    _, server_default, _ = _build_app(reg)
    assert server_default._min_utterance_rms is None

    # Positive float -> wired into LiveWSServer
    monkeypatch.setenv("LIVE_WS_MIN_UTTERANCE_RMS", "0.022")
    _, server_custom, _ = _build_app(reg)
    assert server_custom._min_utterance_rms == pytest.approx(0.022)

    # Zero disables the utterance RMS gate explicitly
    for zero in ("0", "0.0"):
        monkeypatch.setenv("LIVE_WS_MIN_UTTERANCE_RMS", zero)
        _, server_disabled, _ = _build_app(reg)
        assert server_disabled._min_utterance_rms == 0.0

    # Negative or invalid -> falls back to None
    for bad in ("-0.01", "not-a-float"):
        monkeypatch.setenv("LIVE_WS_MIN_UTTERANCE_RMS", bad)
        _, server_bad, _ = _build_app(reg)
        assert server_bad._min_utterance_rms is None


# ---------------------------------------------------------------------------
# End-to-end live turn flow & initial_skills wiring
# ---------------------------------------------------------------------------


def test_live_turn_flow_and_default_initial_skills(tmp_path) -> None:
    reg = _make_registry(tmp_path)
    stt = _FakeSTT("turn on the living room lights")
    tts = _FakeTTS(b"\x10\x20" * 160)
    app, _, captured = _build_app(
        reg,
        reply="Done, lights are on.",
        stt=stt,
        tts=tts,
        vad_factory=lambda: EnergyUtteranceDetector(
            start_speech_ms=40, min_speech_ms=80, silence_ms=80, pre_speech_ms=20
        ),
    )
    client = TestClient(app)

    with client.websocket_connect("/v1/live", headers={"Authorization": "Bearer secret-1"}) as ws:
        ready = ws.receive_json()
        assert ready["type"] == "ready"

        # Stream 120 ms of speech followed by 160 ms of silence to complete an utterance
        ws.send_bytes(bytes([FRAME_MIC_PCM_16K]) + _pcm16_tone(4000, 120))
        ws.send_bytes(bytes([FRAME_MIC_PCM_16K]) + _pcm16_silence(160))

        events: list[dict[str, Any]] = []
        audio_frames: list[bytes] = []
        while True:
            msg = ws.receive()
            if msg.get("text") is not None:
                import json

                ev = json.loads(msg["text"])
                events.append(ev)
                if ev.get("type") == "turn_complete":
                    break
            elif msg.get("bytes") is not None:
                audio_frames.append(msg["bytes"])

    # Verify transcripts, audio, no mood events (genai_client=None)
    assert not any(ev.get("type") == "mood" for ev in events)
    assert any(
        ev.get("type") == "transcript"
        and ev.get("role") == "user"
        and "living room lights" in ev.get("text", "")
        for ev in events
    )
    assert any(
        ev.get("type") == "transcript"
        and ev.get("role") == "assistant"
        and "lights are on" in ev.get("text", "")
        for ev in events
    )
    assert audio_frames and all(f[0] == FRAME_VOICE_PCM_24K for f in audio_frames)

    # Verify caller + default initial_skills passed to callbacks
    assert len(captured) == 1
    assert captured[0]["caller"].id == "living_room_panel"
    assert captured[0]["caller"].tier == "household"
    assert captured[0]["initial_skills"] == set(DEFAULT_INITIAL_SKILLS)


def test_per_principal_initial_skills_overrides_channel_default(tmp_path) -> None:
    extra = """
  - id: kitchen_panel
    tier: household
    display_name: Household
    room: kitchen
    initial_skills: [home_assistant, weather]
    identities:
      - { channel: live_ws, sender_id: "kitchen_sat" }
"""
    reg = _make_registry(tmp_path, extra_yaml=extra)
    app, _, captured = _build_app(
        reg,
        tokens={"kitchen_sat": "kitchen-secret"},
        vad_factory=lambda: EnergyUtteranceDetector(
            start_speech_ms=40, min_speech_ms=80, silence_ms=80, pre_speech_ms=20
        ),
    )
    client = TestClient(app)

    with client.websocket_connect(
        "/v1/live", headers={"Authorization": "Bearer kitchen-secret"}
    ) as ws:
        assert ws.receive_json()["type"] == "ready"
        ws.send_bytes(bytes([FRAME_MIC_PCM_16K]) + _pcm16_tone(4000, 120))
        ws.send_bytes(bytes([FRAME_MIC_PCM_16K]) + _pcm16_silence(160))
        while True:
            msg = ws.receive()
            if msg.get("text") is not None and '"turn_complete"' in msg["text"]:
                break

    assert len(captured) == 1
    assert captured[0]["initial_skills"] == {"home_assistant", "weather"}


def test_ask_jarvis_initial_skills_seeds_fresh_and_idle_reset_user_turns(use_llm) -> None:
    tid = "household:live_ws_test"
    caller = principals.Caller(
        id="living_room_panel",
        tier="household",
        display_name="Household",
        room="living_room",
    )

    # 1. Fresh thread seeds initial_skills immediately without an extra LLM round-trip
    use_llm(FakeLLM([AIMessage(content="Lights are on.")]))
    out = agent_mod.ask_jarvis(
        "turn on the lights",
        tid,
        channel=CHANNEL_NAME,
        caller=caller,
        initial_skills={"home_assistant"},
    )
    assert out.text == "Lights are on."
    assert out.active_skills == ("home_assistant",)
    assert load_turns()[-1]["active_skills_start"] == ["home_assistant"]

    # 2. Subsequent warm turn preserves accumulated skills (does NOT clobber weather)
    use_llm(
        FakeLLM(
            [
                AIMessage(
                    content="",
                    tool_calls=[tool_call("activate_skill", {"namespaces": ["weather"]}, 1)],
                ),
                AIMessage(content="It is sunny."),
            ]
        )
    )
    out2 = agent_mod.ask_jarvis(
        "what's the weather?",
        tid,
        channel=CHANNEL_NAME,
        caller=caller,
        initial_skills={"home_assistant"},
    )
    assert set(out2.active_skills) == {"home_assistant", "weather"}

    # 3. After idle reset (>4h), weather is cleared and initial_skills re-seeds home_assistant
    stale_ts = (datetime.now(UTC) - timedelta(hours=5)).isoformat()
    agent_mod.agent_executor.update_state(
        {"configurable": {"thread_id": tid}}, {"last_user_turn_at": stale_ts}, as_node="llm"
    )
    use_llm(FakeLLM([AIMessage(content="Turned off.")]))
    out3 = agent_mod.ask_jarvis(
        "turn off the lights",
        tid,
        channel=CHANNEL_NAME,
        caller=caller,
        initial_skills={"home_assistant"},
    )
    assert out3.active_skills == ("home_assistant",)
    assert load_turns()[-1]["active_skills_start"] == ["home_assistant"]


# ---------------------------------------------------------------------------
# Ephemeral WS v1 behavior: fail-closed triggers & files, owner confirmation
# ---------------------------------------------------------------------------


def test_ephemeral_live_ws_fails_closed_on_triggers_and_files() -> None:
    caller = principals.Caller(
        id="living_room_panel",
        tier="household",
        display_name="Household",
        room="living_room",
    )
    t_ch = turn_context.CURRENT_CHANNEL.set(CHANNEL_NAME)
    t_caller = turn_context.CURRENT_CALLER.set(caller)
    t_rt = turn_context.CURRENT_REPLY_TARGET.set(None)
    try:
        future_iso = (datetime.now(UTC) + timedelta(minutes=30)).isoformat()
        # Reminder without reply_target fails closed honestly
        res_rem = scheduling.manage_trigger.invoke(
            {"action": "create", "at": future_iso, "message": "check the oven"}
        )
        assert "cannot schedule a household reminder" in res_rem.lower()

        # Background wake is owner-only
        res_wake = scheduling.manage_trigger.invoke(
            {"action": "create", "at": future_iso, "instruction": "check status"}
        )
        assert "owner only" in res_wake.lower()

        # send_file without reply_target fails closed honestly
        rec = file_store.add(
            b"hello",
            source="test",
            filename="note.txt",
            mime_hint="text/plain",
        )
        res_file = files_library.send_file.invoke({"file_id": rec.id})
        assert "without a reply target" in res_file.lower()
    finally:
        turn_context.CURRENT_CHANNEL.reset(t_ch)
        turn_context.CURRENT_CALLER.reset(t_caller)
        turn_context.CURRENT_REPLY_TARGET.reset(t_rt)


@pytest.mark.asyncio
async def test_live_ws_destructive_confirmation_routes_to_owner_with_room_label() -> None:
    posted: list[tuple[str, str]] = []
    done = asyncio.Event()

    class _FakeUI:
        async def send_prompt(self, action_id: str, description: str) -> None:
            posted.append((action_id, description))
            done.set()

    class _FakeOutbox:
        async def notify_owner(self, text: str) -> None:
            pass

    outbox_mod.bind_loop(asyncio.get_running_loop())
    owner_store = InMemoryConfirmationStore(_FakeUI(), _FakeOutbox(), "owner")
    prev_stores = dict(factory._confirmation_stores)
    prev_default = factory._default_channel_name
    factory.register_confirmation("owner_phone", owner_store)
    factory.set_default_channel("owner_phone")

    caller = principals.Caller(
        id="living_room_panel",
        tier="household",
        display_name="Household",
        room="living_room",
    )
    t_ch = turn_context.CURRENT_CHANNEL.set(CHANNEL_NAME)
    t_caller = turn_context.CURRENT_CALLER.set(caller)
    t_rt = turn_context.CURRENT_REPLY_TARGET.set(None)
    t_tid = turn_context.CURRENT_THREAD_ID.set(caller.thread_id)
    try:
        store = factory.get_confirmation()
        assert store is owner_store

        async def _unlock() -> str:
            return "unlocked"

        msg = store.request_confirmation_sync("Unlock front door", _unlock)
        assert "sent to the owner for approval" in msg.lower()
        await asyncio.wait_for(done.wait(), timeout=2.0)
        assert len(posted) == 1
        assert posted[0][1] == "Household (living_room) wants to:\nUnlock front door"
    finally:
        turn_context.CURRENT_CHANNEL.reset(t_ch)
        turn_context.CURRENT_CALLER.reset(t_caller)
        turn_context.CURRENT_REPLY_TARGET.reset(t_rt)
        turn_context.CURRENT_THREAD_ID.reset(t_tid)
        factory._confirmation_stores.clear()
        factory._confirmation_stores.update(prev_stores)
        factory._default_channel_name = prev_default


def test_create_http_app_mounts_live_ws_endpoint() -> None:
    app = main_mod.create_http_app(webhook_enabled=False, live_ws_enabled=True)
    assert app is not None
    client = TestClient(app)
    with pytest.raises(WebSocketDisconnect) as exc_info:
        with client.websocket_connect("/v1/live"):
            pass
    assert exc_info.value.code == WS_CLOSE_UNAUTHORIZED
