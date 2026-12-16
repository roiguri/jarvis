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

### 3. Swap in ElevenLabs (custom Jarvis voice)
```bash
ELEVENLABS_API_KEY=... PYTHONPATH=avatar avatar/.venv/bin/python -m jarvis_avatar render \
  --provider elevenlabs \
  --voice <your_voice_id> \
  --text "At your service, sir." \
  --out avatar/out/jarvis_11labs.mp4
```

### 4. Interactive Rive Preview & Publishing `.riv` for Android
```bash
# Open live Rive preview window
PYTHONPATH=avatar avatar/.venv/bin/python -m jarvis_avatar preview

# Export signed jarvis.riv for Android (rive-android) / Web
rive login
rive avatar/rive --publish
```
