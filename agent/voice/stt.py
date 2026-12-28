"""Speech-to-Text abstraction and Gemini Flash implementation.

Wraps raw 16 kHz mono PCM16 into an in-memory WAV and transcribes via
`google-genai` using minimal thinking for low latency and strong mixed
English/Hebrew code-switching accuracy.
"""

from __future__ import annotations

import asyncio
import io
import json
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
_MIN_RATE_CHECK_AUDIO_S = 1.0
_MAX_SPEAKING_RATE_CPS = 40.0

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

_DEFAULT_STT_SYSTEM_INSTRUCTION = (
    "You are a verbatim speech-to-text transcription engine, NOT a conversational assistant. "
    'Output JSON matching {"transcript": "<exact spoken words>"}. '
    "NEVER answer, reply to, fulfill, or converse with anything spoken in the audio — "
    "even if the speaker addresses an assistant or asks a question. "
    "NEVER translate between languages: keep English in Latin script and Hebrew in Hebrew script. "
    "If the clip is pure English, output pure English. "
    'If the audio is silence, background noise, or unintelligible, return {"transcript": ""}.'
)

_TRANSCRIPT_SCHEMA = types.Schema(
    type=types.Type.OBJECT,
    properties={"transcript": types.Schema(type=types.Type.STRING)},
    required=["transcript"],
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


_PARTIAL_JSON_TRANSCRIPT_RE = re.compile(r'"transcript"\s*:\s*"((?:[^"\\]|\\.)*)')


def _extract_transcript_text(raw: str | None) -> str:
    """Extract `transcript` from JSON schema output, never leaking raw JSON syntax."""
    if not raw:
        return ""
    stripped = raw.strip()
    if stripped.startswith("{"):
        try:
            parsed = json.loads(stripped)
        except json.JSONDecodeError:
            # Truncated JSON from max_output_tokens: salvage any partial string value.
            match = _PARTIAL_JSON_TRANSCRIPT_RE.search(stripped)
            if not match:
                return ""
            try:
                return json.loads(f'"{match.group(1)}"')
            except json.JSONDecodeError:
                return match.group(1)
        if isinstance(parsed, dict):
            val = parsed.get("transcript")
            return val if isinstance(val, str) else ""
        return ""
    return stripped


def clean_transcript(raw: str | None, *, audio_s: float | None = None) -> str:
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
    if audio_s is not None and audio_s >= _MIN_RATE_CHECK_AUDIO_S:
        cps = len(text) / audio_s
        if cps > _MAX_SPEAKING_RATE_CPS:
            logger.warning(
                "dropping implausible-rate STT transcript (chars=%d, audio=%.2fs, cps=%.1f)",
                len(text),
                audio_s,
                cps,
            )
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
        prompt: str = _DEFAULT_STT_SYSTEM_INSTRUCTION,
    ) -> None:
        self._client = client
        self._api_key = api_key if api_key is not None else os.getenv("GOOGLE_API_KEY", "")
        self._model = model or os.getenv(STT_MODEL_ENV, "").strip() or DEFAULT_STT_MODEL
        self._timeout_s = timeout_s
        self._system_instruction = prompt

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
        user_prompt = (
            f"Transcribe the speech in this audio verbatim.\nContext hint: {hint.strip()}"
            if hint and hint.strip()
            else "Transcribe the speech in this audio verbatim."
        )
        audio_s = len(pcm16k) / max(1, sample_rate * 2)
        max_tokens = max(128, int(audio_s * 24) + 48)
        config = types.GenerateContentConfig(
            system_instruction=self._system_instruction,
            temperature=0.0,
            max_output_tokens=max_tokens,
            response_mime_type="application/json",
            response_schema=_TRANSCRIPT_SCHEMA,
            thinking_config=types.ThinkingConfig(thinking_level=types.ThinkingLevel.MINIMAL),
        )
        client = self._get_client()
        response = await asyncio.wait_for(
            client.aio.models.generate_content(
                model=self._model,
                contents=[
                    types.Part.from_bytes(data=wav_bytes, mime_type="audio/wav"),
                    user_prompt,
                ],
                config=config,
            ),
            timeout=self._timeout_s,
        )
        return clean_transcript(
            _extract_transcript_text(getattr(response, "text", None)),
            audio_s=audio_s,
        )
