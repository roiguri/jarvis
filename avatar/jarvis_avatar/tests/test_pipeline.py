"""Unit tests for the Jarvis avatar script parser and audio analyzer."""

from __future__ import annotations

import math
from pathlib import Path
import struct
import wave

from jarvis_avatar.analyze import analyze_audio
from jarvis_avatar.live_server import infer_conversational_cues, serve_live_playground
from jarvis_avatar.script_parser import parse_script
from jarvis_avatar.tts import apply_pronunciations, resolve_edge_settings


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


def test_live_playground_server_serves_html_and_parts() -> None:
    import threading
    import urllib.error
    import urllib.request

    parts_dir = Path("avatar/assets/parts")
    srv = serve_live_playground(parts_dir=parts_dir, host="127.0.0.1", port=0)
    port = srv.server_address[1]
    t = threading.Thread(target=srv.serve_forever, daemon=True)
    t.start()
    try:
        with urllib.request.urlopen(f"http://127.0.0.1:{port}/") as resp:
            assert resp.status == 200
            body = resp.read().decode("utf-8")
            assert "Jarvis Live Avatar" in body
            assert "/api/speak" in body
            assert "/api/export" in body

        with urllib.request.urlopen(f"http://127.0.0.1:{port}/parts/head.png") as resp:
            assert resp.status == 200
            assert resp.read(8).startswith(b"\x89PNG")

        # Path traversal outside parts_dir must return 404
        try:
            urllib.request.urlopen(f"http://127.0.0.1:{port}/parts/../scene.rml")
            assert False, "Expected 404 for path traversal"
        except urllib.error.HTTPError as err:
            assert err.code == 404
    finally:
        srv.shutdown()
        srv.server_close()


def test_infer_conversational_cues() -> None:
    greet_cues = infer_conversational_cues("Good evening, Roi. How may I assist you today?")
    assert greet_cues[0].gesture == 1  # wave
    assert greet_cues[0].expression == 1  # happy
    assert any(c.expression == 2 for c in greet_cues)  # curious on question
    point_cues = infer_conversational_cues("Look right here at your schedule.")
    assert point_cues[0].gesture == 3  # point
    assert point_cues[0].expression == 3  # focused


def test_apply_pronunciations_rewrites_whole_words_only() -> None:
    assert apply_pronunciations("Good evening, Roi.") == "Good evening, Rowey."
    assert apply_pronunciations("Hey Roi, I'm Roi's assistant!") == "Hey Rowey, I'm Rowey's assistant!"
    assert apply_pronunciations("Android stays intact, roi!") == "Android stays intact, Rowey!"


def test_bilingual_auto_voice_selection() -> None:
    # Pure English -> British Jarvis
    v_en, _, _ = resolve_edge_settings(preset="jarvis", text="Good evening, sir.")
    assert v_en == "en-GB-RyanNeural"
    # Hebrew or mixed Hebrew+English -> native he-IL-AvriNeural (speaks both Hebrew & English)
    v_he, _, _ = resolve_edge_settings(preset="jarvis", text="ערב טוב רועי, מה נשמע?")
    assert v_he == "he-IL-AvriNeural"
    v_mix, _, _ = resolve_edge_settings(preset="jarvis", text="Good evening רועי, all systems are nominal.")
    assert v_mix == "he-IL-AvriNeural"


def test_idle_tag_maps_to_mode_and_repeated_gestures_emit_triggers(tmp_path: Path) -> None:
    parsed = parse_script("[explain] First point. [explain] Second point. [none] Done. [idle]")
    assert parsed.clean_text == "First point. Second point. Done."
    assert parsed.cues[0].gesture == 2 and parsed.cues[0].mode is None
    assert parsed.cues[1].gesture == 2 and parsed.cues[1].mode is None
    assert parsed.cues[2].gesture == 0 and parsed.cues[2].mode is None
    assert parsed.cues[3].mode == 0 and parsed.cues[3].gesture is None

    wav_path = _write_test_wav(tmp_path / "repeat.wav")
    frames = analyze_audio(wav_path, fps=24, cues=parsed.cues, pad_tail_s=0.2)
    explain_triggers = [f.frame for f in frames if f.gesture_trigger == 2]
    assert len(explain_triggers) == 2
    assert explain_triggers[1] > explain_triggers[0]
    assert any(f.gesture_trigger == 0 for f in frames)


def test_leading_whitespace_cues_anchor_at_zero_and_f0_detects_pitch() -> None:
    import numpy as np
    from jarvis_avatar.analyze import _estimate_f0_hz

    parsed = parse_script("  [wave]   [happy]   Hello world")
    assert parsed.clean_text == "Hello world"
    assert [c.fraction for c in parsed.cues] == [0.0, 0.0]

    # Pure 120 Hz male-voice tone at 16 kHz -> normalized autocorrelation must hit ~120 Hz (not 240 Hz octave!)
    sr = 16000
    t = np.arange(int(sr * 0.045), dtype=np.float32) / sr
    tone = 0.5 * np.sin(2.0 * math.pi * 120.0 * t)
    f0 = _estimate_f0_hz(tone, sr)
    assert f0 is not None and 115.0 <= f0 <= 125.0


def test_empathetic_and_surprised_expressions_parse_and_infer() -> None:
    parsed = parse_script("[empathetic] I'm sorry to hear that. [surprised] Wait, really?!")
    assert parsed.clean_text == "I'm sorry to hear that. Wait, really?!"
    assert [c.expression for c in parsed.cues] == [4, 5]

    emp_cues = infer_conversational_cues("I am sorry, that sounds tough.")
    assert emp_cues[0].expression == 4
    surp_cues = infer_conversational_cues("Whoa, no way!")
    assert surp_cues[0].expression == 5


def test_gemini_live_app_registers_routes_and_models() -> None:
    from jarvis_avatar.gemini_live import LIVE_MODELS, LIVE_VOICES, create_live_app

    assert "gemini-4-live" in LIVE_MODELS
    assert "Charon" in LIVE_VOICES
    app = create_live_app(parts_dir=Path("avatar/assets/parts"))
    paths = {r.resource.canonical for r in app.router.routes() if r.resource is not None}
    assert "/" in paths
    assert "/ws/live" in paths
    assert "/api/speak" in paths
    assert "/api/export" in paths
    assert "/parts/{name}" in paths





