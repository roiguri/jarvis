"""Unit tests for `voice.vad`: energy utterance endpointing and barge-in gating."""

from __future__ import annotations

import struct

import pytest

from voice.vad import (
    BYTES_PER_MS,
    FRAME_BYTES,
    EnergyUtteranceDetector,
    UtteranceDetector,
    frame_rms,
)


def _pcm_constant(amplitude: int, duration_ms: int) -> bytes:
    """Generate 16 kHz mono PCM16 of constant signed amplitude (exact RMS = |amp|/32768)."""
    samples = (duration_ms * BYTES_PER_MS) // 2
    return struct.pack(f"<{samples}h", *([amplitude] * samples))


def _silence(duration_ms: int) -> bytes:
    return b"\x00" * (duration_ms * BYTES_PER_MS)


def test_detector_conforms_to_protocol() -> None:
    assert isinstance(EnergyUtteranceDetector(), UtteranceDetector)


def test_frame_rms_matches_expected_amplitude() -> None:
    assert frame_rms(b"") == 0.0
    assert frame_rms(_silence(20)) == 0.0
    assert frame_rms(_pcm_constant(3276, 20)) == pytest.approx(3276 / 32768.0, rel=1e-3)


def test_pure_silence_emits_no_events() -> None:
    vad = EnergyUtteranceDetector()
    assert vad.feed(_silence(2000)) == []
    assert not vad.is_recording
    assert vad.flush() is None


def test_speech_then_silence_emits_start_and_utterance_with_preroll() -> None:
    vad = EnergyUtteranceDetector(
        speech_rms=0.015,
        start_speech_ms=100,
        silence_ms=300,
        min_speech_ms=200,
        pre_speech_ms=100,
    )
    # 200 ms silence -> fills 100 ms pre-roll ring buffer
    assert vad.feed(_silence(200)) == []
    # 300 ms speech (~0.05 RMS) -> triggers speech_start at 100 ms
    events = vad.feed(_pcm_constant(1600, 300))
    assert [e.kind for e in events] == ["speech_start"]
    assert vad.is_recording

    # 300 ms silence -> closes utterance
    end_events = vad.feed(_silence(300))
    assert [e.kind for e in end_events] == ["utterance"]
    assert not vad.is_recording
    # Expected bytes: 100 ms pre-roll + 300 ms speech + 300 ms trailing silence = 700 ms
    assert len(end_events[0].pcm) == 700 * BYTES_PER_MS


def test_short_click_below_min_speech_is_discarded() -> None:
    vad = EnergyUtteranceDetector(
        speech_rms=0.015,
        start_speech_ms=60,
        silence_ms=200,
        min_speech_ms=240,
    )
    start = vad.feed(_pcm_constant(1600, 100))
    assert [e.kind for e in start] == ["speech_start"]
    # Only 100 ms of speech < 240 ms min_speech_ms -> dropped after silence
    assert vad.feed(_silence(200)) == []
    assert not vad.is_recording


def test_arbitrary_chunk_sizes_match_frame_aligned_behavior() -> None:
    stream = _silence(120) + _pcm_constant(2000, 320) + _silence(320)

    vad_aligned = EnergyUtteranceDetector(silence_ms=300, min_speech_ms=200, pre_speech_ms=100)
    ev_aligned = vad_aligned.feed(stream)

    vad_jagged = EnergyUtteranceDetector(silence_ms=300, min_speech_ms=200, pre_speech_ms=100)
    ev_jagged = []
    for i in range(0, len(stream), 137):
        ev_jagged.extend(vad_jagged.feed(stream[i : i + 137]))

    assert (
        [e.kind for e in ev_jagged]
        == [e.kind for e in ev_aligned]
        == [
            "speech_start",
            "utterance",
        ]
    )
    assert ev_jagged[1].pcm == ev_aligned[1].pcm


def test_barge_in_requires_stricter_threshold_and_duration_while_speaking() -> None:
    vad = EnergyUtteranceDetector(
        speech_rms=0.015,
        barge_in_rms=0.035,
        start_speech_ms=100,
        barge_in_ms=200,
        silence_ms=300,
        min_speech_ms=200,
    )
    # Soft bleed (~0.025 RMS): above speech_rms, below barge_in_rms -> ignored while speaking
    assert vad.feed(_pcm_constant(820, 400), speaking=True) == []
    assert not vad.is_recording

    # Brief loud pop (100 ms < 200 ms barge_in_ms) -> ignored
    assert vad.feed(_pcm_constant(2500, 100), speaking=True) == []
    assert vad.feed(_silence(60), speaking=True) == []
    assert not vad.is_recording

    # Sustained louder speech (~0.08 RMS for 300 ms) -> emits barge_in
    ev = vad.feed(_pcm_constant(2600, 300), speaking=True)
    assert [e.kind for e in ev] == ["barge_in"]
    assert vad.is_recording

    # Once silence returns (after TTS cancelled, speaking=False) -> utterance emitted
    done = vad.feed(_silence(300), speaking=False)
    assert [e.kind for e in done] == ["utterance"]
    assert len(done[0].pcm) >= 500 * BYTES_PER_MS


def test_max_utterance_cap_forces_emission() -> None:
    vad = EnergyUtteranceDetector(
        start_speech_ms=60,
        silence_ms=500,
        min_speech_ms=200,
        pre_speech_ms=40,
        max_utterance_ms=600,
    )
    events = vad.feed(_pcm_constant(2000, 700))
    kinds = [e.kind for e in events]
    assert kinds[:2] == ["speech_start", "utterance"]
    assert len(events[1].pcm) == 600 * BYTES_PER_MS


def test_flush_returns_in_progress_utterance_only_when_long_enough() -> None:
    vad = EnergyUtteranceDetector(start_speech_ms=60, min_speech_ms=200, silence_ms=500)
    vad.feed(_pcm_constant(2000, 120))
    assert vad.is_recording
    assert vad.flush() is None  # 120 ms < 200 ms

    vad.feed(_pcm_constant(2000, 260))
    assert vad.is_recording
    flushed = vad.flush()
    assert flushed is not None
    assert len(flushed) == 260 * BYTES_PER_MS
    assert not vad.is_recording
    assert FRAME_BYTES == 640


def test_hysteresis_keeps_utterance_open_for_softer_continuation() -> None:
    vad = EnergyUtteranceDetector(
        speech_rms=0.015,
        start_speech_ms=100,
        silence_ms=300,
        min_speech_ms=200,
        pre_speech_ms=60,
    )
    # Soft level (~0.0122 RMS): below speech_rms (0.015), above default continue_rms (~0.00975).
    # Must NOT open a new utterance from idle.
    assert vad.feed(_pcm_constant(400, 400)) == []
    assert not vad.is_recording

    # Start speaking clearly, pause briefly (200 ms < 300 ms), then continue softly.
    assert [e.kind for e in vad.feed(_pcm_constant(1600, 200))] == ["speech_start"]
    assert vad.feed(_silence(200)) == []
    assert vad.feed(_pcm_constant(400, 300)) == []
    assert vad.is_recording  # Soft continuation reset the silence timer

    # Only after a full 300 ms of true silence does the single utterance close.
    done = vad.feed(_silence(300))
    assert [e.kind for e in done] == ["utterance"]
    assert not vad.is_recording


def test_speaking_transition_resets_low_rms_pending_frames() -> None:
    vad = EnergyUtteranceDetector(
        speech_rms=0.015,
        barge_in_rms=0.035,
        start_speech_ms=100,
        barge_in_ms=200,
        silence_ms=300,
        min_speech_ms=200,
    )
    # 80 ms of soft speech (< start_speech_ms=100) while idle sits in _pending_frames.
    assert vad.feed(_pcm_constant(700, 80), speaking=False) == []
    # Assistant starts speaking: a 120 ms loud burst (< barge_in_ms=200) must NOT carry over
    # the earlier 80 ms soft frames to fire an early barge-in.
    assert vad.feed(_pcm_constant(2600, 120), speaking=True) == []
    assert not vad.is_recording


def test_utterance_active_rms_mean_excludes_preroll_and_trailing_silence() -> None:
    vad = EnergyUtteranceDetector(
        speech_rms=0.015,
        start_speech_ms=100,
        silence_ms=1160,
        min_speech_ms=240,
        pre_speech_ms=200,
    )
    # 200 ms silent pre-roll + 400 ms speech at ~0.035 RMS (amp=1147) + 1160 ms trailing silence
    amp = 1147
    expected_rms = amp / 32768.0
    events = vad.feed(_silence(200) + _pcm_constant(amp, 400) + _silence(1160))
    utterances = [e for e in events if e.kind == "utterance"]
    assert len(utterances) == 1
    assert utterances[0].active_rms_mean == pytest.approx(expected_rms, rel=1e-3)
