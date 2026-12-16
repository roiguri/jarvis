# Jarvis Avatar & Speaking Video Framework

Lightweight, CPU-friendly Rive pipeline for generating speaking Jarvis videos — built on the exact same `JarvisSM` ViewModel contract ([`contract.json`](./contract.json)) that will later power live voice chat in Android (`rive-android`).

## Setup

```bash
cd avatar
python3 -m venv .venv
.venv/bin/pip install -r requirements.txt
```

Requires the [Rive CLI](https://rive.app/cli) (`~/.rive/bin/rive`).

## Usage

### 1. Render a speaking video from text (with inline gesture cues)
```bash
PYTHONPATH=avatar avatar/.venv/bin/python -m jarvis_avatar render \
  --text "[wave] Good evening, sir. [explain] All systems are nominal and your morning briefing is ready." \
  --theme dark \
  --aspect 9:16 \
  --captions \
  --out avatar/out/demo.mp4
```

Supported inline tags: `[wave]`, `[explain]`, `[point]`, `[none]`, `[thinking]`, `[listening]`.

### 2. Render from your own audio file (e.g. custom/cloned Jarvis voice)
```bash
PYTHONPATH=avatar avatar/.venv/bin/python -m jarvis_avatar render \
  --audio path/to/voice.mp3 \
  --crop bust \
  --aspect 1:1 \
  --out avatar/out/custom.mp4
```

### 3. Custom Jarvis Voice (Presets, ElevenLabs, or Local Voice Clone)
```bash
# Built-in measured British butler preset (default: --preset jarvis)
PYTHONPATH=avatar avatar/.venv/bin/python -m jarvis_avatar render \
  --preset jarvis --text "[wave] Good evening, sir." --out avatar/out/jarvis_butler.mp4

# ElevenLabs cloned voice (keep keys in ~/.secrets/jarvis/)
ELEVENLABS_API_KEY=... PYTHONPATH=avatar avatar/.venv/bin/python -m jarvis_avatar render \
  --provider elevenlabs --voice <your_voice_id> \
  --text "At your service, sir." --out avatar/out/jarvis_11labs.mp4

# Local voice-cloning server (Chatterbox / XTTS / F5-TTS)
PYTHONPATH=avatar avatar/.venv/bin/python -m jarvis_avatar render \
  --provider clone --ref-audio path/to/jarvis_sample.wav \
  --clone-url http://127.0.0.1:8020/tts \
  --text "All systems are nominal, sir." --out avatar/out/jarvis_clone.mp4
```

### 4. Import Real Human Motion from Video (`mocap`)
Install optional `mediapipe` once (`avatar/.venv/bin/pip install mediapipe`), record a 2–5s clip of yourself waving, explaining, or pointing, and export a ready-to-paste Rive `<LinearAnimation>` block:
```bash
PYTHONPATH=avatar avatar/.venv/bin/python -m jarvis_avatar mocap \
  --video my_wave.mp4 --name gesture_wave_human --id 0:120 --out avatar/out/my_wave.rml
```

### 5. Interactive Rive Preview & Publishing `.riv` for Android
```bash
# Open live Rive preview window
PYTHONPATH=avatar avatar/.venv/bin/python -m jarvis_avatar preview

# Export signed jarvis.riv for Android (rive-android) / Web
rive login
rive avatar/rive --publish
```
