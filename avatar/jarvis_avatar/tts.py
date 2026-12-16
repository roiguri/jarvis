"""Pluggable TTS providers for Jarvis speaking videos.

Supported providers:
- `edge` (default, zero API key): Microsoft Edge neural voices.
  Default voice `en-GB-RyanNeural` (refined British male voice — closest free
  match to Jarvis).
- `elevenlabs` (future custom/cloned Jarvis voice): set `ELEVENLABS_API_KEY`
  and `--voice <voice_id>`.
- `file`: bring your own `.wav` / `.mp3` audio file.
"""

from __future__ import annotations

import asyncio
import os
from pathlib import Path
import shutil
import subprocess
from typing import Protocol
import urllib.request
import json

import imageio_ffmpeg


DEFAULT_EDGE_VOICE = "en-GB-RyanNeural"


class TTSProvider(Protocol):
    def synthesize(self, text: str, out_wav: Path) -> Path:
        """Synthesize `text` to a mono 16kHz/24kHz PCM WAV file at `out_wav`."""
        ...


def convert_to_wav(src: Path, dst_wav: Path, sample_rate: int = 24000) -> Path:
    """Convert any audio file (mp3/m4a/wav/ogg) to clean mono PCM WAV via ffmpeg."""
    ffmpeg = imageio_ffmpeg.get_ffmpeg_exe()
    dst_wav.parent.mkdir(parents=True, exist_ok=True)
    subprocess.run(
        [
            ffmpeg,
            "-y",
            "-loglevel",
            "error",
            "-i",
            str(src),
            "-ac",
            "1",
            "-ar",
            str(sample_rate),
            "-c:a",
            "pcm_s16le",
            str(dst_wav),
        ],
        check=True,
    )
    return dst_wav


class EdgeTTSProvider:
    """Free neural TTS using edge-tts (default: en-GB-RyanNeural)."""

    def __init__(self, voice: str = DEFAULT_EDGE_VOICE, rate: str = "+0%", pitch: str = "+0Hz"):
        self.voice = voice
        self.rate = rate
        self.pitch = pitch

    def synthesize(self, text: str, out_wav: Path) -> Path:
        import edge_tts

        out_wav.parent.mkdir(parents=True, exist_ok=True)
        tmp_mp3 = out_wav.with_suffix(".edge.mp3")

        async def _run() -> None:
            communicate = edge_tts.Communicate(
                text=text,
                voice=self.voice,
                rate=self.rate,
                pitch=self.pitch,
            )
            await communicate.save(str(tmp_mp3))

        asyncio.run(_run())
        try:
            return convert_to_wav(tmp_mp3, out_wav)
        finally:
            if tmp_mp3.exists():
                tmp_mp3.unlink()


class ElevenLabsTTSProvider:
    """Pluggable ElevenLabs provider (supports custom/cloned Jarvis voices)."""

    def __init__(self, voice_id: str, api_key: str | None = None, model_id: str = "eleven_multilingual_v2"):
        self.voice_id = voice_id
        self.api_key = api_key or os.environ.get("ELEVENLABS_API_KEY", "")
        self.model_id = model_id
        if not self.api_key:
            raise RuntimeError("ELEVENLABS_API_KEY is required for provider='elevenlabs'")

    def synthesize(self, text: str, out_wav: Path) -> Path:
        url = f"https://api.elevenlabs.io/v1/text-to-speech/{self.voice_id}"
        payload = json.dumps({"text": text, "model_id": self.model_id}).encode("utf-8")
        req = urllib.request.Request(
            url,
            data=payload,
            headers={
                "xi-api-key": self.api_key,
                "Content-Type": "application/json",
                "Accept": "audio/mpeg",
            },
            method="POST",
        )
        out_wav.parent.mkdir(parents=True, exist_ok=True)
        tmp_mp3 = out_wav.with_suffix(".11labs.mp3")
        with urllib.request.urlopen(req, timeout=60) as resp:
            tmp_mp3.write_bytes(resp.read())
        try:
            return convert_to_wav(tmp_mp3, out_wav)
        finally:
            if tmp_mp3.exists():
                tmp_mp3.unlink()


def prepare_audio(
    *,
    text: str | None = None,
    audio_path: Path | None = None,
    out_wav: Path,
    provider: str = "edge",
    voice: str | None = None,
    rate: str = "+0%",
) -> Path:
    """Produce a normalized mono PCM WAV from either an audio file or TTS text."""
    if audio_path is not None:
        if not audio_path.exists():
            raise FileNotFoundError(f"Audio file not found: {audio_path}")
        if audio_path.resolve() == out_wav.resolve():
            return out_wav
        if audio_path.suffix.lower() == ".wav":
            return convert_to_wav(audio_path, out_wav)
        return convert_to_wav(audio_path, out_wav)

    if not text:
        raise ValueError("Provide either `text` or `audio_path`.")

    if provider == "edge":
        tts = EdgeTTSProvider(voice=voice or DEFAULT_EDGE_VOICE, rate=rate)
        return tts.synthesize(text, out_wav)
    if provider == "elevenlabs":
        if not voice:
            raise ValueError("--voice <voice_id> is required for provider='elevenlabs'")
        tts = ElevenLabsTTSProvider(voice_id=voice)
        return tts.synthesize(text, out_wav)

    raise ValueError(f"Unsupported TTS provider: {provider!r}. Use 'edge' or 'elevenlabs'.")
