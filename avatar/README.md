# Jarvis Avatar & Speaking Video Studio

Lightweight, zero-watermark, CPU-only speaking avatar framework built on 13 2× Retina cutout parts (`avatar/assets/parts/*.png`) + dynamic vector visor eyes and 2-band vowel mouth. Both the **60fps Live Studio** and the **MP4 Video Exporter** run on the exact same animation contract ([`contract.json`](./contract.json)), ready to port 1-to-1 to Jetpack Compose `Canvas` when Jarvis Live Mode is ready.

## Setup

```bash
cd avatar
python3 -m venv .venv
.venv/bin/pip install -r requirements.txt
```

## Usage

### 1. Live Studio (60fps Preview + One-Click MP4 Trial Export)
```bash
PYTHONPATH=avatar avatar/.venv/bin/python -m jarvis_avatar live --host 0.0.0.0 --port 8765
# Local: http://127.0.0.1:8765/
```
Type any text (plain English or with optional inline tags `[wave]`, `[point]`, `[happy]`, `[curious]`, `[focused]`), tap **Speak** to preview live at 60fps, or tap **Export MP4** to render and download an H.264/AAC video matching your selected crop (`Full`/`Bust`), aspect (`9:16`/`16:9`/`1:1`), theme (`Dark`/`Light`), and captions (`CC On`/`Off`).

### 2. CLI Video Export
```bash
PYTHONPATH=avatar avatar/.venv/bin/python -m jarvis_avatar render \
  --text "[wave][happy] Hey Roi, I'm Jarvis, [focused] Roi's personal assistant." \
  --theme dark --aspect 9:16 --crop full --captions \
  --out avatar/out/demo.mp4
```

### 3. Pronunciation Map & Pluggable Voices
- Edit [`avatar/pronunciation.json`](./pronunciation.json) to customize how names/words are pronounced by TTS without changing on-screen captions (e.g. `{"Roi": "Rowey"}`).
- Default voice: `--preset jarvis` (`en-GB-RyanNeural`, measured British cadence).
- Swap in ElevenLabs or a local voice clone anytime:
  ```bash
  ELEVENLABS_API_KEY=... PYTHONPATH=avatar avatar/.venv/bin/python -m jarvis_avatar render \
    --provider elevenlabs --voice <voice_id> --text "At your service, Roi." --out avatar/out/11labs.mp4
  ```
