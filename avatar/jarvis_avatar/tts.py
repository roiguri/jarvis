"""Pluggable TTS providers for Jarvis speaking videos.

Supported providers:
- `edge` (default, zero API key): Microsoft Edge neural voices.
  Includes `--preset jarvis` (measured British butler cadence on `en-GB-RyanNeural`).
- `elevenlabs`: set `ELEVENLABS_API_KEY` and `--voice <voice_id>` (or `ELEVENLABS_VOICE_ID`).
- `clone`: local voice-cloning HTTP server (Chatterbox / XTTS / F5-TTS) accepting
  JSON `{text, ref_audio_b64}` at `JARVIS_TTS_CLONE_URL` (or `--clone-url`).
- `--audio <path>`: bring your own `.wav` / `.mp3` audio file.
"""

from __future__ import annotations

import asyncio
import base64
import json
import os
from pathlib import Path
import re
import subprocess
from typing import Protocol
import urllib.request

import imageio_ffmpeg


DEFAULT_EDGE_VOICE = "en-GB-RyanNeural"
DEFAULT_PRONUNCIATION_PATH = Path(__file__).resolve().parent.parent / "pronunciation.json"

VOICE_PRESETS: dict[str, dict[str, str]] = {
    "default": {"voice": DEFAULT_EDGE_VOICE, "rate": "+0%", "pitch": "+0Hz"},
    "jarvis": {"voice": "en-GB-RyanNeural", "rate": "-4%", "pitch": "-4Hz"},
    "bilingual": {"voice": "en-AU-WilliamMultilingualNeural", "rate": "-3%", "pitch": "-3Hz"},
    "andrew": {"voice": "en-US-AndrewMultilingualNeural", "rate": "-3%", "pitch": "-3Hz"},
    "hebrew": {"voice": "he-IL-AvriNeural", "rate": "-2%", "pitch": "-2Hz"},
    "jarvis-brisk": {"voice": "en-GB-RyanNeural", "rate": "+4%", "pitch": "-3Hz"},
    "warm-uk": {"voice": "en-GB-ThomasNeural", "rate": "-2%", "pitch": "-2Hz"},
}

_HEBREW_RE = re.compile(r"[\u0590-\u05FF]")


def contains_hebrew(text: str) -> bool:
    return bool(_HEBREW_RE.search(text))


class TTSProvider(Protocol):
    def synthesize(self, text: str, out_wav: Path) -> Path:
        """Synthesize `text` to a mono PCM WAV file at `out_wav`."""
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

    def __init__(
        self,
        voice_id: str | None = None,
        api_key: str | None = None,
        model_id: str = "eleven_multilingual_v2",
    ):
        self.voice_id = voice_id or os.environ.get("ELEVENLABS_VOICE_ID", "")
        self.api_key = api_key or os.environ.get("ELEVENLABS_API_KEY", "")
        self.model_id = model_id
        if not self.api_key:
            raise RuntimeError("ELEVENLABS_API_KEY is required for provider='elevenlabs'")
        if not self.voice_id:
            raise RuntimeError("Pass --voice <voice_id> or set ELEVENLABS_VOICE_ID for provider='elevenlabs'")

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


class LocalCloneTTSProvider:
    """Adapter for a local voice-cloning HTTP endpoint (e.g. Chatterbox / XTTS / F5-TTS).

    Expects an HTTP POST endpoint accepting JSON:
        {"text": "...", "ref_audio_b64": "<base64 wav/mp3>"}
    and returning raw WAV/MP3 bytes.
    """

    def __init__(self, ref_audio: Path, endpoint_url: str | None = None):
        self.ref_audio = ref_audio
        self.endpoint_url = endpoint_url or os.environ.get("JARVIS_TTS_CLONE_URL", "http://127.0.0.1:8020/tts")
        if not self.ref_audio.exists():
            raise FileNotFoundError(f"Reference voice clip not found: {self.ref_audio}")

    def synthesize(self, text: str, out_wav: Path) -> Path:
        ref_b64 = base64.b64encode(self.ref_audio.read_bytes()).decode("ascii")
        payload = json.dumps({"text": text, "ref_audio_b64": ref_b64}).encode("utf-8")
        req = urllib.request.Request(
            self.endpoint_url,
            data=payload,
            headers={"Content-Type": "application/json"},
            method="POST",
        )
        out_wav.parent.mkdir(parents=True, exist_ok=True)
        tmp_audio = out_wav.with_suffix(".clone.audio")
        with urllib.request.urlopen(req, timeout=120) as resp:
            tmp_audio.write_bytes(resp.read())
        try:
            return convert_to_wav(tmp_audio, out_wav)
        finally:
            if tmp_audio.exists():
                tmp_audio.unlink()


def resolve_edge_settings(
    *,
    preset: str = "jarvis",
    voice: str | None = None,
    rate: str | None = None,
    pitch: str | None = None,
    text: str = "",
) -> tuple[str, str, str]:
    """Resolve final Edge-TTS (voice, rate, pitch), auto-switching to bilingual/Hebrew when Hebrew is present."""
    effective_preset = preset
    if voice is None and contains_hebrew(text) and preset in ("default", "jarvis", "jarvis-brisk", "warm-uk"):
        # If text is mostly Hebrew -> native he-IL-AvriNeural; if mixed -> en-AU-WilliamMultilingualNeural
        heb_chars = len(_HEBREW_RE.findall(text))
        latin_chars = len(re.findall(r"[A-Za-z]", text))
        effective_preset = "hebrew" if heb_chars >= latin_chars else "bilingual"
    base = VOICE_PRESETS.get(effective_preset, VOICE_PRESETS["default"])
    return (
        voice or base["voice"],
        rate or base["rate"],
        pitch or base["pitch"],
    )


def apply_pronunciations(text: str, pron_path: Path | None = None) -> str:
    """Apply whole-word phonetic overrides for TTS only (display captions stay untouched)."""
    path = pron_path or DEFAULT_PRONUNCIATION_PATH
    if not path.is_file():
        return text
    try:
        mapping: dict[str, str] = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError):
        return text
    result = text
    for word, phonetic in mapping.items():
        if word and phonetic:
            result = re.sub(rf"\b{re.escape(word)}\b", phonetic, result, flags=re.IGNORECASE)
    return result


def prepare_audio(
    *,
    text: str | None = None,
    audio_path: Path | None = None,
    out_wav: Path,
    provider: str = "edge",
    preset: str = "jarvis",
    voice: str | None = None,
    rate: str | None = None,
    pitch: str | None = None,
    ref_audio: Path | None = None,
    clone_url: str | None = None,
) -> Path:
    """Produce a normalized mono PCM WAV from either an audio file or TTS text."""
    if audio_path is not None:
        if not audio_path.exists():
            raise FileNotFoundError(f"Audio file not found: {audio_path}")
        if audio_path.resolve() == out_wav.resolve():
            return out_wav
        return convert_to_wav(audio_path, out_wav)

    if not text:
        raise ValueError("Provide either `text` or `audio_path`.")

    spoken_text = apply_pronunciations(text)

    if provider == "edge":
        v, r, p = resolve_edge_settings(preset=preset, voice=voice, rate=rate, pitch=pitch, text=spoken_text)
        return EdgeTTSProvider(voice=v, rate=r, pitch=p).synthesize(spoken_text, out_wav)
    if provider == "elevenlabs":
        return ElevenLabsTTSProvider(voice_id=voice).synthesize(spoken_text, out_wav)
    if provider == "clone":
        if ref_audio is None:
            raise ValueError("--ref-audio <sample.wav> is required for provider='clone'")
        return LocalCloneTTSProvider(ref_audio=ref_audio, endpoint_url=clone_url).synthesize(spoken_text, out_wav)

    raise ValueError(f"Unsupported TTS provider: {provider!r}. Use 'edge', 'elevenlabs', or 'clone'.")
