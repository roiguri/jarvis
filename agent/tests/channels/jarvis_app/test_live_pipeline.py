"""Unit and mock-WS integration tests for `PipelineLiveCall` (one-brain Live mode)."""

from __future__ import annotations

import asyncio
import json
import struct
from contextlib import asynccontextmanager
from types import SimpleNamespace
from unittest.mock import AsyncMock

import pytest

from gateway.base import LiveCallbacks
from gateway.channels.jarvis_app.live import (
    FRAME_MIC_PCM_16K,
    FRAME_VOICE_PCM_24K,
    MODE_PIPELINE,
    JarvisLiveBridge,
    LiveEngine,
)
from gateway.channels.jarvis_app.live_pipeline import PipelineLiveCall
from voice.vad import BYTES_PER_MS, EnergyUtteranceDetector


def _pcm(amp: int, ms: int) -> bytes:
    samples = (ms * BYTES_PER_MS) // 2
    return struct.pack(f"<{samples}h", *([amp] * samples))


def _mic_frame(amp: int, ms: int) -> bytes:
    return bytes([FRAME_MIC_PCM_16K]) + _pcm(amp, ms)


class _QueueHubWS:
    """Bidirectional fake Hub WS allowing tests to push frames dynamically."""

    def __init__(self) -> None:
        self._q: asyncio.Queue[bytes | str | None] = asyncio.Queue()
        self.sent: list[bytes | str] = []

    def push(self, item: bytes | str) -> None:
        self._q.put_nowait(item)

    def close(self) -> None:
        self._q.put_nowait(None)

    def __aiter__(self):
        return self

    async def __anext__(self) -> bytes | str:
        item = await self._q.get()
        if item is None:
            raise StopAsyncIteration
        return item

    async def send(self, data: bytes | str) -> None:
        self.sent.append(data)

    def json_messages(self) -> list[dict]:
        return [json.loads(m) for m in self.sent if isinstance(m, str)]

    def audio_frames(self) -> list[bytes]:
        return [
            bytes(m[1:])
            for m in self.sent
            if isinstance(m, (bytes, bytearray)) and len(m) > 1 and m[0] == FRAME_VOICE_PCM_24K
        ]


def _hub_client(**overrides):
    base = dict(
        live_ws_url=lambda sid: f"ws://hub/bot/v1/live/{sid}",
        ws_auth_headers=lambda: {"Authorization": "Bearer tok"},
        send_message=AsyncMock(return_value={"id": 1}),
        download_attachment=AsyncMock(return_value=b"\xff\xd8\xff\xe0img"),
    )
    base.update(overrides)
    return SimpleNamespace(**base)


def _connector(ws: _QueueHubWS):
    @asynccontextmanager
    async def _connect(_url, additional_headers=None):
        yield ws

    return _connect


def _fast_vad() -> EnergyUtteranceDetector:
    return EnergyUtteranceDetector(
        speech_rms=0.015,
        barge_in_rms=0.035,
        start_speech_ms=60,
        barge_in_ms=100,
        silence_ms=160,
        min_speech_ms=120,
        pre_speech_ms=40,
    )


async def _wait_until(predicate, *, timeout: float = 2.0) -> None:
    deadline = asyncio.get_running_loop().time() + timeout
    while not predicate():
        if asyncio.get_running_loop().time() > deadline:
            raise TimeoutError("condition not met before timeout")
        await asyncio.sleep(0.01)


class _FakeSTT:
    def __init__(self, responses: list[str]) -> None:
        self._responses = list(responses)
        self.calls: list[bytes] = []

    async def transcribe(self, pcm16k: bytes, *, sample_rate: int = 16_000, hint=None) -> str:
        self.calls.append(pcm16k)
        return self._responses.pop(0) if self._responses else ""


class _FakeTTS:
    model = "fake-tts"

    def __init__(self, *, delay_s: float = 0.0, block_second: asyncio.Event | None = None) -> None:
        self.spoken: list[tuple[str, str]] = []
        self._delay_s = delay_s
        self._block_second = block_second

    async def synthesize(self, text: str, *, voice: str = "Charon"):
        self.spoken.append((text, voice))
        if self._block_second is not None and len(self.spoken) == 2:
            await self._block_second.wait()
        if self._delay_s:
            await asyncio.sleep(self._delay_s)
        yield b"\x11\x22" * 20


@pytest.mark.asyncio
async def test_pipeline_voice_turn_end_to_end() -> None:
    ws = _QueueHubWS()
    hub = _hub_client()
    stt = _FakeSTT(["Turn off the kitchen lights"])
    tts = _FakeTTS()
    run_pipeline = AsyncMock(return_value="Done, the kitchen lights are off.")
    callbacks = LiveCallbacks(
        build_prompt=AsyncMock(return_value="unused"),
        run_turn=AsyncMock(return_value="fallback"),
        record_turns=AsyncMock(return_value=0),
        run_pipeline_turn=run_pipeline,
    )
    bridge = JarvisLiveBridge(
        hub,
        callbacks,
        api_key="",  # custom STT/TTS needs no GOOGLE_API_KEY
        ws_connector=_connector(ws),
        vad_factory=_fast_vad,
        stt_provider=stt,
        tts_provider=tts,
    )
    assert MODE_PIPELINE in bridge.supported_modes

    task = asyncio.create_task(bridge.run_session("live_p1", voice="Puck", mode=MODE_PIPELINE))
    await _wait_until(lambda: any(m["type"] == "ready" for m in ws.json_messages()))
    assert isinstance(bridge._active, PipelineLiveCall)
    assert isinstance(bridge._active, LiveEngine)

    ws.push(_mic_frame(2000, 200))
    ws.push(_mic_frame(0, 200))

    await _wait_until(lambda: any(m["type"] == "turn_complete" for m in ws.json_messages()))
    ws.close()
    await task

    run_pipeline.assert_awaited_once_with("Turn off the kitchen lights", [])
    assert tts.spoken == [("Done, the kitchen lights are off.", "Puck")]
    assert ws.audio_frames() == [b"\x11\x22" * 20]

    msgs = ws.json_messages()
    types_ = [m["type"] for m in msgs]
    assert types_ == [
        "ready",
        "tool_status",  # stt running (instant thinking on VAD utterance end)
        "transcript",  # user
        "tool_status",  # ask_jarvis running
        "tool_status",  # ask_jarvis done
        "transcript",  # assistant
        "turn_complete",
    ]
    assert msgs[1] == {"type": "tool_status", "state": "running", "name": "stt"}
    assert msgs[2] == {"type": "transcript", "role": "user", "text": "Turn off the kitchen lights"}
    assert msgs[5] == {
        "type": "transcript",
        "role": "assistant",
        "text": "Done, the kitchen lights are off.",
    }
    posted = [c.args[0] for c in hub.send_message.call_args_list]
    assert posted == [
        {"role": "user", "meta": {"source": "live"}, "text": "Turn off the kitchen lights"},
        {
            "role": "assistant",
            "meta": {"source": "live"},
            "text": "Done, the kitchen lights are off.",
        },
    ]


@pytest.mark.asyncio
async def test_pipeline_barge_in_mid_tts_cancels_audio_and_informs_next_turn() -> None:
    ws = _QueueHubWS()
    hub = _hub_client()
    release_second = asyncio.Event()
    stt = _FakeSTT(["Tell me the full schedule", "Actually just tomorrow"])
    tts = _FakeTTS(block_second=release_second)
    brain_inputs: list[str] = []

    async def _run_pipeline(text: str, file_ids: list[str]) -> str:
        brain_inputs.append(text)
        if len(brain_inputs) == 1:
            return (
                "Here is the first part of your schedule today. "
                "And here is the much longer second part for next week."
            )
        return "Tomorrow you have gym at eight."

    callbacks = LiveCallbacks(
        build_prompt=AsyncMock(return_value=""),
        run_turn=AsyncMock(),
        record_turns=AsyncMock(return_value=0),
        run_pipeline_turn=_run_pipeline,
    )
    bridge = JarvisLiveBridge(
        hub,
        callbacks,
        api_key="",
        ws_connector=_connector(ws),
        vad_factory=_fast_vad,
        stt_provider=stt,
        tts_provider=tts,
    )

    task = asyncio.create_task(bridge.run_session("live_bi", mode=MODE_PIPELINE))
    await _wait_until(lambda: any(m["type"] == "ready" for m in ws.json_messages()))

    # Turn 1: speaks sentence 1, then blocks synthesizing sentence 2.
    ws.push(_mic_frame(2000, 200))
    ws.push(_mic_frame(0, 200))
    await _wait_until(lambda: len(ws.audio_frames()) == 1)

    # Roi barges in loudly while sentence 2 is still pending!
    ws.push(_mic_frame(3000, 200))
    await _wait_until(lambda: any(m["type"] == "interrupted" for m in ws.json_messages()))
    ws.push(_mic_frame(0, 200))

    # Wait for turn 2 to complete cleanly.
    await _wait_until(lambda: any(m["type"] == "turn_complete" for m in ws.json_messages()))
    ws.close()
    await task

    assert len(brain_inputs) == 2
    assert (
        '[Interrupted after speaking: "Here is the first part of your schedule today.…"]'
        in (brain_inputs[1])
    )
    assert "Actually just tomorrow" in brain_inputs[1]
    posted = [c.args[0] for c in hub.send_message.call_args_list]
    assert {
        "role": "assistant",
        "meta": {"source": "live"},
        "text": "Here is the first part of your schedule today.…",
    } in posted


@pytest.mark.asyncio
async def test_pipeline_barge_in_mid_brain_turn_commits_first_and_skips_stale_tts() -> None:
    ws = _QueueHubWS()
    hub = _hub_client()
    turn1_started = asyncio.Event()
    release_turn1 = asyncio.Event()
    stt = _FakeSTT(["Check my full workout plan", "Actually just today"])
    tts = _FakeTTS()
    seen: list[str] = []

    async def _run_pipeline(text: str, file_ids: list[str]) -> str:
        seen.append(text)
        if len(seen) == 1:
            turn1_started.set()
            await release_turn1.wait()
            return "Full week plan: Monday push, Tuesday pull, Wednesday legs."
        return "Just today: bench press and rows."

    callbacks = LiveCallbacks(
        build_prompt=AsyncMock(return_value=""),
        run_turn=AsyncMock(),
        record_turns=AsyncMock(return_value=0),
        run_pipeline_turn=_run_pipeline,
    )
    bridge = JarvisLiveBridge(
        hub,
        callbacks,
        api_key="",
        ws_connector=_connector(ws),
        vad_factory=_fast_vad,
        stt_provider=stt,
        tts_provider=tts,
    )

    task = asyncio.create_task(bridge.run_session("live_mid", mode=MODE_PIPELINE))
    await _wait_until(lambda: any(m["type"] == "ready" for m in ws.json_messages()))

    # Start turn 1 and wait until it is mid-flight inside ask_jarvis.
    ws.push(_mic_frame(2000, 200))
    ws.push(_mic_frame(0, 200))
    await asyncio.wait_for(turn1_started.wait(), timeout=2.0)

    # While turn 1 is still thinking, Roi speaks turn 2.
    ws.push(_mic_frame(2000, 200))
    ws.push(_mic_frame(0, 200))
    await _wait_until(
        lambda: any(
            m["type"] == "transcript" and m.get("text") == "Actually just today"
            for m in ws.json_messages()
        )
    )

    # Now let turn 1 finish: it must land on Hub timeline, skip stale TTS, and run turn 2.
    release_turn1.set()
    await _wait_until(lambda: any(m["type"] == "turn_complete" for m in ws.json_messages()))
    ws.close()
    await task

    assert seen == ["Check my full workout plan", "Actually just today"]
    # Only turn 2 was spoken aloud!
    assert tts.spoken == [("Just today: bench press and rows.", "Charon")]
    # Both answers landed in Hub timeline so nothing is lost.
    posted_assistant = [
        c.args[0]["text"]
        for c in hub.send_message.call_args_list
        if c.args[0].get("role") == "assistant"
    ]
    assert posted_assistant == [
        "Full week plan: Monday push, Tuesday pull, Wednesday legs.",
        "Just today: bench press and rows.",
    ]


@pytest.mark.asyncio
async def test_pipeline_typed_message_and_proactive_voicing() -> None:
    ws = _QueueHubWS()
    hub = _hub_client()
    tts = _FakeTTS()
    run_pipeline = AsyncMock(return_value="Sunny and twenty-two on Friday.")
    callbacks = LiveCallbacks(
        build_prompt=AsyncMock(return_value=""),
        run_turn=AsyncMock(),
        record_turns=AsyncMock(return_value=0),
        run_pipeline_turn=run_pipeline,
    )
    bridge = JarvisLiveBridge(
        hub,
        callbacks,
        api_key="",
        ws_connector=_connector(ws),
        vad_factory=_fast_vad,
        stt_provider=_FakeSTT([]),
        tts_provider=tts,
    )

    task = asyncio.create_task(bridge.run_session("live_tp", mode=MODE_PIPELINE))
    await _wait_until(lambda: any(m["type"] == "ready" for m in ws.json_messages()))

    assert await bridge.inject_typed("Weather Friday?", [], "Trip plan") is True
    await _wait_until(lambda: any(m["type"] == "turn_complete" for m in ws.json_messages()))

    assert await bridge.inject_proactive("Meeting in ten minutes.", event="reminder") is True
    await _wait_until(
        lambda: sum(1 for m in ws.json_messages() if m["type"] == "turn_complete") == 2
    )
    ws.close()
    await task

    run_pipeline.assert_awaited_once_with('[Replying to: "Trip plan"]\n\nWeather Friday?', [])
    assert tts.spoken == [
        ("Sunny and twenty-two on Friday.", "Charon"),
        ("Meeting in ten minutes.", "Charon"),
    ]
    # Typed user message is already on Hub; proactive is already on Hub -> only assistant reply posted.
    posted = [c.args[0] for c in hub.send_message.call_args_list]
    assert posted == [
        {"role": "assistant", "meta": {"source": "live"}, "text": "Sunny and twenty-two on Friday."}
    ]


@pytest.mark.asyncio
async def test_pipeline_photo_attaches_to_spoken_turn_and_noise_is_dropped() -> None:
    ws = _QueueHubWS()
    hub = _hub_client()
    stt = _FakeSTT(["", "What plant is this?"])
    tts = _FakeTTS()
    save_att = AsyncMock(return_value=("f_plant123", "[file:f_plant123 · image]"))
    run_pipeline = AsyncMock(return_value="That looks like a monstera.")
    callbacks = LiveCallbacks(
        build_prompt=AsyncMock(return_value=""),
        run_turn=AsyncMock(),
        record_turns=AsyncMock(return_value=0),
        save_attachment=save_att,
        run_pipeline_turn=run_pipeline,
    )
    bridge = JarvisLiveBridge(
        hub,
        callbacks,
        api_key="",
        ws_connector=_connector(ws),
        vad_factory=_fast_vad,
        stt_provider=stt,
        tts_provider=tts,
    )

    task = asyncio.create_task(bridge.run_session("live_ph", mode=MODE_PIPELINE))
    await _wait_until(lambda: any(m["type"] == "ready" for m in ws.json_messages()))

    # First utterance transcribes to "" (noise) -> skipped completely and thinking state clears.
    ws.push(_mic_frame(2000, 200))
    ws.push(_mic_frame(0, 200))
    await _wait_until(
        lambda: any(
            m == {"type": "tool_status", "state": "done", "name": "stt"} for m in ws.json_messages()
        )
    )
    run_pipeline.assert_not_awaited()

    # Share photo, then un-stage it via clear_pending_photos -> should not fire or attach.
    att_dropped = "att_01HZX3K5V8Q2M4N6P7R9S0T1VV"
    ws.push(json.dumps({"type": "image_attachment", "attachment_id": att_dropped}))
    await _wait_until(lambda: save_att.await_count == 1)
    ws.push(json.dumps({"type": "clear_pending_photos"}))
    await asyncio.sleep(0.03)
    run_pipeline.assert_not_awaited()

    # Share a second photo, then speak -> single turn receives only the second photo.
    att_id = "att_01HZX3K5V8Q2M4N6P7R9S0T1VW"
    ws.push(json.dumps({"type": "image_attachment", "attachment_id": att_id}))
    await _wait_until(lambda: save_att.await_count == 2)
    ws.push(_mic_frame(2000, 200))
    ws.push(_mic_frame(0, 200))

    await _wait_until(lambda: any(m["type"] == "turn_complete" for m in ws.json_messages()))

    # Explicit send_pending_photos triggers a turn on tap without speaking.
    att_tap = "att_01HZX3K5V8Q2M4N6P7R9S0T1VX"
    ws.push(json.dumps({"type": "image_attachment", "attachment_id": att_tap}))
    await _wait_until(lambda: save_att.await_count == 3)
    ws.push(json.dumps({"type": "send_pending_photos"}))
    await _wait_until(
        lambda: sum(1 for m in ws.json_messages() if m["type"] == "turn_complete") == 2
    )
    ws.close()
    await task

    assert run_pipeline.await_count == 2
    assert run_pipeline.await_args_list[0].args == ("What plant is this?", ["f_plant123"])
    assert run_pipeline.await_args_list[1].args[1] == ["f_plant123"]
    posted = [c.args[0] for c in hub.send_message.call_args_list]
    assert posted[0] == {
        "role": "user",
        "meta": {"source": "live"},
        "text": "What plant is this?",
        "attachment_ids": [att_id],
    }


def test_pipeline_prompt_and_llm_profile_selection(monkeypatch: pytest.MonkeyPatch) -> None:
    import agent as agent_mod
    import llm as llm_mod
    import turn_context

    # Normal chat turn has neither voice prompt nor live_pipeline profile.
    normal_prompt = agent_mod.build_system_prompt("user", set())
    assert "--- Live Voice Mode ---" not in normal_prompt

    tok = turn_context.CURRENT_SOURCE.set("live_pipeline")
    try:
        voice_prompt = agent_mod.build_system_prompt("user", set())
        assert "--- Live Voice Mode ---" in voice_prompt
        assert "spoken aloud verbatim" in voice_prompt
        assert "You have one NON_BLOCKING tool: `ask_jarvis(request)`" not in voice_prompt
    finally:
        turn_context.CURRENT_SOURCE.reset(tok)

    monkeypatch.setenv(llm_mod.PIPELINE_MODEL_ENV, "gemini-3.8-flash")
    monkeypatch.setenv(llm_mod.PIPELINE_THINKING_ENV, "minimal")
    llm_mod.clear_cache()
    try:
        client = llm_mod.get_client("live_pipeline")
        assert client.model == "gemini-3.8-flash"
        assert client.thinking_level == "minimal"
    finally:
        llm_mod.clear_cache()


@pytest.mark.asyncio
async def test_pipeline_coalesces_split_sentence_when_user_continues_during_stt() -> None:
    ws = _QueueHubWS()
    hub = _hub_client()
    stt1_started = asyncio.Event()
    release_stt1 = asyncio.Event()
    calls = 0

    class _CoalescingSTT:
        async def transcribe(self, pcm16k: bytes, *, sample_rate: int = 16_000, hint=None) -> str:
            nonlocal calls
            calls += 1
            if calls == 1:
                stt1_started.set()
                await release_stt1.wait()
                return "Well, I'm mostly working on Jarvis"
            return "and also on some project."

    tts = _FakeTTS()
    run_pipeline = AsyncMock(return_value="Sounds like a busy Sunday!")
    callbacks = LiveCallbacks(
        build_prompt=AsyncMock(return_value=""),
        run_turn=AsyncMock(),
        record_turns=AsyncMock(return_value=0),
        run_pipeline_turn=run_pipeline,
    )
    bridge = JarvisLiveBridge(
        hub,
        callbacks,
        api_key="",
        ws_connector=_connector(ws),
        vad_factory=_fast_vad,
        stt_provider=_CoalescingSTT(),
        tts_provider=tts,
    )

    task = asyncio.create_task(bridge.run_session("live_coal", mode=MODE_PIPELINE))
    await _wait_until(lambda: any(m["type"] == "ready" for m in ws.json_messages()))

    # Clause 1 finishes -> STT #1 starts.
    ws.push(_mic_frame(2000, 200))
    ws.push(_mic_frame(0, 200))
    await asyncio.wait_for(stt1_started.wait(), timeout=2.0)

    # While STT #1 is still running, Roi starts speaking clause 2 (VAD is now recording!).
    ws.push(_mic_frame(2000, 200))
    await _wait_until(lambda: bridge._active._vad.is_recording)

    # Now STT #1 finishes while clause 2 is still being spoken -> must hold clause 1!
    release_stt1.set()
    await asyncio.sleep(0.05)
    run_pipeline.assert_not_awaited()

    # Clause 2 ends -> STT #2 runs and both clauses merge into ONE single ask_jarvis call.
    ws.push(_mic_frame(0, 200))
    await _wait_until(lambda: any(m["type"] == "turn_complete" for m in ws.json_messages()))
    ws.close()
    await task

    run_pipeline.assert_awaited_once_with(
        "Well, I'm mostly working on Jarvis and also on some project.", []
    )
    assert len(tts.spoken) == 1


@pytest.mark.asyncio
async def test_pipeline_paces_tts_playback_so_barge_in_cancels_before_turn_complete() -> None:
    ws = _QueueHubWS()
    hub = _hub_client()
    stt = _FakeSTT(["Tell me a story", "Stop"])

    class _LongAudioTTS:
        model = "long-tts"

        async def synthesize(self, text: str, *, voice: str = "Charon"):
            # Yield ~1.2s of 24 kHz PCM16 across 4 chunks (~0.3s each) on first turn.
            if "story" in text.lower():
                for _ in range(4):
                    yield b"\x01\x02" * 7_200  # 14,400 bytes = 0.3s
            else:
                yield b"\x01\x02" * 20

    run_pipeline = AsyncMock(side_effect=["Here is a long story for you.", "Okay, stopping."])
    callbacks = LiveCallbacks(
        build_prompt=AsyncMock(return_value=""),
        run_turn=AsyncMock(),
        record_turns=AsyncMock(return_value=0),
        run_pipeline_turn=run_pipeline,
    )
    bridge = JarvisLiveBridge(
        hub,
        callbacks,
        api_key="",
        ws_connector=_connector(ws),
        vad_factory=_fast_vad,
        stt_provider=stt,
        tts_provider=_LongAudioTTS(),
    )

    task = asyncio.create_task(bridge.run_session("live_pace", mode=MODE_PIPELINE))
    await _wait_until(lambda: any(m["type"] == "ready" for m in ws.json_messages()))

    # Start turn 1 -> audio starts streaming and stays in speaking state while pacing.
    ws.push(_mic_frame(2000, 200))
    ws.push(_mic_frame(0, 200))
    await _wait_until(lambda: len(ws.audio_frames()) >= 1)
    assert bridge._active._is_speaking is True
    assert not any(m["type"] == "turn_complete" for m in ws.json_messages())

    # Barge in mid-playback -> cancels paced playback cleanly before turn_complete!
    ws.push(_mic_frame(3000, 200))
    await _wait_until(lambda: any(m["type"] == "interrupted" for m in ws.json_messages()))
    ws.push(_mic_frame(0, 200))

    await _wait_until(lambda: any(m["type"] == "turn_complete" for m in ws.json_messages()))
    ws.close()
    await task

    assert run_pipeline.await_count == 2
    assert any(m["type"] == "interrupted" for m in ws.json_messages())


@pytest.mark.asyncio
async def test_pipeline_out_of_order_stt_preserves_utterance_order() -> None:
    ws = _QueueHubWS()
    hub = _hub_client()
    stt1_started = asyncio.Event()
    release_stt1 = asyncio.Event()
    calls = 0

    class _SlowFirstSTT:
        async def transcribe(self, pcm16k: bytes, *, sample_rate: int = 16_000, hint=None) -> str:
            nonlocal calls
            calls += 1
            if calls == 1:
                stt1_started.set()
                await release_stt1.wait()
                return "First clause"
            return "second clause."

    tts = _FakeTTS()
    run_pipeline = AsyncMock(return_value="Got both in order.")
    callbacks = LiveCallbacks(
        build_prompt=AsyncMock(return_value=""),
        run_turn=AsyncMock(),
        record_turns=AsyncMock(return_value=0),
        run_pipeline_turn=run_pipeline,
    )
    bridge = JarvisLiveBridge(
        hub,
        callbacks,
        api_key="",
        ws_connector=_connector(ws),
        vad_factory=_fast_vad,
        stt_provider=_SlowFirstSTT(),
        tts_provider=tts,
    )
    task = asyncio.create_task(bridge.run_session("live_ooo", mode=MODE_PIPELINE))
    await _wait_until(lambda: any(m["type"] == "ready" for m in ws.json_messages()))

    # Utterance 1 starts slow STT #1.
    ws.push(_mic_frame(2000, 200))
    ws.push(_mic_frame(0, 200))
    await asyncio.wait_for(stt1_started.wait(), timeout=2.0)

    # Utterance 2 completes quickly BEFORE STT #1 returns.
    ws.push(_mic_frame(2000, 200))
    ws.push(_mic_frame(0, 200))
    await asyncio.sleep(0.05)
    run_pipeline.assert_not_awaited()

    # Release STT #1 -> must emit/merge strictly as "First clause second clause."
    release_stt1.set()
    await _wait_until(lambda: any(m["type"] == "turn_complete" for m in ws.json_messages()))
    ws.close()
    await task

    run_pipeline.assert_awaited_once_with("First clause second clause.", [])
    user_transcripts = [
        m["text"] for m in ws.json_messages() if m["type"] == "transcript" and m["role"] == "user"
    ]
    assert user_transcripts == ["First clause", " second clause."]


@pytest.mark.asyncio
async def test_pipeline_empty_stt_during_dropped_click_clears_tool_status() -> None:
    ws = _QueueHubWS()
    hub = _hub_client()
    stt1_started = asyncio.Event()
    release_stt1 = asyncio.Event()

    class _EmptySTT:
        async def transcribe(self, pcm16k: bytes, *, sample_rate: int = 16_000, hint=None) -> str:
            stt1_started.set()
            await release_stt1.wait()
            return ""

    callbacks = LiveCallbacks(
        build_prompt=AsyncMock(return_value=""),
        run_turn=AsyncMock(),
        record_turns=AsyncMock(return_value=0),
        run_pipeline_turn=AsyncMock(return_value="unused"),
    )
    bridge = JarvisLiveBridge(
        hub,
        callbacks,
        api_key="",
        ws_connector=_connector(ws),
        vad_factory=_fast_vad,
        stt_provider=_EmptySTT(),
        tts_provider=_FakeTTS(),
    )
    task = asyncio.create_task(bridge.run_session("live_click", mode=MODE_PIPELINE))
    await _wait_until(lambda: any(m["type"] == "ready" for m in ws.json_messages()))

    # Start utterance 1 -> STT emits running.
    ws.push(_mic_frame(2000, 200))
    ws.push(_mic_frame(0, 200))
    await asyncio.wait_for(stt1_started.wait(), timeout=2.0)

    # Brief click starts recording (80 ms >= start_speech_ms=60, < min_speech_ms=120).
    ws.push(_mic_frame(2000, 80))
    await _wait_until(lambda: bridge._active._vad.is_recording)

    # STT #1 returns "" while click is still recording -> holds thinking state.
    release_stt1.set()
    await asyncio.sleep(0.03)

    # Silence drops the short click without emitting an utterance -> must emit tool_status done!
    ws.push(_mic_frame(0, 200))
    await _wait_until(
        lambda: any(
            m == {"type": "tool_status", "state": "done", "name": "stt"} for m in ws.json_messages()
        )
    )
    ws.close()
    await task


@pytest.mark.asyncio
async def test_pipeline_hangup_mid_brain_turn_still_posts_answer_to_hub() -> None:
    ws = _QueueHubWS()
    hub = _hub_client()
    turn_started = asyncio.Event()
    release_turn = asyncio.Event()

    async def _slow_brain(text: str, file_ids: list[str]) -> str:
        turn_started.set()
        await release_turn.wait()
        return "Committed answer after hangup."

    callbacks = LiveCallbacks(
        build_prompt=AsyncMock(return_value=""),
        run_turn=AsyncMock(),
        record_turns=AsyncMock(return_value=0),
        run_pipeline_turn=_slow_brain,
    )
    bridge = JarvisLiveBridge(
        hub,
        callbacks,
        api_key="",
        ws_connector=_connector(ws),
        vad_factory=_fast_vad,
        stt_provider=_FakeSTT(["Run a slow tool"]),
        tts_provider=_FakeTTS(),
    )
    task = asyncio.create_task(bridge.run_session("live_hangup", mode=MODE_PIPELINE))
    await _wait_until(lambda: any(m["type"] == "ready" for m in ws.json_messages()))

    ws.push(_mic_frame(2000, 200))
    ws.push(_mic_frame(0, 200))
    await asyncio.wait_for(turn_started.wait(), timeout=2.0)

    # User hangs up while ask_jarvis is mid-flight; answer must still post to Hub Chat.
    ws.close()
    await asyncio.sleep(0.03)
    release_turn.set()
    await task

    posted_assistant = [
        c.args[0]["text"]
        for c in hub.send_message.call_args_list
        if c.args[0].get("role") == "assistant"
    ]
    assert posted_assistant == ["Committed answer after hangup."]


@pytest.mark.asyncio
async def test_pipeline_failed_photo_persist_does_not_stage_empty_attachment() -> None:
    ws = _QueueHubWS()
    hub = _hub_client(download_attachment=AsyncMock(side_effect=RuntimeError("hub 500")))
    run_pipeline = AsyncMock(return_value="unused")
    callbacks = LiveCallbacks(
        build_prompt=AsyncMock(return_value=""),
        run_turn=AsyncMock(),
        record_turns=AsyncMock(return_value=0),
        save_attachment=AsyncMock(return_value=("f_never", "[file]")),
        run_pipeline_turn=run_pipeline,
    )
    bridge = JarvisLiveBridge(
        hub,
        callbacks,
        api_key="",
        ws_connector=_connector(ws),
        vad_factory=_fast_vad,
        stt_provider=_FakeSTT([]),
        tts_provider=_FakeTTS(),
    )
    task = asyncio.create_task(bridge.run_session("live_failimg", mode=MODE_PIPELINE))
    await _wait_until(lambda: any(m["type"] == "ready" for m in ws.json_messages()))

    ws.push(
        json.dumps({"type": "image_attachment", "attachment_id": "att_01HZX3K5V8Q2M4N6P7R9S0T1VY"})
    )
    await _wait_until(lambda: hub.download_attachment.await_count == 1)
    ws.push(json.dumps({"type": "send_pending_photos"}))
    await asyncio.sleep(0.05)
    ws.close()
    await task

    run_pipeline.assert_not_awaited()
