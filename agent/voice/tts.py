"""Text-to-Speech abstraction and Gemini TTS implementation.

Streams raw 24 kHz 16-bit mono PCM chunks (under Hub's 64 KiB WebSocket frame
limit) using the exact same Gemini prebuilt voices (e.g. `Charon`) as Gemini
Live, with sentence-level pipelining so sentence N+1 synthesizes while sentence
N is already playing on the client.
"""

from __future__ import annotations

import asyncio
import contextlib
import io
import logging
import os
import re
import wave
from collections.abc import AsyncIterator, Iterator
from typing import Any, Protocol, runtime_checkable

from google import genai
from google.genai import types

logger = logging.getLogger(__name__)

DEFAULT_TTS_MODEL = "gemini-3.8-flash-lite-tts"
TTS_MODEL_ENV = "JARVIS_TTS_MODEL"
DEFAULT_TTS_VOICE = "Charon"
TTS_SAMPLE_RATE = 24_000
PCM_SAMPLE_WIDTH = 2

# Well under Hub's 64 KiB WS frame cap and ~340 ms of 24 kHz mono PCM16 per
# chunk, keeping barge-in cancellation responsive.
MAX_PCM_CHUNK_BYTES = 16_384
DEFAULT_TTS_TIMEOUT_S = 20.0

_FENCED_CODE_RE = re.compile(r"```[\s\S]*?```")
_INLINE_CODE_RE = re.compile(r"`([^`]+)`")
_MD_LINK_RE = re.compile(r"\[([^\]]+)\]\([^)]+\)")
_BARE_URL_RE = re.compile(r"https?://\S+")
_HEADING_RE = re.compile(r"(?m)^\s{0,3}#{1,6}\s+")
_BULLET_RE = re.compile(r"(?m)^\s*(?:[-*•]+|\d+\.)\s+")
_BOLD_STAR_RE = re.compile(r"\*\*(?=\S)(.+?)(?<=\S)\*\*")
_BOLD_UNDER_RE = re.compile(r"(?<!\w)__(?=\S)(.+?)(?<=\S)__(?!\w)")
_ITALIC_STAR_RE = re.compile(r"(?<!\w)\*(?=\S)(.+?)(?<=\S)\*(?!\w)")
_ITALIC_UNDER_RE = re.compile(r"(?<!\w)_(?=\S)(.+?)(?<=\S)_(?!\w)")
_SENTENCE_SPLIT_RE = re.compile(r"(?<=[.!?])\s+(?=\S)|\n+")


def strip_markdown_for_speech(text: str) -> str:
    """Clean markdown formatting, URLs, and code blocks into plain spoken prose."""
    if not text:
        return ""
    cleaned = _FENCED_CODE_RE.sub(" ", text)
    cleaned = _MD_LINK_RE.sub(r"\1", cleaned)
    cleaned = _BARE_URL_RE.sub("", cleaned)
    cleaned = _INLINE_CODE_RE.sub(r"\1", cleaned)
    cleaned = _HEADING_RE.sub("", cleaned)
    cleaned = _BULLET_RE.sub("", cleaned)
    # Apply bold/italic stripping twice to unwrap nested ***text***.
    for _ in range(2):
        cleaned = _BOLD_STAR_RE.sub(r"\1", cleaned)
        cleaned = _BOLD_UNDER_RE.sub(r"\1", cleaned)
        cleaned = _ITALIC_STAR_RE.sub(r"\1", cleaned)
        cleaned = _ITALIC_UNDER_RE.sub(r"\1", cleaned)
    cleaned = re.sub(r"[ \t]+", " ", cleaned)
    cleaned = re.sub(r"\s*\n\s*", "\n", cleaned)
    return cleaned.strip()


def split_sentences(text: str, *, min_chunk_chars: int = 24) -> list[str]:
    """Split spoken text into synthesis-sized sentence chunks for pipelining.

    Very short fragments (< `min_chunk_chars`) are merged with their neighbor
    to avoid choppy prosody and redundant TTS round-trips.
    """
    cleaned = text.strip()
    if not cleaned:
        return []
    raw_parts = [p.strip() for p in _SENTENCE_SPLIT_RE.split(cleaned) if p and p.strip()]
    if not raw_parts:
        return []
    merged: list[str] = []
    for part in raw_parts:
        if merged and len(merged[-1]) < min_chunk_chars:
            merged[-1] = f"{merged[-1]} {part}"
        else:
            merged.append(part)
    if len(merged) > 1 and len(merged[-1]) < min_chunk_chars:
        merged[-2] = f"{merged[-2]} {merged[-1]}"
        merged.pop()
    return merged


def chunk_pcm(pcm: bytes, chunk_bytes: int = MAX_PCM_CHUNK_BYTES) -> Iterator[bytes]:
    """Slice raw PCM16 bytes into sample-aligned frames of at most `chunk_bytes`."""
    usable = len(pcm) - (len(pcm) % PCM_SAMPLE_WIDTH)
    if usable <= 0:
        return
    size = max(PCM_SAMPLE_WIDTH, chunk_bytes - (chunk_bytes % PCM_SAMPLE_WIDTH))
    for offset in range(0, usable, size):
        yield pcm[offset : min(offset + size, usable)]


@runtime_checkable
class TTSProvider(Protocol):
    """Streaming text-to-speech interface yielding 24 kHz mono PCM16 chunks."""

    def synthesize(self, text: str, *, voice: str = DEFAULT_TTS_VOICE) -> AsyncIterator[bytes]: ...


def _decode_audio_part(data: bytes, mime_type: str | None) -> bytes:
    """Return raw PCM16 frames from a Gemini inline audio part.

    Newer Gemini TTS models (`gemini-3.8-*-tts`) return `audio/wav` with a RIFF
    header and a trailing C2PA/SynthID metadata chunk after `data`. Unwrapping
    via `wave` strips both so only clean 24 kHz mono PCM16 reaches the client,
    while older raw `audio/L16` responses pass through unchanged.
    """
    mime = (mime_type or "").lower()
    is_wav = mime.startswith(("audio/wav", "audio/x-wav")) or (
        len(data) >= 12 and data[:4] == b"RIFF" and data[8:12] == b"WAVE"
    )
    if not is_wav:
        return data
    try:
        with wave.open(io.BytesIO(data), "rb") as wf:
            return wf.readframes(wf.getnframes())
    except (wave.Error, EOFError):
        logger.warning("failed to unwrap WAV TTS response; dropping malformed audio part")
        return b""


def _extract_pcm(response: Any) -> bytes:
    """Collect inline PCM bytes from a `generate_content` response."""
    out = bytearray()
    for candidate in getattr(response, "candidates", None) or []:
        content = getattr(candidate, "content", None)
        for part in getattr(content, "parts", None) or []:
            inline = getattr(part, "inline_data", None)
            data = getattr(inline, "data", None) if inline is not None else None
            if data:
                mime_type = getattr(inline, "mime_type", None)
                out.extend(_decode_audio_part(data, mime_type))
    return bytes(out)


class GeminiTTS:
    """Sentence-pipelined TTS backed by Gemini TTS (24 kHz mono PCM16, unwrapping WAV)."""

    def __init__(
        self,
        *,
        client: Any | None = None,
        api_key: str | None = None,
        model: str | None = None,
        timeout_s: float = DEFAULT_TTS_TIMEOUT_S,
        chunk_bytes: int = MAX_PCM_CHUNK_BYTES,
    ) -> None:
        self._client = client
        self._api_key = api_key if api_key is not None else os.getenv("GOOGLE_API_KEY", "")
        self._model = model or os.getenv(TTS_MODEL_ENV, "").strip() or DEFAULT_TTS_MODEL
        self._timeout_s = timeout_s
        self._chunk_bytes = chunk_bytes

    @property
    def model(self) -> str:
        return self._model

    def _get_client(self) -> Any:
        if self._client is None:
            if not self._api_key:
                raise RuntimeError("GOOGLE_API_KEY is not configured for GeminiTTS")
            self._client = genai.Client(
                api_key=self._api_key, http_options={"api_version": "v1beta"}
            )
        return self._client

    async def _synthesize_sentence(self, sentence: str, voice: str) -> bytes:
        config = types.GenerateContentConfig(
            response_modalities=[types.Modality.AUDIO],
            speech_config=types.SpeechConfig(
                voice_config=types.VoiceConfig(
                    prebuilt_voice_config=types.PrebuiltVoiceConfig(voice_name=voice)
                )
            ),
        )
        client = self._get_client()
        response = await asyncio.wait_for(
            client.aio.models.generate_content(
                model=self._model,
                contents=sentence,
                config=config,
            ),
            timeout=self._timeout_s,
        )
        return _extract_pcm(response)

    async def synthesize(
        self, text: str, *, voice: str = DEFAULT_TTS_VOICE
    ) -> AsyncIterator[bytes]:
        """Yield 24 kHz mono PCM16 chunks for `text`, pipelining consecutive sentences."""
        spoken = strip_markdown_for_speech(text)
        sentences = split_sentences(spoken)
        if not sentences:
            return
        chosen_voice = (voice or DEFAULT_TTS_VOICE).strip() or DEFAULT_TTS_VOICE

        current_task: asyncio.Task[bytes] | None = None
        next_task: asyncio.Task[bytes] | None = asyncio.create_task(
            self._synthesize_sentence(sentences[0], chosen_voice)
        )
        try:
            for idx in range(len(sentences)):
                current_task = next_task
                assert current_task is not None
                if idx + 1 < len(sentences):
                    next_task = asyncio.create_task(
                        self._synthesize_sentence(sentences[idx + 1], chosen_voice)
                    )
                else:
                    next_task = None

                pcm = await current_task
                for frame in chunk_pcm(pcm, self._chunk_bytes):
                    yield frame
        finally:
            for task in (current_task, next_task):
                if task is None:
                    continue
                if not task.done():
                    task.cancel()
                with contextlib.suppress(asyncio.CancelledError, Exception):
                    await task
