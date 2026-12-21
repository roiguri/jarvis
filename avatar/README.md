# Jarvis Avatar & Live Voice Studio

Lightweight, zero-watermark speaking avatar framework built on 13 modular 2× Retina PNG parts (`avatar/assets/parts/*.png`, ~746 KB total), 2nd-order damped spring physics, prosody-first (RMS + 2-band vowel width + normalized F0 pitch) animation, and a dynamic LED visor face.

Supports both **real-time two-way voice with Gemini 4 Live** (`gemini-4-live`) and **offline H.264/AAC MP4 export** on the exact same animation contract ([`contract.json`](./contract.json) `v2.1.0`).

## Setup

```bash
cd avatar
python3 -m venv .venv
.venv/bin/pip install -r requirements.txt
```

## Usage

### 1. Live Studio (Gemini 4 Live Two-Way Voice + 60fps Preview + MP4 Export)
```bash
# HTTPS enables mobile microphone access over Tailscale:
PYTHONPATH=avatar avatar/.venv/bin/python -m jarvis_avatar live --host 0.0.0.0 --port 8765 --https
```
- **🎙 Live:** Connects to `gemini-4-live` (or `gemini-3.8-live` / `gemini-2.5-flash-native-audio-latest`) via `/ws/live` using `GOOGLE_API_KEY` from env or `~/.secrets/jarvis/agent.env`. Choose between 8 native voices (`Charon`, `Orus`, `Fenrir`, `Puck`, `Kore`, `Aoede`, `Leda`, `Zephyr`).
- **Script & Export:** Type plain text or insert inline cues (`[wave]`, `[point]`, `[explain]`, `[none]`, `[happy]`, `[curious]`, `[focused]`, `[empathetic]`, `[surprised]`, `[neutral]`, `[listening]`, `[thinking]`, `[speaking]`, `[idle]`), toggle `Insert` / `⚡ Live`, and export H.264 MP4s with inline preview.

### 2. CLI Video Export
```bash
PYTHONPATH=avatar avatar/.venv/bin/python -m jarvis_avatar render \
  --text "[wave][happy] Hey Roi, I'm Jarvis, [focused] Roi's personal assistant." \
  --theme dark --aspect 9:16 --crop full --captions \
  --out avatar/out/demo.mp4
```

### 3. Pronunciation Map & Tests
- Edit [`pronunciation.json`](./pronunciation.json) to customize Edge-TTS pronunciation without changing captions (e.g. `{"Roi": "Rowey"}`).
- Run unit tests:
  ```bash
  PYTHONPATH=avatar avatar/.venv/bin/pytest -v avatar/jarvis_avatar/tests/test_pipeline.py
  ```

## Native Android Integration
See [`docs/system/live.md`](../docs/system/live.md) for the full cross-component Live Mode architecture.

### 3D Blender (`bpy`) Pipeline
The production Android Live screen renders `android/app/src/main/assets/avatar3d/jarvis_3d.glb` on Google Filament (`JarvisAvatar3D.kt`), built procedurally in Blender 4.5:

1. **Part builders:** `part_head.py`, `part_torso.py`, `part_hands.py`, `part_legs.py`
2. **Assembly:** `assemble_jarvis_3d.py` (combines parts into a rigged `.blend`)
3. **Animation & GLB export:** `animate_jarvis_3d.py` (bakes `Idle_Loop`, `Thinking_Loop`, `Wave_Hello`, `Point_Card`, etc. into `jarvis_3d.glb`)
4. **Visual scoring helper:** `score_component.py`

All intermediate `.blend` files and renders are written to the gitignored `avatar/out/` directory (overridable via `JARVIS_AVATAR_WORK`).
