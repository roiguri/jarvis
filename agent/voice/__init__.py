"""Channel-agnostic voice primitives for Jarvis (VAD, STT, TTS).

Kept standalone under `agent/voice/` with zero dependency on `agent.py`,
`episodes/`, or any channel adapter so Live engines, voice notes, or future
Home Assistant surfaces can reuse the exact same speech stack.
"""

from voice.stt import DEFAULT_STT_MODEL, GeminiSTT, STTProvider, pcm16_to_wav
from voice.tts import (
    DEFAULT_TTS_MODEL,
    DEFAULT_TTS_VOICE,
    MAX_PCM_CHUNK_BYTES,
    TTS_SAMPLE_RATE,
    GeminiTTS,
    TTSProvider,
    chunk_pcm,
    split_sentences,
    strip_markdown_for_speech,
)
from voice.vad import (
    MIC_SAMPLE_RATE,
    EnergyUtteranceDetector,
    UtteranceDetector,
    VadEvent,
    VadEventKind,
)

__all__ = [
    "DEFAULT_STT_MODEL",
    "DEFAULT_TTS_MODEL",
    "DEFAULT_TTS_VOICE",
    "MAX_PCM_CHUNK_BYTES",
    "MIC_SAMPLE_RATE",
    "TTS_SAMPLE_RATE",
    "EnergyUtteranceDetector",
    "GeminiSTT",
    "GeminiTTS",
    "STTProvider",
    "TTSProvider",
    "UtteranceDetector",
    "VadEvent",
    "VadEventKind",
    "chunk_pcm",
    "pcm16_to_wav",
    "split_sentences",
    "strip_markdown_for_speech",
]
