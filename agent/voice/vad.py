"""Voice activity detection and utterance endpointing over 16 kHz mono PCM16.

Zero external ML dependencies: computes per-frame RMS energy over 20 ms slices
with a pre-speech ring buffer, sustained-speech start threshold, silence
hangover, hard max-utterance cap, and a stricter barge-in threshold while the
assistant is actively speaking. Designed behind the `UtteranceDetector`
protocol so a neural VAD can be swapped in without changing callers.
"""

from __future__ import annotations

import math
import sys
from array import array
from collections import deque
from dataclasses import dataclass
from typing import Literal, Protocol, runtime_checkable

MIC_SAMPLE_RATE = 16_000
PCM_SAMPLE_WIDTH = 2
FRAME_MS = 20
BYTES_PER_MS = (MIC_SAMPLE_RATE * PCM_SAMPLE_WIDTH) // 1000  # 32 bytes/ms
FRAME_BYTES = FRAME_MS * BYTES_PER_MS  # 640 bytes per 20 ms frame

VadEventKind = Literal["speech_start", "barge_in", "utterance"]


@dataclass(frozen=True)
class VadEvent:
    """One state transition or completed utterance emitted by an `UtteranceDetector`."""

    kind: VadEventKind
    pcm: bytes = b""
    active_rms_mean: float | None = None


@runtime_checkable
class UtteranceDetector(Protocol):
    """Streaming turn-endpointer accepting arbitrary chunks of 16 kHz mono PCM16."""

    @property
    def is_recording(self) -> bool: ...

    def feed(self, pcm16k: bytes, *, speaking: bool = False) -> list[VadEvent]: ...

    def flush(self) -> bytes | None: ...

    def reset(self) -> None: ...


def frame_rms(pcm16: bytes) -> float:
    """Normalized RMS amplitude in [0.0, 1.0] for little-endian signed 16-bit PCM."""
    usable = len(pcm16) - (len(pcm16) % PCM_SAMPLE_WIDTH)
    if usable <= 0:
        return 0.0
    samples = array("h")
    samples.frombytes(pcm16[:usable])
    if sys.byteorder == "big":
        samples.byteswap()
    if not samples:
        return 0.0
    mean_sq = sum(s * s for s in samples) / len(samples)
    return math.sqrt(mean_sq) / 32768.0


class EnergyUtteranceDetector:
    """Energy/RMS utterance endpointer with pre-speech buffer and barge-in gating.

    Default thresholds sit above Android's client-side RMS noise gate (0.008)
    and require sustained loudness before opening an utterance or interrupting
    active TTS playback.
    """

    def __init__(
        self,
        *,
        speech_rms: float = 0.015,
        continue_rms: float | None = None,
        barge_in_rms: float = 0.030,
        start_speech_ms: int = 100,
        barge_in_ms: int = 220,
        silence_ms: int = 1150,
        min_speech_ms: int = 240,
        pre_speech_ms: int = 200,
        max_utterance_ms: int = 30_000,
    ) -> None:
        resolved_continue_rms = speech_rms * 0.65 if continue_rms is None else continue_rms
        if speech_rms <= 0 or resolved_continue_rms <= 0 or barge_in_rms <= 0:
            raise ValueError("RMS thresholds must be positive")
        if (
            start_speech_ms < FRAME_MS
            or barge_in_ms < FRAME_MS
            or silence_ms < FRAME_MS
            or min_speech_ms < FRAME_MS
        ):
            raise ValueError(f"Timing parameters must be >= {FRAME_MS} ms")
        if pre_speech_ms < 0:
            raise ValueError("pre_speech_ms must be >= 0")
        if max_utterance_ms < min_speech_ms:
            raise ValueError("max_utterance_ms must be >= min_speech_ms")

        self._speech_rms = speech_rms
        self._continue_rms = min(speech_rms, resolved_continue_rms)
        self._barge_in_rms = barge_in_rms
        self._start_speech_ms = start_speech_ms
        self._barge_in_ms = barge_in_ms
        self._silence_ms = silence_ms
        self._min_speech_ms = min_speech_ms
        self._max_utterance_ms = max_utterance_ms
        self._pre_roll_frames = pre_speech_ms // FRAME_MS

        self._remainder = bytearray()
        self._pre_roll: deque[bytes] = deque(maxlen=self._pre_roll_frames)
        self._pending_frames: list[bytes] = []
        self._pending_rms: list[float] = []
        self._pending_ms = 0
        self._was_speaking = False

        self._recording = False
        self._barge_in_sent = False
        self._barge_in_accum_ms = 0
        self._utterance = bytearray()
        self._utterance_ms = 0
        self._active_speech_ms = 0
        self._trailing_silence_ms = 0
        self._active_rms_sum = 0.0
        self._active_rms_count = 0
        self._silence_rms_sum = 0.0
        self._silence_rms_count = 0

    @property
    def is_recording(self) -> bool:
        return self._recording

    @property
    def speech_rms(self) -> float:
        return self._speech_rms

    def reset(self) -> None:
        """Drop all buffered audio and return to idle."""
        self._remainder.clear()
        self._pre_roll.clear()
        self._pending_frames.clear()
        self._pending_rms.clear()
        self._pending_ms = 0
        self._was_speaking = False
        self._clear_recording()

    def _clear_recording(self) -> None:
        self._recording = False
        self._barge_in_sent = False
        self._barge_in_accum_ms = 0
        self._utterance.clear()
        self._utterance_ms = 0
        self._active_speech_ms = 0
        self._trailing_silence_ms = 0
        self._active_rms_sum = 0.0
        self._active_rms_count = 0
        self._silence_rms_sum = 0.0
        self._silence_rms_count = 0

    def feed(self, pcm16k: bytes, *, speaking: bool = False) -> list[VadEvent]:
        """Process incoming 16 kHz PCM16 bytes and return any resulting VAD events."""
        if not pcm16k:
            return []
        self._remainder.extend(pcm16k)
        events: list[VadEvent] = []
        offset = 0
        total = len(self._remainder)
        while total - offset >= FRAME_BYTES:
            frame = bytes(self._remainder[offset : offset + FRAME_BYTES])
            offset += FRAME_BYTES
            self._process_frame(frame, speaking=speaking, events=events)
        if offset:
            del self._remainder[:offset]
        return events

    def flush(self) -> bytes | None:
        """Finalize any in-progress utterance (e.g. on call hang-up)."""
        if not self._recording:
            self.reset()
            return None
        pcm = bytes(self._utterance) if self._active_speech_ms >= self._min_speech_ms else None
        self.reset()
        return pcm

    def _process_frame(self, frame: bytes, *, speaking: bool, events: list[VadEvent]) -> None:
        rms = frame_rms(frame)
        if not self._recording:
            if speaking and not self._was_speaking and self._pending_frames:
                # Drop sub-barge-in pre-speech frames when assistant playback starts so they
                # cannot shorten the required barge-in sustain window.
                for old in self._pending_frames:
                    self._pre_roll.append(old)
                self._pending_frames.clear()
                self._pending_rms.clear()
                self._pending_ms = 0
            self._was_speaking = speaking
            threshold = self._barge_in_rms if speaking else self._speech_rms
            required_ms = self._barge_in_ms if speaking else self._start_speech_ms
            if rms >= threshold:
                self._pending_frames.append(frame)
                self._pending_rms.append(rms)
                self._pending_ms += FRAME_MS
                if self._pending_ms >= required_ms:
                    self._begin_recording(speaking=speaking, events=events)
            else:
                if self._pending_frames:
                    for old in self._pending_frames:
                        self._pre_roll.append(old)
                    self._pending_frames.clear()
                    self._pending_rms.clear()
                    self._pending_ms = 0
                self._pre_roll.append(frame)
            return

        # Recording an active utterance: use the lower `continue_rms` hysteresis threshold
        # so softer trailing syllables don't prematurely start the end-of-speech countdown.
        self._was_speaking = speaking
        self._utterance.extend(frame)
        self._utterance_ms += FRAME_MS

        if rms >= self._continue_rms:
            if self._silence_rms_count:
                self._active_rms_sum += self._silence_rms_sum
                self._active_rms_count += self._silence_rms_count
                self._silence_rms_sum = 0.0
                self._silence_rms_count = 0
            self._active_rms_sum += rms
            self._active_rms_count += 1
            self._active_speech_ms += FRAME_MS
            self._trailing_silence_ms = 0
        else:
            self._silence_rms_sum += rms
            self._silence_rms_count += 1
            self._trailing_silence_ms += FRAME_MS

        if speaking and not self._barge_in_sent:
            if rms >= self._barge_in_rms:
                self._barge_in_accum_ms += FRAME_MS
                if self._barge_in_accum_ms >= self._barge_in_ms:
                    self._barge_in_sent = True
                    events.append(VadEvent("barge_in"))
            else:
                self._barge_in_accum_ms = 0

        if (
            self._trailing_silence_ms >= self._silence_ms
            or self._utterance_ms >= self._max_utterance_ms
        ):
            if self._active_speech_ms >= self._min_speech_ms:
                active_rms_mean = (
                    self._active_rms_sum / self._active_rms_count if self._active_rms_count else 0.0
                )
                events.append(
                    VadEvent(
                        "utterance",
                        pcm=bytes(self._utterance),
                        active_rms_mean=active_rms_mean,
                    )
                )
            self._clear_recording()

    def _begin_recording(self, *, speaking: bool, events: list[VadEvent]) -> None:
        self._recording = True
        self._utterance.clear()
        for pre in self._pre_roll:
            self._utterance.extend(pre)
        self._pre_roll.clear()
        for pending in self._pending_frames:
            self._utterance.extend(pending)
        self._utterance_ms = len(self._utterance) // BYTES_PER_MS
        self._active_speech_ms = self._pending_ms
        self._trailing_silence_ms = 0
        self._active_rms_sum = sum(self._pending_rms)
        self._active_rms_count = len(self._pending_rms)
        self._silence_rms_sum = 0.0
        self._silence_rms_count = 0
        self._pending_frames.clear()
        self._pending_rms.clear()
        self._pending_ms = 0
        if speaking:
            self._barge_in_sent = True
            self._barge_in_accum_ms = self._barge_in_ms
            events.append(VadEvent("barge_in"))
        else:
            self._barge_in_sent = False
            self._barge_in_accum_ms = 0
            events.append(VadEvent("speech_start"))
