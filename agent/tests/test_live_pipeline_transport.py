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
async def test_pipeline_runs_with_pure_live_transport_and_no_timeline_or_attachments() -> None:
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

    run_task = asyncio.create_task(call.run())
    await asyncio.sleep(0.02)

    # Send an image_attachment frame — must be safely ignored when fetch_attachment=None.
    transport.push(
        json.dumps({"type": "image_attachment", "attachment_id": "att_01ARZ3NDEKTSV4RRFFQ69G5FAV"})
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
