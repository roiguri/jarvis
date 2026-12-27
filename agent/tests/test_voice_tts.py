"""Unit tests for `voice.tts`: markdown stripping, sentence pipelining, and GeminiTTS."""

from __future__ import annotations

import asyncio
import io
import struct
import wave
from types import SimpleNamespace
from unittest.mock import AsyncMock

import pytest
from google.genai import types

from voice.tts import (
    DEFAULT_TTS_MODEL,
    DEFAULT_TTS_VOICE,
    TTS_MODEL_ENV,
    GeminiTTS,
    TTSProvider,
    chunk_pcm,
    split_sentences,
    strip_markdown_for_speech,
)


def _audio_response(
    pcm: bytes, *, mime_type: str = "audio/L16;codec=pcm;rate=24000"
) -> SimpleNamespace:
    part = SimpleNamespace(inline_data=SimpleNamespace(data=pcm, mime_type=mime_type))
    return SimpleNamespace(candidates=[SimpleNamespace(content=SimpleNamespace(parts=[part]))])


def test_gemini_tts_conforms_to_protocol() -> None:
    assert isinstance(GeminiTTS(api_key="test-key"), TTSProvider)


def test_strip_markdown_for_speech_preserves_prose_hebrew_and_snake_case() -> None:
    raw = (
        "## Weather\n"
        "- **Sunny** and *22°C* in Tel Aviv.\n"
        "- See [forecast](https://example.com/wx) or https://example.com/raw\n"
        "- Use `ha__turn_off` and ha__turn_on for the מזגן.\n"
        "```python\nprint('ignore me')\n```\n"
    )
    cleaned = strip_markdown_for_speech(raw)
    assert "**" not in cleaned
    assert "##" not in cleaned
    assert "https://" not in cleaned
    assert "ignore me" not in cleaned
    assert "Sunny and 22°C in Tel Aviv." in cleaned
    assert "See forecast or" in cleaned
    assert "ha__turn_off and ha__turn_on" in cleaned
    assert "מזגן" in cleaned


def test_split_sentences_merges_tiny_fragments_and_preserves_decimals() -> None:
    assert split_sentences("") == []
    assert split_sentences("Done.") == ["Done."]
    assert split_sentences("It is 22.5 degrees right now.") == ["It is 22.5 degrees right now."]

    parts = split_sentences(
        "Sure thing, I turned off the kitchen lights. The living room AC is set to 22 degrees."
    )
    assert parts == [
        "Sure thing, I turned off the kitchen lights.",
        "The living room AC is set to 22 degrees.",
    ]

    # Tiny opener merges with the following sentence to avoid choppy TTS.
    merged = split_sentences("Done! The living room lights are now off.")
    assert merged == ["Done! The living room lights are now off."]


def test_chunk_pcm_slices_even_frames_under_limit() -> None:
    pcm = b"\x01\x02" * 10_000  # 20,000 bytes
    frames = list(chunk_pcm(pcm, chunk_bytes=4097))  # odd limit rounds down to 4096
    assert all(len(f) <= 4096 and len(f) % 2 == 0 for f in frames)
    assert b"".join(frames) == pcm
    # Odd trailing byte is trimmed so PCM16 frames stay sample-aligned.
    odd_frames = list(chunk_pcm(b"\x01\x02\x03\x04\xff", chunk_bytes=4))
    assert odd_frames == [b"\x01\x02\x03\x04"]


@pytest.mark.asyncio
async def test_gemini_tts_pipelines_sentences_and_chunks_pcm() -> None:
    calls: list[dict] = []
    second_started = asyncio.Event()

    async def _fake_gen(**kwargs):
        calls.append(kwargs)
        if len(calls) == 2:
            second_started.set()
        return _audio_response(bytes([len(calls)]) * 100)

    fake_client = SimpleNamespace(
        aio=SimpleNamespace(models=SimpleNamespace(generate_content=_fake_gen))
    )
    tts = GeminiTTS(client=fake_client, model="gemini-3.8-flash-lite-tts", chunk_bytes=40)

    text = "I turned off the kitchen lights now. Also set the bedroom AC to twenty two."
    chunks: list[bytes] = []
    async for chunk in tts.synthesize(text, voice="Puck"):
        if not chunks:
            # While yielding sentence 1's first chunk, sentence 2 was already scheduled.
            await asyncio.wait_for(second_started.wait(), timeout=1.0)
        chunks.append(chunk)

    assert len(calls) == 2
    assert calls[0]["contents"] == "I turned off the kitchen lights now."
    assert calls[1]["contents"] == "Also set the bedroom AC to twenty two."
    assert all(len(c) <= 40 for c in chunks)
    assert b"".join(chunks) == (bytes([1]) * 100) + (bytes([2]) * 100)
    cfg = calls[0]["config"]
    assert cfg.response_modalities == [types.Modality.AUDIO]
    assert cfg.speech_config.voice_config.prebuilt_voice_config.voice_name == "Puck"


@pytest.mark.asyncio
async def test_gemini_tts_unwraps_wav_and_strips_c2pa_trailer() -> None:
    pcm_payload = b"\x10\x00\x20\x00" * 50  # 200 bytes clean 24 kHz mono PCM16
    buf = io.BytesIO()
    with wave.open(buf, "wb") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(24_000)
        wf.writeframes(pcm_payload)
    # Append a trailing C2PA/SynthID RIFF metadata chunk just like gemini-3.8-*-tts.
    trailer_body = b"Applied imperceptible SynthID watermark. c2pa.edited"
    if len(trailer_body) % 2:
        trailer_body += b"\x00"
    trailer_chunk = b"JUMBF"[:4] + struct.pack("<I", len(trailer_body)) + trailer_body
    wav_with_trailer = bytearray(buf.getvalue())
    wav_with_trailer.extend(trailer_chunk)
    # Update RIFF size header so the container is a valid RIFF WAV with a trailing chunk.
    struct.pack_into("<I", wav_with_trailer, 4, len(wav_with_trailer) - 8)

    async def _fake_gen(**kwargs):
        return _audio_response(bytes(wav_with_trailer), mime_type="audio/wav")

    fake_client = SimpleNamespace(
        aio=SimpleNamespace(models=SimpleNamespace(generate_content=_fake_gen))
    )
    tts = GeminiTTS(client=fake_client, chunk_bytes=64)
    chunks = [chunk async for chunk in tts.synthesize("Hello Roi, the lights are off.")]
    assert b"".join(chunks) == pcm_payload


@pytest.mark.asyncio
async def test_gemini_tts_cancels_prefetched_sentence_on_barge_in() -> None:
    second_cancelled = asyncio.Event()
    second_started = asyncio.Event()

    async def _fake_gen(**kwargs):
        if "first sentence" in kwargs["contents"]:
            return _audio_response(b"\x01\x02" * 50)
        second_started.set()
        try:
            await asyncio.sleep(10)
        except asyncio.CancelledError:
            second_cancelled.set()
            raise

    fake_client = SimpleNamespace(
        aio=SimpleNamespace(models=SimpleNamespace(generate_content=_fake_gen))
    )
    tts = GeminiTTS(client=fake_client, chunk_bytes=40)

    gen = tts.synthesize(
        "Here is the first sentence to speak. And here is a second sentence after it."
    )
    first = await gen.__anext__()
    assert len(first) == 40
    await asyncio.wait_for(second_started.wait(), timeout=1.0)
    await gen.aclose()
    await asyncio.wait_for(second_cancelled.wait(), timeout=1.0)


@pytest.mark.asyncio
async def test_gemini_tts_skips_api_for_empty_or_code_only_text() -> None:
    gen = AsyncMock()
    fake_client = SimpleNamespace(aio=SimpleNamespace(models=SimpleNamespace(generate_content=gen)))
    tts = GeminiTTS(client=fake_client)
    out = [chunk async for chunk in tts.synthesize("```python\nx = 1\n```")]
    assert out == []
    gen.assert_not_awaited()


def test_gemini_tts_model_env_override(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv(TTS_MODEL_ENV, raising=False)
    assert GeminiTTS(api_key="k").model == DEFAULT_TTS_MODEL
    assert DEFAULT_TTS_VOICE == "Charon"

    monkeypatch.setenv(TTS_MODEL_ENV, "gemini-3.8-flash-tts")
    assert GeminiTTS(api_key="k").model == "gemini-3.8-flash-tts"


@pytest.mark.asyncio
async def test_gemini_tts_retrieves_failed_prefetched_task_on_barge_in() -> None:
    second_failed = asyncio.Event()
    loop_errors: list[dict] = []
    loop = asyncio.get_running_loop()
    prev_handler = loop.get_exception_handler()
    loop.set_exception_handler(lambda _loop, ctx: loop_errors.append(ctx))

    async def _fake_gen(**kwargs):
        if "first sentence" in kwargs["contents"]:
            return _audio_response(b"\x01\x02" * 50)
        second_failed.set()
        raise RuntimeError("transient TTS error")

    try:
        fake_client = SimpleNamespace(
            aio=SimpleNamespace(models=SimpleNamespace(generate_content=_fake_gen))
        )
        tts = GeminiTTS(client=fake_client, chunk_bytes=40)
        gen = tts.synthesize(
            "Here is the first sentence to speak. And here is a second sentence after it."
        )
        first = await gen.__anext__()
        assert len(first) == 40
        await asyncio.wait_for(second_failed.wait(), timeout=1.0)
        await asyncio.sleep(0)  # Let next_task finish with its exception before barge-in.
        await gen.aclose()
        await asyncio.sleep(0)
        assert loop_errors == []
    finally:
        loop.set_exception_handler(prev_handler)
