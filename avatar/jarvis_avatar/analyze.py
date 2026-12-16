"""Convert speech audio into per-frame Rive ViewModel states (JarvisSM).

The core loudness envelope math here is intentionally tiny (~15 lines) so the
exact same logic can be ported to Kotlin/Android for Phase 3 live voice chat.
"""

from __future__ import annotations

from dataclasses import asdict, dataclass
import json
import math
from pathlib import Path
import random
import wave

import numpy as np

from .script_parser import ScriptCue


@dataclass(frozen=True)
class TimelineFrame:
    frame: int
    time_s: float
    mode: int        # 0=idle, 1=listening, 2=thinking, 3=speaking
    gesture: int     # 0=none, 1=wave, 2=explain, 3=point
    energy: float    # 0.0..100.0 (Option C mouth open + subtle head nod)
    head_tilt: float # 0.0..100.0 (50=neutral, 0=-6 deg, 100=+6 deg)
    blink: bool      # True on the exact frame a 200ms blink triggers

    def to_dict(self) -> dict:
        return asdict(self)


def read_mono_wav(wav_path: Path) -> tuple[np.ndarray, int]:
    """Read a 16-bit PCM WAV file into float32 mono samples in [-1, 1]."""
    with wave.open(str(wav_path), "rb") as wf:
        n_channels = wf.getnchannels()
        sampwidth = wf.getsampwidth()
        sample_rate = wf.getframerate()
        n_frames = wf.getnframes()
        raw = wf.readframes(n_frames)

    if sampwidth != 2:
        raise ValueError(f"Expected 16-bit PCM WAV, got {sampwidth * 8}-bit")

    samples = np.frombuffer(raw, dtype=np.int16).astype(np.float32) / 32768.0
    if n_channels > 1:
        samples = samples.reshape(-1, n_channels).mean(axis=1)
    return samples, sample_rate


def analyze_audio(
    wav_path: Path,
    *,
    fps: int = 24,
    cues: list[ScriptCue] | None = None,
    auto_gestures: bool = True,
    pad_tail_s: float = 0.45,
    seed: int = 42,
) -> list[TimelineFrame]:
    """Analyze a mono PCM WAV into per-frame JarvisSM ViewModel values."""
    samples, sr = read_mono_wav(wav_path)
    audio_duration_s = len(samples) / float(sr) if sr > 0 else 0.0
    total_duration_s = audio_duration_s + max(0.0, pad_tail_s)
    n_frames = max(1, int(math.ceil(total_duration_s * fps)))
    hop = max(1, int(round(sr / float(fps))))

    # 1. Per-frame raw RMS loudness
    rms_raw = np.zeros(n_frames, dtype=np.float32)
    for i in range(n_frames):
        start = i * hop
        end = min(len(samples), start + hop)
        if start < len(samples) and end > start:
            chunk = samples[start:end]
            rms_raw[i] = float(np.sqrt(np.mean(chunk * chunk)))

    # Adaptive normalization using 95th percentile of active speech frames
    active = rms_raw[rms_raw > 0.008]
    peak_ref = float(np.percentile(active, 95)) if len(active) > 0 else 0.1
    peak_ref = max(peak_ref, 0.02)
    noise_floor = peak_ref * 0.08

    # 2. Fast-attack, smooth-release envelope -> 0..100 energy
    attack = 0.68
    release = 0.28
    env = np.zeros(n_frames, dtype=np.float32)
    prev = 0.0
    for i in range(n_frames):
        norm = max(0.0, (float(rms_raw[i]) - noise_floor) / (peak_ref - noise_floor))
        # Mild compression so conversational syllables open the mouth clearly
        target = min(1.0, norm ** 0.72)
        coeff = attack if target > prev else release
        prev = prev + coeff * (target - prev)
        env[i] = prev

    # 3. Speech/silence hysteresis for `mode` (0=idle, 3=speaking)
    silence_hold_frames = max(1, int(round(0.32 * fps)))
    modes = [0] * n_frames
    speaking = False
    silent_run = 0
    for i in range(n_frames):
        if env[i] > 0.14:
            speaking = True
            silent_run = 0
        else:
            silent_run += 1
            if silent_run >= silence_hold_frames:
                speaking = False
        modes[i] = 3 if speaking else 0

    # 4. Gesture & mode cues (either explicit inline tags or gentle auto-gestures)
    gestures = [0] * n_frames
    if cues:
        sorted_cues = sorted(cues, key=lambda c: c.fraction)
        cue_frames: list[tuple[int, ScriptCue]] = [
            (min(n_frames - 1, int(round(c.fraction * audio_duration_s * fps))), c)
            for c in sorted_cues
        ]
        cur_gesture = 0
        cur_mode_override: int | None = None
        cue_idx = 0
        for i in range(n_frames):
            while cue_idx < len(cue_frames) and cue_frames[cue_idx][0] <= i:
                cue = cue_frames[cue_idx][1]
                if cue.gesture is not None:
                    cur_gesture = cue.gesture
                if cue.mode is not None:
                    cur_mode_override = cue.mode
                cue_idx += 1
            gestures[i] = cur_gesture
            if cur_mode_override is not None:
                modes[i] = cur_mode_override
        # Relax arms cleanly during tail silence after speech ends
        tail_start = int(round(audio_duration_s * fps))
        for i in range(tail_start, n_frames):
            gestures[i] = 0
            modes[i] = 0
    elif auto_gestures:
        # Automatically blend into relaxed `explain` hands during sustained speech
        speak_streak = 0
        for i in range(n_frames):
            if modes[i] == 3:
                speak_streak += 1
                if speak_streak >= int(round(0.45 * fps)):
                    gestures[i] = 2  # explain
            else:
                speak_streak = 0
                gestures[i] = 0

    # 5. Procedural blinks every 3.0..4.8s (preferring low-energy moments)
    rng = random.Random(seed)
    blinks = [False] * n_frames
    next_blink_t = rng.uniform(1.2, 2.4)
    for i in range(n_frames):
        t = i / float(fps)
        if t >= next_blink_t:
            # Delay slightly up to 0.35s if mid-loud-syllable
            if env[i] < 0.35 or t >= next_blink_t + 0.35:
                blinks[i] = True
                next_blink_t = t + rng.uniform(3.0, 4.8)

    # 6. Subtle organic headTilt (0..100, 50=neutral)
    frames: list[TimelineFrame] = []
    for i in range(n_frames):
        t = i / float(fps)
        sway = 14.0 * math.sin(t * 1.15) + 8.0 * math.sin(t * 2.3 + 0.8) * float(env[i])
        tilt = max(0.0, min(100.0, 50.0 + sway))
        frames.append(
            TimelineFrame(
                frame=i,
                time_s=round(t, 4),
                mode=modes[i],
                gesture=gestures[i],
                energy=round(float(env[i]) * 100.0, 1),
                head_tilt=round(tilt, 1),
                blink=blinks[i],
            )
        )
    return frames


def save_timeline(frames: list[TimelineFrame], out_json: Path) -> Path:
    out_json.parent.mkdir(parents=True, exist_ok=True)
    out_json.write_text(
        json.dumps([f.to_dict() for f in frames], indent=2),
        encoding="utf-8",
    )
    return out_json
