"""Convert speech audio into per-frame Direction 1 avatar states.

Computes syllable-smoothed loudness (`energy`), 2-band spectral vowel width
(`width_bias`: 0=round O/U, 1=wide E/I/S), `mode`, `gesture`, `expression`,
and natural `blink` triggers — identical to the real-time Web Audio math in
`live.html` and ready to port 1-to-1 to Android Kotlin.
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
    mode: int          # 0=idle, 1=listening, 2=thinking, 3=speaking
    gesture: int       # 0=none, 1=wave, 2=explain, 3=point
    energy: float      # 0.0..100.0 (syllable-smoothed mouth openness)
    head_tilt: float   # 0.0..100.0 (50=neutral)
    blink: bool        # True on the exact frame a blink triggers
    width_bias: float = 0.5  # 0.0=round O/U .. 1.0=wide E/I/S
    expression: int = 0      # 0=neutral, 1=happy, 2=curious, 3=focused
    gesture_trigger: int | None = None  # One-shot trigger event on the exact cue frame (0=cancel, 1=wave, 2=explain, 3=point)
    pitch_norm: float = 0.0  # -1.0 (low/falling) .. +1.0 (high/rising prosody pitch relative to speaker baseline)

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


def _estimate_f0_hz(chunk: np.ndarray, sr: int) -> float | None:
    """Normalized autocorrelation F0 estimator for voice (75..340 Hz), immune to 2x octave bias."""
    n = len(chunk)
    if n < 256 or sr < 4000:
        return None
    x = chunk.astype(np.float64) - float(np.mean(chunk))
    if float(np.dot(x, x)) < 1e-6:
        return None
    nfft = 1 << (2 * n - 1).bit_length()
    spec = np.fft.rfft(x, n=nfft)
    acf = np.fft.irfft(spec * np.conj(spec), n=nfft)[:n]
    lag_min = max(1, int(sr // 340))
    lag_max = min(n - 64, int(sr // 75))
    if lag_max <= lag_min:
        return None
    # Normalize each lag by local overlapping window energy sqrt(e0 * e_lag) to eliminate octave-up bias
    csum = np.concatenate(([0.0], np.cumsum(x * x)))
    lags = np.arange(lag_min, lag_max + 1)
    e0 = csum[n - lags]
    elag = csum[n] - csum[lags]
    denom = np.sqrt(np.maximum(1e-12, e0 * elag))
    norm_acf = acf[lag_min : lag_max + 1] / denom
    peak_idx = int(np.argmax(norm_acf))
    if float(norm_acf[peak_idx]) < 0.42:
        return None
    return float(sr) / float(lag_min + peak_idx)


def analyze_audio(
    wav_path: Path,
    *,
    fps: int = 24,
    cues: list[ScriptCue] | None = None,
    auto_gestures: bool = True,
    pad_tail_s: float = 0.45,
    seed: int = 42,
) -> list[TimelineFrame]:
    """Analyze a mono PCM WAV into per-frame Direction 1 timeline states."""
    samples, sr = read_mono_wav(wav_path)
    audio_duration_s = len(samples) / float(sr) if sr > 0 else 0.0
    total_duration_s = audio_duration_s + max(0.0, pad_tail_s)
    n_frames = max(1, int(math.ceil(total_duration_s * fps)))
    hop = max(1, int(round(sr / float(fps))))
    fft_n = max(256, 1 << (hop - 1).bit_length())
    freqs = np.fft.rfftfreq(fft_n, d=1.0 / max(1, sr))
    lo_mask = (freqs >= 200.0) & (freqs <= 900.0)
    hi_mask = (freqs >= 1200.0) & (freqs <= 3500.0)

    # 1. Per-frame RMS loudness + 2-band spectral balance + voice pitch (F0)
    rms_raw = np.zeros(n_frames, dtype=np.float32)
    wide_raw = np.full(n_frames, 0.5, dtype=np.float32)
    f0_raw: list[float | None] = [None] * n_frames
    pitch_win = max(hop, int(round(sr * 0.042)))
    for i in range(n_frames):
        start = i * hop
        end = min(len(samples), start + hop)
        if start < len(samples) and end > start:
            chunk = samples[start:end]
            rms_raw[i] = float(np.sqrt(np.mean(chunk * chunk)))
            if len(chunk) >= 64:
                mag = np.abs(np.fft.rfft(chunk * np.hanning(len(chunk)), n=fft_n))
                lo_avg = float(mag[lo_mask].mean()) if lo_mask.any() else 0.0
                hi_avg = float(mag[hi_mask].mean()) if hi_mask.any() else 0.0
                wide_raw[i] = (hi_avg + 0.05) / (lo_avg + hi_avg + 0.10)
            p_end = min(len(samples), start + pitch_win)
            if rms_raw[i] > 0.012 and (p_end - start) >= 256:
                f0_raw[i] = _estimate_f0_hz(samples[start:p_end], sr)

    active = rms_raw[rms_raw > 0.008]
    peak_ref = max(0.02, float(np.percentile(active, 95)) if len(active) > 0 else 0.1)
    noise_floor = peak_ref * 0.10

    voiced_f0 = [f for f in f0_raw if f is not None]
    f0_base = float(np.median(voiced_f0)) if len(voiced_f0) >= 3 else 135.0

    # 2. Snappy single-stage syllable envelope + pitch prosody smoothing (dt-independent)
    dt = 1.0 / float(max(1, fps))
    attack = 1.0 - math.exp(-dt / 0.040)
    release = 1.0 - math.exp(-dt / 0.085)
    width_alpha = 1.0 - math.exp(-dt / 0.070)
    pitch_alpha = 1.0 - math.exp(-dt / 0.110)

    env = np.zeros(n_frames, dtype=np.float32)
    wide_env = np.full(n_frames, 0.5, dtype=np.float32)
    pitch_env = np.zeros(n_frames, dtype=np.float32)
    prev = 0.0
    prev_w = 0.5
    prev_p = 0.0
    for i in range(n_frames):
        norm = max(0.0, (float(rms_raw[i]) - noise_floor) / (peak_ref - noise_floor))
        target = min(1.0, norm ** 0.80)
        prev = prev + (attack if target > prev else release) * (target - prev)
        if prev < 0.004:
            prev = 0.0
        env[i] = prev
        prev_w = prev_w + width_alpha * (float(wide_raw[i]) - prev_w)
        wide_env[i] = prev_w
        f0 = f0_raw[i]
        p_tgt = max(-1.0, min(1.0, (f0 - f0_base) / max(20.0, 0.28 * f0_base))) if f0 is not None else 0.0
        prev_p = prev_p + pitch_alpha * (p_tgt - prev_p)
        pitch_env[i] = prev_p

    # 3. Speech/silence hysteresis for `mode` (0=idle, 3=speaking)
    silence_hold_frames = max(1, int(round(0.32 * fps)))
    modes = [0] * n_frames
    speaking = False
    silent_run = 0
    for i in range(n_frames):
        if env[i] > 0.12:
            speaking = True
            silent_run = 0
        else:
            silent_run += 1
            if silent_run >= silence_hold_frames:
                speaking = False
        modes[i] = 3 if speaking else 0

    # 4. Gesture, mode, and expression cues (with explicit one-shot gesture_trigger events!)
    gestures = [0] * n_frames
    gesture_triggers: list[int | None] = [None] * n_frames
    expressions = [0] * n_frames
    if cues:
        sorted_cues = sorted(cues, key=lambda c: c.fraction)
        cue_frames: list[tuple[int, ScriptCue]] = [
            (min(n_frames - 1, int(round(c.fraction * audio_duration_s * fps))), c)
            for c in sorted_cues
        ]
        cur_gesture = 0
        cur_expr = 0
        cur_mode_override: int | None = None
        cue_idx = 0
        for i in range(n_frames):
            while cue_idx < len(cue_frames) and cue_frames[cue_idx][0] <= i:
                cue = cue_frames[cue_idx][1]
                if cue.gesture is not None:
                    cur_gesture = cue.gesture
                    gesture_triggers[i] = cue.gesture
                if cue.expression is not None:
                    cur_expr = cue.expression
                if cue.mode is not None:
                    cur_mode_override = cue.mode
                cue_idx += 1
            gestures[i] = cur_gesture
            expressions[i] = cur_expr
            if cur_mode_override is not None:
                modes[i] = cur_mode_override
        tail_start = int(round(audio_duration_s * fps))
        for i in range(tail_start, n_frames):
            gestures[i] = 0
            expressions[i] = 0
            modes[i] = 0
    elif auto_gestures:
        speak_streak = 0
        for i in range(n_frames):
            if modes[i] == 3:
                speak_streak += 1
                if speak_streak >= int(round(0.45 * fps)):
                    gestures[i] = 2
                    if speak_streak == int(round(0.45 * fps)):
                        gesture_triggers[i] = 2
            else:
                speak_streak = 0
                gestures[i] = 0

    # 5. Procedural blinks every 3.0..4.8s
    rng = random.Random(seed)
    blinks = [False] * n_frames
    next_blink_t = rng.uniform(1.2, 2.4)
    for i in range(n_frames):
        t = i / float(fps)
        if t >= next_blink_t:
            if env[i] < 0.35 or t >= next_blink_t + 0.35:
                blinks[i] = True
                next_blink_t = t + rng.uniform(3.0, 4.8)

    # 6. Assemble TimelineFrame list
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
                width_bias=round(float(wide_env[i]), 3),
                expression=expressions[i],
                gesture_trigger=gesture_triggers[i],
                pitch_norm=round(float(pitch_env[i]), 3),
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
