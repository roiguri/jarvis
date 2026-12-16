"""Unit tests for the Jarvis avatar script parser and audio analyzer."""

from __future__ import annotations

import math
from pathlib import Path
import struct
import wave

from jarvis_avatar.analyze import analyze_audio
from jarvis_avatar.mocap import PoseLandmarks2D, export_rml_animation, smooth_pose_sequence, solve_rig_angles
from jarvis_avatar.script_parser import parse_script
from jarvis_avatar.tts import resolve_edge_settings


def _write_test_wav(path: Path, duration_s: float = 2.0, sr: int = 16000) -> Path:
    """Create a synthetic WAV: 0.2s silence -> 1.2s speech-like tone -> 0.6s silence."""
    n = int(duration_s * sr)
    samples = []
    for i in range(n):
        t = i / sr
        if 0.2 <= t <= 1.4:
            # Modulated voice-like burst
            amp = 0.6 * (0.5 + 0.5 * math.sin(2 * math.pi * 4.0 * t))
            val = amp * math.sin(2 * math.pi * 220.0 * t)
        else:
            val = 0.0
        samples.append(int(max(-1.0, min(1.0, val)) * 32767))

    with wave.open(str(path), "wb") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(sr)
        wf.writeframes(struct.pack(f"<{len(samples)}h", *samples))
    return path


def test_parse_script_extracts_cues_and_strips_tags() -> None:
    parsed = parse_script("[wave] Good evening, sir. [explain] Systems are nominal. [point] Look here.")
    assert parsed.clean_text == "Good evening, sir. Systems are nominal. Look here."
    assert [c.gesture for c in parsed.cues] == [1, 2, 3]
    assert parsed.cues[0].fraction == 0.0
    assert 0.2 < parsed.cues[1].fraction < parsed.cues[2].fraction < 1.0


def test_analyze_audio_tracks_speech_energy_and_cues(tmp_path: Path) -> None:
    wav_path = _write_test_wav(tmp_path / "sample.wav")
    parsed = parse_script("[wave] Hello [explain] world")
    frames = analyze_audio(wav_path, fps=24, cues=parsed.cues, pad_tail_s=0.2)

    assert len(frames) >= 48
    # Initial silence -> idle & zero energy
    assert frames[0].mode == 0
    assert frames[0].energy == 0.0

    # Active middle region -> speaking & elevated mouth energy
    mid_frames = [f for f in frames if 0.4 <= f.time_s <= 1.2]
    assert any(f.mode == 3 for f in mid_frames)
    assert max(f.energy for f in mid_frames) > 50.0

    # Cues applied in order (wave -> explain -> relaxed none at tail)
    assert frames[0].gesture == 1
    assert any(f.gesture == 2 for f in frames)
    assert frames[-1].gesture == 0
    assert frames[-1].mode == 0


def test_voice_preset_jarvis_defaults_and_overrides() -> None:
    v, r, p = resolve_edge_settings(preset="jarvis")
    assert v == "en-GB-RyanNeural"
    assert r == "-4%"
    assert p == "-4Hz"
    v2, r2, p2 = resolve_edge_settings(preset="jarvis", rate="+2%")
    assert (v2, r2, p2) == ("en-GB-RyanNeural", "+2%", "-4Hz")


def test_mocap_solver_and_rml_export() -> None:
    # Synthetic human raising viewer-left hand above shoulder (wave) while viewer-right arm rests
    wave_lm = PoseLandmarks2D(
        vleft_shoulder=(0.40, 0.40),
        vleft_elbow=(0.25, 0.35),
        vleft_wrist=(0.24, 0.18),  # raised above shoulder -> triggers wave palm Solo (0:91)
        vright_shoulder=(0.60, 0.40),
        vright_elbow=(0.65, 0.56),
        vright_wrist=(0.68, 0.72),
        hip_center=(0.50, 0.68),
        nose=(0.50, 0.25),
    )
    poses = [solve_rig_angles(wave_lm) for _ in range(10)]
    assert poses[0].hand_left_solo_id == "0:91"
    assert poses[0].hand_right_solo_id == "0:93"
    smoothed = smooth_pose_sequence(poses)
    rml = export_rml_animation(smoothed, name="gesture_wave_mocap", anim_id="0:120")
    assert '<LinearAnimation fps="60"' in rml
    assert 'name="gesture_wave_mocap" id="0:120"' in rml
    assert '<KeyFrameId value="0:91" frame="0"/>' in rml

