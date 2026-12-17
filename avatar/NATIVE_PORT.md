# Native Android & Jarvis Live Mode Porting Guide

This document captures everything proven in the standalone `avatar/` lab so it can be ported cleanly into `android/`, `hub/`, and `agent/` with zero guesswork.

---

## 1. Assets to Bundle in Android (~746 KB total)

Copy the 13 modular 2× Retina PNGs from `avatar/assets/parts/` + `avatar/contract.json` (`v2.1.0`) into `android/app/src/main/assets/avatar/`:

- **Core:** `head.png` (transplanted from `jarvis_mark_large.png`, blank dark visor), `torso.png`, `legs_pelvis.png`
- **Left Arm (viewer's left):** `shoulder_left.png`, `arm_left_upper.png`, `arm_left_forearm.png`, `hand_left_relaxed.png`, `hand_wave_front.png`
- **Right Arm (viewer's right):** `shoulder_right.png`, `arm_right_upper.png`, `arm_right_forearm.png`, `hand_right_relaxed.png`, `hand_point_right.png`

All part offsets, concentric joint pivots, crop boxes (`fullBody`, `bustChat`), and 2nd-order spring `(stiffness, damping)` constants are defined in [`contract.json`](./contract.json).

---

## 2. Jetpack Compose Renderer (`JarvisAvatar`)

Port the rendering loop from [`renderer.py`](./jarvis_avatar/renderer.py) / [`live.html`](./jarvis_avatar/live.html) directly to Compose `Canvas` (`withFrameNanos` at 60/120 Hz):

- **Z-order:**
  1. Ground radial shadow (when `fullBody`) + `legs_pelvis` (1.0 + 0.8% breathing Y-scale anchored at feet `(256, 626)`).
  2. Upper body transform (`torsoBobY` + `torsoLean` spring around `(256, 368)`).
  3. Right arm: shoulder socket ball (`332, 266`) → `arm_right_upper` → metallic elbow ball (`346, 330`, `r=10.6`) → `arm_right_forearm` → wrist ball (`374, 386`, `r=6.2`, skipped on `hand_point_right`) → hand → `shoulder_right` (`0.32×` clamped rotation around `(332, 266)`).
  4. `torso` + chest atom heartbeat glow (`thinking` pulse / `listening` breath / `happy` shimmer).
  5. Left arm: same concentric hierarchy around `(176, 266)` / `(148, 330)` / `(135, 390)`.
  6. `head` + dynamic visor face (clipped matte-glass sheen, ear-disk glow, glowing amber `#E6B960` eyes with transparent `BlendMode.DstOut` masks for `happy` / `focused` / `empathetic`, tall pop for `surprised`, and expression-aware 2-band LED mouth that collapses cleanly to 0 at rest).
- **Framing:** Default to `bustChat` (`40, 36, 432×432`) in Live Voice chat so live captions and Jarvis tool cards sit cleanly underneath.
- **Composed speaking motion (Option A):** Keep arms grounded during normal speech; drive head nods, subtle torso lean, shoulder micro-shrugs, and eye saccades/aversion from prosody; reserve arm gestures for session greeting (`wave`), tool calls (`thinking`), and UI cards (`point`).

---

## 3. Native Android Full-Duplex Audio Pipeline (True Hardware Barge-In)

Unlike mobile browser Web Audio (which bypasses hardware AEC and required a half-duplex mute workaround in `live.html`), native Android gets true speakerphone barge-in out of the box:

- **Audio Mode:** `AudioManager.MODE_IN_COMMUNICATION`.
- **Capture (Mic → Gemini Live):** `AudioRecord` with `AudioSource.VOICE_COMMUNICATION`, 16 kHz mono PCM16, 20ms frames (320 samples), with `AcousticEchoCanceler.create(audioRecord.audioSessionId)` enabled.
- **Playback (Gemini Live → Speaker):** `AudioTrack` with `AudioAttributes.USAGE_VOICE_COMMUNICATION` / `CONTENT_TYPE_SPEECH`, 24 kHz mono PCM16, low-latency mode.
- **On-device Prosody Analyzer (20ms PCM frames, <1% CPU):**
  - **RMS Loudness (`energy` 0..100):** Causal adaptive peak + 40ms attack / 85ms release.
  - **Vowel Width (`widthBias` 0..1):** 2-band energy ratio (`200–900 Hz` vs `1200–3500 Hz`).
  - **Normalized F0 Pitch (`pitchNorm` -1..+1):** 42ms normalized autocorrelation (`75–340 Hz`) relative to running speaker baseline (resets on voice change).

---

## 4. Wiring Gemini 4 Live Into Jarvis Agent & Hub

- **Model:** `gemini-4-live` (0.39s TTFA, native bilingual English + Hebrew, `Charon` / `Orus` / `Fenrir` / `Puck` voices).
- **Server-side bridge:** Mirror [`gemini_live.py`](./jarvis_avatar/gemini_live.py)'s bidirectional WebSocket session in `hub/` or `agent/`, keeping `GOOGLE_API_KEY` strictly on the server (never shipped in the APK).
- **Tool & Lifecycle Mapping:**
  - `server_content.interrupted` → flush `AudioTrack`, cancel active avatar gesture, switch `mode = LISTENING`.
  - Agent tool call start/end → `mode = THINKING` (immediate up-right gaze, chin-ponder pose, pulsing chest atom badge) → `mode = SPEAKING`.
  - User mic RMS during `LISTENING` → ear-disk glow + periodic subtle acknowledgment micro-nods.
