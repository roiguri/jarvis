"""Unit tests for `voice.stt`: WAV framing, transcript filtering, and GeminiSTT."""

from __future__ import annotations

import io
import wave
from types import SimpleNamespace
from unittest.mock import AsyncMock

import pytest

from voice.stt import (
    DEFAULT_STT_MODEL,
    STT_MODEL_ENV,
    GeminiSTT,
    STTProvider,
    clean_transcript,
    pcm16_to_wav,
)


def test_gemini_stt_conforms_to_protocol() -> None:
    assert isinstance(GeminiSTT(api_key="test-key"), STTProvider)


def test_pcm16_to_wav_produces_valid_16khz_mono_wav() -> None:
    pcm = b"\x01\x02" * 320
    wav_bytes = pcm16_to_wav(pcm, sample_rate=16_000)
    with wave.open(io.BytesIO(wav_bytes), "rb") as wf:
        assert wf.getnchannels() == 1
        assert wf.getsampwidth() == 2
        assert wf.getframerate() == 16_000
        assert wf.readframes(wf.getnframes()) == pcm


@pytest.mark.parametrize(
    ("raw", "expected"),
    [
        (None, ""),
        ("", ""),
        ("   ", ""),
        ("a", ""),
        ("[silence]", ""),
        ("(Inaudible)", ""),
        ("<background noise>", ""),
        ("你好世界", ""),
        ("مرحبا", ""),
        ("Привет", ""),
        ('"Hey Jarvis, turn off the מזגן"', "Hey Jarvis, turn off the מזגן"),
        ("  תכבה את האור במטבח  ", "תכבה את האור במטבח"),
    ],
)
def test_clean_transcript_filters_noise_and_keeps_english_hebrew(
    raw: str | None, expected: str
) -> None:
    assert clean_transcript(raw) == expected


@pytest.mark.asyncio
async def test_gemini_stt_transcribes_wav_with_minimal_thinking_and_hint() -> None:
    gen = AsyncMock(
        return_value=SimpleNamespace(text='{"transcript": "Hey Jarvis, turn off the מזגן."}')
    )
    fake_client = SimpleNamespace(aio=SimpleNamespace(models=SimpleNamespace(generate_content=gen)))
    stt = GeminiSTT(client=fake_client, model="gemini-3-flash-preview")

    text = await stt.transcribe(b"\x10\x00" * 1600, hint="Room: Kitchen")
    assert text == "Hey Jarvis, turn off the מזגן."

    gen.assert_awaited_once()
    kwargs = gen.await_args.kwargs
    assert kwargs["model"] == "gemini-3-flash-preview"
    wav_part, prompt_text = kwargs["contents"]
    assert wav_part.inline_data.mime_type == "audio/wav"
    assert wav_part.inline_data.data[:4] == b"RIFF"
    assert "Room: Kitchen" in prompt_text
    cfg = kwargs["config"]
    assert "NEVER answer" in cfg.system_instruction
    assert "NEVER translate" in cfg.system_instruction
    assert "describing an image" not in cfg.system_instruction.lower()
    assert "jarvis" not in cfg.system_instruction.lower()
    assert cfg.response_mime_type == "application/json"
    assert cfg.max_output_tokens == 128
    assert cfg.thinking_config.thinking_level.value.lower() == "minimal"


@pytest.mark.asyncio
@pytest.mark.parametrize(
    ("raw_text", "expected"),
    [
        ('{"transcript": ""}', ""),
        ('{"transcript": null}', ""),
        ("{}", ""),
        ('{"other": "value"}', ""),
        ('{"transcript": "turn off the kitchen', "turn off the kitchen"),
        ('{"broken', ""),
        ("Plain fallback transcript", "Plain fallback transcript"),
    ],
)
async def test_gemini_stt_never_leaks_raw_json_syntax(raw_text: str, expected: str) -> None:
    gen = AsyncMock(return_value=SimpleNamespace(text=raw_text))
    fake_client = SimpleNamespace(aio=SimpleNamespace(models=SimpleNamespace(generate_content=gen)))
    stt = GeminiSTT(client=fake_client)
    assert await stt.transcribe(b"\x10\x00" * 1600) == expected


@pytest.mark.asyncio
async def test_gemini_stt_skips_api_on_empty_pcm() -> None:
    gen = AsyncMock()
    fake_client = SimpleNamespace(aio=SimpleNamespace(models=SimpleNamespace(generate_content=gen)))
    stt = GeminiSTT(client=fake_client)
    assert await stt.transcribe(b"") == ""
    gen.assert_not_awaited()


def test_gemini_stt_model_env_override(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv(STT_MODEL_ENV, raising=False)
    assert GeminiSTT(api_key="k").model == DEFAULT_STT_MODEL

    monkeypatch.setenv(STT_MODEL_ENV, "gemini-3.5-flash-lite")
    assert GeminiSTT(api_key="k").model == "gemini-3.5-flash-lite"


def test_gemini_stt_client_uses_v1beta(monkeypatch: pytest.MonkeyPatch) -> None:
    captured: dict = {}

    def _fake_client(**kwargs):
        captured.update(kwargs)
        return SimpleNamespace()

    monkeypatch.setattr("voice.stt.genai.Client", _fake_client)
    stt = GeminiSTT(api_key="test-key")
    stt._get_client()
    assert captured == {"api_key": "test-key", "http_options": {"api_version": "v1beta"}}


@pytest.mark.asyncio
async def test_gemini_stt_drops_implausible_speaking_rate_hallucination(
    caplog: pytest.LogCaptureFixture,
) -> None:
    hallucination = "A fluffy orange cat sitting on a sunlit windowsill. " * 9  # 468 chars
    hallucination = hallucination[:452]
    gen = AsyncMock(return_value=SimpleNamespace(text=f'{{"transcript": "{hallucination}"}}'))
    fake_client = SimpleNamespace(aio=SimpleNamespace(models=SimpleNamespace(generate_content=gen)))
    stt = GeminiSTT(client=fake_client)

    # 2.04s at 16 kHz mono PCM16 (32,000 bytes/sec)
    pcm_2s = b"\x10\x00" * int(16_000 * 2.04)
    with caplog.at_level("WARNING", logger="voice.stt"):
        assert await stt.transcribe(pcm_2s) == ""

    assert any(
        "chars=452" in r.message and "audio=2.04s" in r.message and "cps=" in r.message
        for r in caplog.records
    )
    assert not any("fluffy orange cat" in r.message for r in caplog.records)


def test_clean_transcript_rate_cap_keeps_fast_speech_and_short_clips() -> None:
    # Fast English (~28 chars/sec over 2.0s) -> kept
    fast_en = "Please turn off the living room lights and set the AC to 22"
    assert len(fast_en) / 2.0 < 40.0
    assert clean_transcript(fast_en, audio_s=2.0) == fast_en

    # Fast Hebrew (~24 chars/sec over 1.5s) -> kept
    fast_he = "תכבה בבקשה את האור בסלון ותדליק מזגן"
    assert len(fast_he) / 1.5 < 40.0
    assert clean_transcript(fast_he, audio_s=1.5) == fast_he

    # Short < 1.0s clip with > 40 chars/sec -> kept (rate check only applies to >= 1.0s)
    short_clip = "turn off the kitchen lights right now please"
    assert len(short_clip) / 0.8 > 40.0
    assert clean_transcript(short_clip, audio_s=0.8) == short_clip

    # >= 1.0s clip exceeding 40 chars/sec -> dropped
    assert clean_transcript("x" * 45, audio_s=1.0) == ""
