"""Channel-agnostic unit tests for `PipelineLiveCall` over a minimal 3-method `LiveTransport`.

Verifies that `PipelineLiveCall` has zero Hub dependency and works cleanly for voice-only
channels (`on_timeline=None`, `fetch_attachment=None`, `genai_client=None`).
"""

from __future__ import annotations

import asyncio
import json
import struct
from collections.abc import AsyncIterator
from typing import Any

import pytest

from gateway.base import LiveCallbacks
from gateway.live.pipeline import PipelineLiveCall
from gateway.live.transport import (
    FRAME_MIC_PCM_16K,
    FRAME_VOICE_PCM_24K,
    LiveEngine,
    LiveTransport,
)
from voice.vad import BYTES_PER_MS, EnergyUtteranceDetector


def _pcm(amp: int, ms: int) -> bytes:
    samples = (ms * BYTES_PER_MS) // 2
    return struct.pack(f"<{samples}h", *([amp] * samples))


class _FakeLiveTransport:
    """Minimal 3-method LiveTransport — no HubClient, no websockets library."""

    def __init__(self) -> None:
        self._in: asyncio.Queue[bytes | str | None] = asyncio.Queue()
        self.sent_json: list[dict[str, Any]] = []
        self.sent_bytes: list[bytes] = []

    def push(self, frame: bytes | str) -> None:
        self._in.put_nowait(frame)

    def close(self) -> None:
        self._in.put_nowait(None)

    async def receive(self) -> AsyncIterator[bytes | str]:
        while True:
            item = await self._in.get()
            if item is None:
                return
            yield item

    async def send_json(self, payload: dict[str, Any]) -> None:
        self.sent_json.append(payload)

    async def send_bytes(self, data: bytes) -> None:
        self.sent_bytes.append(data)


class _StubSTT:
    async def transcribe(self, pcm16k: bytes) -> str:
        return "turn on the living room lights"


class _StubTTS:
    model = "stub-tts"

    async def synthesize(self, text: str, *, voice: str):
        yield b"\x00\x01" * 160


@pytest.mark.asyncio
async def test_pipeline_runs_with_pure_live_transport_and_no_timeline_or_attachments(
    caplog: pytest.LogCaptureFixture,
) -> None:
    transport = _FakeLiveTransport()
    assert isinstance(transport, LiveTransport)

    seen_turns: list[tuple[str, list[str]]] = []

    async def _run_pipeline_turn(text: str, file_ids: list[str]) -> str:
        seen_turns.append((text, list(file_ids)))
        return "Done, the living room lights are on."

    async def _unused(*_args, **_kwargs):
        raise AssertionError("Gemini-Live-only callback should not be invoked")

    callbacks = LiveCallbacks(
        build_prompt=_unused,
        run_turn=_unused,
        record_turns=_unused,
        run_pipeline_turn=_run_pipeline_turn,
    )
    vad = EnergyUtteranceDetector(
        speech_rms=0.015,
        barge_in_rms=0.035,
        start_speech_ms=60,
        barge_in_ms=100,
        silence_ms=160,
        min_speech_ms=120,
        pre_speech_ms=40,
    )
    call = PipelineLiveCall(
        transport=transport,
        callbacks=callbacks,
        voice="Charon",
        vad=vad,
        stt=_StubSTT(),
        tts=_StubTTS(),
        pace_playback=False,
    )
    assert isinstance(call, LiveEngine)

    with caplog.at_level("INFO", logger="gateway.live.pipeline"):
        run_task = asyncio.create_task(call.run())
        await asyncio.sleep(0.02)

        # Send an image_attachment frame — must be safely ignored when fetch_attachment=None.
        transport.push(
            json.dumps(
                {"type": "image_attachment", "attachment_id": "att_01ARZ3NDEKTSV4RRFFQ69G5FAV"}
            )
        )
        # Send speech (200ms) + trailing silence (240ms).
        for _ in range(10):
            transport.push(bytes([FRAME_MIC_PCM_16K]) + _pcm(3000, 20))
        for _ in range(12):
            transport.push(bytes([FRAME_MIC_PCM_16K]) + _pcm(0, 20))

        deadline = asyncio.get_running_loop().time() + 2.0
        while not any(m.get("type") == "turn_complete" for m in transport.sent_json):
            assert asyncio.get_running_loop().time() < deadline
            await asyncio.sleep(0.02)

        transport.close()
        await asyncio.wait_for(run_task, timeout=2.0)

    stt_logs = [r.message for r in caplog.records if r.message.startswith("pipeline STT ")]
    assert len(stt_logs) == 1
    assert "active_rms=" in stt_logs[0]
    assert "rms_mean=" in stt_logs[0]
    assert f"rms_peak={3000 / 32768.0:.4f}" in stt_logs[0]

    assert seen_turns == [("turn on the living room lights", [])]
    assert transport.sent_json[0] == {"type": "ready", "voice": "Charon", "model": "pipeline"}
    assert any(
        m == {"type": "transcript", "role": "user", "text": "turn on the living room lights"}
        for m in transport.sent_json
    )
    assert any(
        m
        == {
            "type": "transcript",
            "role": "assistant",
            "text": "Done, the living room lights are on.",
        }
        for m in transport.sent_json
    )
    assert any(frame.startswith(bytes([FRAME_VOICE_PCM_24K])) for frame in transport.sent_bytes)
    assert not any(m.get("type") == "mood" for m in transport.sent_json)


@pytest.mark.asyncio
async def test_gemini_live_runs_with_pure_live_transport_and_no_timeline_or_attachments() -> None:
    from contextlib import asynccontextmanager
    from types import SimpleNamespace

    from gateway.live.gemini import CallMemory, GeminiLiveCall

    transport = _FakeLiveTransport()
    recorded: list[list[tuple[str, str]]] = []

    async def _record_turns(turns: list[tuple[str, str]]) -> int:
        recorded.append(turns)
        return len(turns)

    async def _unused(*_args, **_kwargs):
        raise AssertionError("should not be called")

    class _FakeSession:
        def __init__(self) -> None:
            self._done = False
            self.audio_in: list[bytes] = []

        async def send_realtime_input(self, *, audio) -> None:
            self.audio_in.append(audio.data)

        async def receive(self):
            if self._done:
                await asyncio.sleep(0.05)
                return
            self._done = True
            yield SimpleNamespace(
                server_content=SimpleNamespace(
                    model_turn=SimpleNamespace(
                        parts=[
                            SimpleNamespace(inline_data=SimpleNamespace(data=b"\x01\x02\x03\x04"))
                        ]
                    ),
                    input_transcription=SimpleNamespace(text="hello jarvis"),
                    output_transcription=SimpleNamespace(text="hey there"),
                    interrupted=False,
                    turn_complete=True,
                ),
                tool_call=None,
                session_resumption_update=None,
                go_away=None,
            )

    fake_session = _FakeSession()

    @asynccontextmanager
    async def _connect(*_args, **_kwargs):
        yield fake_session

    fake_genai = SimpleNamespace(
        aio=SimpleNamespace(
            live=SimpleNamespace(connect=_connect),
            decisions=SimpleNamespace(create=_unused),
        )
    )
    callbacks = LiveCallbacks(
        build_prompt=_unused,
        run_turn=_unused,
        record_turns=_record_turns,
    )
    call = GeminiLiveCall(
        transport=transport,
        callbacks=callbacks,
        genai_client=fake_genai,
        model="gemini-4-live",
        memory=CallMemory(system_prompt="sys", voice="Charon"),
    )
    assert isinstance(call, LiveEngine)

    run_task = asyncio.create_task(call.run())
    deadline = asyncio.get_running_loop().time() + 2.0
    while not any(m.get("type") == "turn_complete" for m in transport.sent_json):
        assert asyncio.get_running_loop().time() < deadline
        await asyncio.sleep(0.01)

    transport.close()
    await asyncio.wait_for(run_task, timeout=2.0)

    assert transport.sent_json[0] == {"type": "ready", "voice": "Charon", "model": "gemini-4-live"}
    assert any(
        m == {"type": "transcript", "role": "user", "text": "hello jarvis"}
        for m in transport.sent_json
    )
    assert any(
        m == {"type": "transcript", "role": "assistant", "text": "hey there"}
        for m in transport.sent_json
    )
    assert transport.sent_bytes == [bytes([FRAME_VOICE_PCM_24K]) + b"\x01\x02\x03\x04"]
    assert recorded == [[("hello jarvis", "hey there")]]


@pytest.mark.asyncio
async def test_pipeline_drops_quiet_tv_murmur_and_passes_short_real_commands(
    caplog: pytest.LogCaptureFixture,
) -> None:
    transport = _FakeLiveTransport()
    stt_calls: list[bytes] = []
    transcripts = iter(["Yes", "Stop the timer"])

    class _RecordingSTT:
        async def transcribe(self, pcm16k: bytes) -> str:
            stt_calls.append(pcm16k)
            return next(transcripts)

    seen_turns: list[str] = []

    async def _run_pipeline_turn(text: str, _file_ids: list[str]) -> str:
        seen_turns.append(text)
        return "Okay."

    async def _unused(*_args, **_kwargs):
        raise AssertionError("not used")

    callbacks = LiveCallbacks(
        build_prompt=_unused,
        run_turn=_unused,
        record_turns=_unused,
        run_pipeline_turn=_run_pipeline_turn,
    )
    vad = EnergyUtteranceDetector(
        speech_rms=0.015,
        barge_in_rms=0.030,
        start_speech_ms=100,
        barge_in_ms=220,
        silence_ms=1160,
        min_speech_ms=240,
        pre_speech_ms=200,
    )
    call = PipelineLiveCall(
        transport=transport,
        callbacks=callbacks,
        voice="Charon",
        vad=vad,
        stt=_RecordingSTT(),
        tts=_StubTTS(),
        pace_playback=False,
    )

    def _push_stream(frames: list[tuple[int, int]]) -> None:
        for amp, ms in frames:
            for _ in range(ms // 20):
                transport.push(bytes([FRAME_MIC_PCM_16K]) + _pcm(amp, 20))

    with caplog.at_level("INFO", logger="gateway.live.pipeline"):
        run_task = asyncio.create_task(call.run())
        await asyncio.sleep(0.02)

        # Quiet TV murmur: 100ms trigger just over speech_rms (~0.0160), then 300ms hovering
        # near continue_rms (~0.0110 < 0.015) -> active_rms ~0.0122 < 0.015 -> dropped before STT.
        _push_stream([(0, 200), (525, 100), (360, 300), (0, 1200)])
        await asyncio.sleep(0.05)

        assert stt_calls == []
        assert not any(
            m.get("type") == "tool_status" and m.get("name") == "stt" for m in transport.sent_json
        )

        # Short real command #1: 0.4s at ~0.025 RMS + 1.16s trailing silence -> passes
        _push_stream([(0, 200), (820, 400), (0, 1200)])
        deadline = asyncio.get_running_loop().time() + 2.0
        while sum(1 for m in transport.sent_json if m.get("type") == "turn_complete") < 1:
            assert asyncio.get_running_loop().time() < deadline
            await asyncio.sleep(0.02)

        # Short real command #2: 0.6s at ~0.035 RMS + 1.16s trailing silence -> passes
        _push_stream([(0, 200), (1147, 600), (0, 1200)])
        deadline = asyncio.get_running_loop().time() + 2.0
        while sum(1 for m in transport.sent_json if m.get("type") == "turn_complete") < 2:
            assert asyncio.get_running_loop().time() < deadline
            await asyncio.sleep(0.02)

        transport.close()
        await asyncio.wait_for(run_task, timeout=2.0)

    drop_logs = [
        r.message
        for r in caplog.records
        if r.message.startswith("pipeline dropped low-energy utterance")
    ]
    assert len(drop_logs) == 1
    assert "active_rms=0.012" in drop_logs[0]
    assert "rms_mean=" in drop_logs[0]
    assert "rms_peak=" in drop_logs[0]

    assert len(stt_calls) == 2
    assert seen_turns == ["Yes", "Stop the timer"]


@pytest.mark.asyncio
async def test_pipeline_short_command_passes_under_tuned_speech_rms() -> None:
    transport = _FakeLiveTransport()
    stt_calls: list[bytes] = []

    class _RecordingSTT:
        async def transcribe(self, pcm16k: bytes) -> str:
            stt_calls.append(pcm16k)
            return "Pause"

    seen_turns: list[str] = []

    async def _run_pipeline_turn(text: str, _file_ids: list[str]) -> str:
        seen_turns.append(text)
        return "Paused."

    async def _unused(*_args, **_kwargs):
        raise AssertionError("not used")

    callbacks = LiveCallbacks(
        build_prompt=_unused,
        run_turn=_unused,
        record_turns=_unused,
        run_pipeline_turn=_run_pipeline_turn,
    )
    vad = EnergyUtteranceDetector(
        speech_rms=0.030,
        barge_in_rms=0.045,
        start_speech_ms=100,
        barge_in_ms=220,
        silence_ms=1160,
        min_speech_ms=240,
        pre_speech_ms=200,
    )
    call = PipelineLiveCall(
        transport=transport,
        callbacks=callbacks,
        voice="Charon",
        vad=vad,
        stt=_RecordingSTT(),
        tts=_StubTTS(),
        pace_playback=False,
    )

    run_task = asyncio.create_task(call.run())
    await asyncio.sleep(0.02)

    # 0.4s at ~0.035 RMS + 1.16s trailing silence: full-buffer rms_mean is ~0.008 (< 0.030),
    # but active_rms_mean is ~0.035 (>= 0.030), so it must pass to STT.
    for amp, ms in [(0, 200), (1147, 400), (0, 1200)]:
        for _ in range(ms // 20):
            transport.push(bytes([FRAME_MIC_PCM_16K]) + _pcm(amp, 20))

    deadline = asyncio.get_running_loop().time() + 2.0
    while not any(m.get("type") == "turn_complete" for m in transport.sent_json):
        assert asyncio.get_running_loop().time() < deadline
        await asyncio.sleep(0.02)

    transport.close()
    await asyncio.wait_for(run_task, timeout=2.0)

    assert len(stt_calls) == 1
    assert seen_turns == ["Pause"]


@pytest.mark.asyncio
async def test_pipeline_thinking_state_enforces_barge_in_rms_threshold() -> None:
    transport = _FakeLiveTransport()
    stt_calls: list[bytes] = []
    turn_started = asyncio.Event()
    release_turn = asyncio.Event()

    class _CountingSTT:
        async def transcribe(self, pcm16k: bytes) -> str:
            stt_calls.append(pcm16k)
            return "pause the TV"

    async def _run_pipeline_turn(text: str, _file_ids: list[str]) -> str:
        turn_started.set()
        await release_turn.wait()
        return "Paused the living room TV."

    async def _unused(*_args, **_kwargs):
        raise AssertionError("not used")

    callbacks = LiveCallbacks(
        build_prompt=_unused,
        run_turn=_unused,
        record_turns=_unused,
        run_pipeline_turn=_run_pipeline_turn,
    )
    vad = EnergyUtteranceDetector(
        speech_rms=0.015,
        barge_in_rms=0.030,
        start_speech_ms=60,
        barge_in_ms=200,
        silence_ms=160,
        min_speech_ms=120,
        pre_speech_ms=40,
    )
    call = PipelineLiveCall(
        transport=transport,
        callbacks=callbacks,
        voice="Charon",
        vad=vad,
        stt=_CountingSTT(),
        tts=_StubTTS(),
        pace_playback=False,
    )

    run_task = asyncio.create_task(call.run())
    await asyncio.sleep(0.02)

    # Trigger turn 1 with clear real speech (~0.092 RMS)
    for _ in range(10):
        transport.push(bytes([FRAME_MIC_PCM_16K]) + _pcm(3000, 20))
    for _ in range(12):
        transport.push(bytes([FRAME_MIC_PCM_16K]) + _pcm(0, 20))

    await asyncio.wait_for(turn_started.wait(), timeout=2.0)
    assert len(stt_calls) == 1
    assert call._is_speaking is False
    assert call._is_busy() is True

    # While Jarvis is thinking (not yet speaking), TV noise at ~0.022 RMS (> speech_rms 0.015,
    # < barge_in_rms 0.030) must NOT start recording or trigger a phantom utterance.
    for _ in range(25):
        transport.push(bytes([FRAME_MIC_PCM_16K]) + _pcm(720, 20))
    for _ in range(12):
        transport.push(bytes([FRAME_MIC_PCM_16K]) + _pcm(0, 20))
    await asyncio.sleep(0.05)

    assert not vad.is_recording
    assert len(stt_calls) == 1

    # Release turn 1 -> TTS completes without being interrupted by any phantom utterance.
    release_turn.set()
    deadline = asyncio.get_running_loop().time() + 2.0
    while not any(m.get("type") == "turn_complete" for m in transport.sent_json):
        assert asyncio.get_running_loop().time() < deadline
        await asyncio.sleep(0.02)

    transport.close()
    await asyncio.wait_for(run_task, timeout=2.0)

    assert len(stt_calls) == 1
    assert not any(m.get("type") == "interrupted" for m in transport.sent_json)
