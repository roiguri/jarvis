"""Speech-to-Text abstraction and Gemini Flash implementation.

Wraps raw 16 kHz mono PCM16 into an in-memory WAV and transcribes via
`google-genai` using minimal thinking for low latency and strong mixed
English/Hebrew code-switching accuracy.
"""

from __future__ import annotations

import asyncio
import io
import logging
import os
import re
import wave
from typing import Any, Protocol, runtime_checkable

from google import genai
from google.genai import types

logger = logging.getLogger(__name__)

DEFAULT_STT_MODEL = "gemini-3-flash-preview"
STT_MODEL_ENV = "JARVIS_STT_MODEL"
STT_SAMPLE_RATE = 16_000
DEFAULT_STT_TIMEOUT_S = 15.0

_MIN_TRANSCRIPT_CHARS = 2

# Non-target scripts (CJK, Japanese kana, Hangul, Cyrillic, Arabic) that unconstrained
# multilingual ASR occasionally hallucinates on room hiss or short Hebrew/English clips.
_UNEXPECTED_SCRIPT_RE = re.compile(
    r"[\u0400-\u04ff\u0600-\u06ff\u3040-\u30ff\u4e00-\u9fff\uac00-\ud7af]"
)

# Bracketed non-speech markers models sometimes emit on silence or background noise.
_NON_SPEECH_MARKER_RE = re.compile(
    r"^\s*[\[\(<]\s*(?:silence|inaudible|noise|background noise|music|cough|blank_audio|no speech)\s*[\]\)>]\s*$",
    re.IGNORECASE,
)

_DEFAULT_STT_PROMPT = (
    "Transcribe the spoken audio verbatim in the exact language spoken. "
    "NEVER translate between languages: write English words in Latin script and "
    "only use Hebrew script for words actually spoken in Hebrew. "
    "If the clip is spoken in English, output pure English. "
    "The assistant is named Jarvis. "
    "Return ONLY the exact spoken words with no commentary or quotes. "
    "If the audio is silence, background noise, or unintelligible, return an empty string."
)


def pcm16_to_wav(pcm: bytes, sample_rate: int = STT_SAMPLE_RATE) -> bytes:
    """Wrap raw little-endian mono 16-bit PCM bytes in a standard RIFF WAV container."""
    buf = io.BytesIO()
    with wave.open(buf, "wb") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(sample_rate)
        wf.writeframes(pcm)
    return buf.getvalue()


def clean_transcript(raw: str | None) -> str:
    """Normalize model transcription output, dropping silence markers and hallucinations."""
    if not raw:
        return ""
    text = raw.strip()
    if len(text) >= 2 and text[0] == text[-1] and text[0] in ('"', "'"):
        text = text[1:-1].strip()
    if not text or len(text) < _MIN_TRANSCRIPT_CHARS:
        return ""
    if _NON_SPEECH_MARKER_RE.match(text):
        return ""
    if _UNEXPECTED_SCRIPT_RE.search(text):
        logger.info("dropping unexpected-script STT transcript")
        return ""
    return text


@runtime_checkable
class STTProvider(Protocol):
    """Utterance speech-to-text interface accepting raw 16 kHz mono PCM16."""

    async def transcribe(
        self,
        pcm16k: bytes,
        *,
        sample_rate: int = STT_SAMPLE_RATE,
        hint: str | None = None,
    ) -> str: ...


class GeminiSTT:
    """Utterance STT backed by Gemini Flash with minimal thinking."""

    def __init__(
        self,
        *,
        client: Any | None = None,
        api_key: str | None = None,
        model: str | None = None,
        timeout_s: float = DEFAULT_STT_TIMEOUT_S,
        prompt: str = _DEFAULT_STT_PROMPT,
    ) -> None:
        self._client = client
        self._api_key = api_key if api_key is not None else os.getenv("GOOGLE_API_KEY", "")
        self._model = model or os.getenv(STT_MODEL_ENV, "").strip() or DEFAULT_STT_MODEL
        self._timeout_s = timeout_s
        self._prompt = prompt

    @property
    def model(self) -> str:
        return self._model

    def _get_client(self) -> Any:
        if self._client is None:
            if not self._api_key:
                raise RuntimeError("GOOGLE_API_KEY is not configured for GeminiSTT")
            self._client = genai.Client(
                api_key=self._api_key, http_options={"api_version": "v1beta"}
            )
        return self._client

    async def transcribe(
        self,
        pcm16k: bytes,
        *,
        sample_rate: int = STT_SAMPLE_RATE,
        hint: str | None = None,
    ) -> str:
        """Transcribe a single PCM16 utterance; returns `""` on silence or noise."""
        if not pcm16k:
            return ""
        wav_bytes = pcm16_to_wav(pcm16k, sample_rate=sample_rate)
        prompt = (
            f"{self._prompt}\nContext hint: {hint.strip()}"
            if hint and hint.strip()
            else self._prompt
        )
        config = types.GenerateContentConfig(
            temperature=0.0,
            thinking_config=types.ThinkingConfig(thinking_level=types.ThinkingLevel.MINIMAL),
        )
        client = self._get_client()
        response = await asyncio.wait_for(
            client.aio.models.generate_content(
                model=self._model,
                contents=[
                    types.Part.from_bytes(data=wav_bytes, mime_type="audio/wav"),
                    prompt,
                ],
                config=config,
            ),
            timeout=self._timeout_s,
        )
        return clean_transcript(getattr(response, "text", None))
