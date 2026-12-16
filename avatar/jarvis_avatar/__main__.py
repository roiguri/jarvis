"""CLI entrypoint for the Jarvis speaking avatar framework.

Examples:
    python -m jarvis_avatar render \
        --text "[wave] Good evening, sir. [explain] All systems are nominal." \
        --out out/demo.mp4

    python -m jarvis_avatar render --audio clip.wav --crop bust --aspect 1:1 --out out/clip.mp4
    python -m jarvis_avatar preview
"""

from __future__ import annotations

import argparse
from pathlib import Path
import subprocess
import sys
import tempfile

from .analyze import analyze_audio, save_timeline
from .live_server import serve_live_playground
from .renderer import ASPECT_SIZES, find_rive_cli, render_video
from .script_parser import parse_script
from .tts import VOICE_PRESETS, prepare_audio


AVATAR_ROOT = Path(__file__).resolve().parent.parent
DEFAULT_RIVE_DIR = AVATAR_ROOT / "rive"


def _cmd_render(args: argparse.Namespace) -> int:
    if not args.text and not args.audio:
        print("Error: provide --text or --audio", file=sys.stderr)
        return 2

    parsed = parse_script(args.text) if args.text else None
    clean_text = parsed.clean_text if parsed else None
    cues = parsed.cues if parsed else []

    with tempfile.TemporaryDirectory(prefix="jarvis_audio_") as tmp:
        wav_path = Path(tmp) / "speech.wav"
        prepare_audio(
            text=clean_text,
            audio_path=Path(args.audio) if args.audio else None,
            out_wav=wav_path,
            provider=args.provider,
            preset=args.preset,
            voice=args.voice,
            rate=args.rate,
            pitch=args.pitch,
            ref_audio=Path(args.ref_audio) if args.ref_audio else None,
            clone_url=args.clone_url,
        )

        frames = analyze_audio(
            wav_path,
            fps=args.fps,
            cues=cues,
            auto_gestures=not args.no_auto_gestures,
        )

        if args.timeline_out:
            save_timeline(frames, Path(args.timeline_out))

        caption = clean_text if args.captions and clean_text else None
        out_mp4 = Path(args.out)
        render_video(
            rive_dir=Path(args.rive_dir),
            audio_wav=wav_path,
            frames=frames,
            out_mp4=out_mp4,
            fps=args.fps,
            aspect=args.aspect,
            crop=args.crop,
            theme=args.theme,
            caption=caption,
            workers=args.workers,
        )
        print(f"Rendered {len(frames)} frames -> {out_mp4}")
    return 0


def _cmd_analyze(args: argparse.Namespace) -> int:
    frames = analyze_audio(Path(args.audio), fps=args.fps)
    out = save_timeline(frames, Path(args.out))
    print(f"Wrote {len(frames)} frames -> {out}")
    return 0


def _cmd_preview(args: argparse.Namespace) -> int:
    rive_bin = find_rive_cli()
    return subprocess.call([rive_bin, str(args.rive_dir)])


def _cmd_live(args: argparse.Namespace) -> int:
    parts_dir = Path(args.rive_dir) / "parts"
    demo_media = Path(args.audio) if args.audio else (AVATAR_ROOT / "out" / "jarvis_demo.mp4")
    server = serve_live_playground(
        parts_dir=parts_dir,
        demo_media=demo_media if demo_media.exists() else None,
        host=args.host,
        port=args.port,
    )
    url = f"http://{args.host}:{args.port}/"
    print(f"Jarvis Live Playground running at {url} (Ctrl+C to stop)")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
    return 0


def build_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(prog="jarvis_avatar", description="Jarvis Rive speaking avatar CLI")
    sub = p.add_subparsers(dest="command", required=True)

    r = sub.add_parser("render", help="Render a speaking Jarvis MP4 from text or audio")
    r.add_argument("--text", help="Script text (supports inline cues: [wave], [explain], [point], [none])")
    r.add_argument("--audio", help="Path to existing .wav/.mp3 audio file")
    r.add_argument("--out", required=True, help="Output MP4 path")
    r.add_argument("--provider", default="edge", choices=["edge", "elevenlabs", "clone"], help="TTS provider")
    r.add_argument("--preset", default="jarvis", choices=list(VOICE_PRESETS), help="Edge-TTS voice preset (default: jarvis)")
    r.add_argument("--voice", default=None, help="Override voice name or ElevenLabs voice ID")
    r.add_argument("--rate", default=None, help="Override Edge-TTS speech rate (e.g. -4%%, +5%%)")
    r.add_argument("--pitch", default=None, help="Override Edge-TTS pitch (e.g. -4Hz)")
    r.add_argument("--ref-audio", default=None, help="Reference voice clip (.wav/.mp3) for provider='clone'")
    r.add_argument("--clone-url", default=None, help="Local voice-clone HTTP endpoint URL")
    r.add_argument("--fps", type=int, default=24, help="Frames per second (default: 24)")
    r.add_argument("--aspect", default="9:16", choices=list(ASPECT_SIZES), help="Video aspect ratio")
    r.add_argument("--crop", default="full", choices=["full", "bust"], help="Full-body or bust crop")
    r.add_argument("--theme", default="dark", choices=["dark", "light"], help="Background theme")
    r.add_argument("--captions", action="store_true", help="Burn script text as bottom captions")
    r.add_argument("--no-auto-gestures", action="store_true", help="Disable automatic talking hands when no cues are present")
    r.add_argument("--timeline-out", help="Optional path to save analyzed timeline JSON")
    r.add_argument("--workers", type=int, default=None, help="Parallel Rive render workers")
    r.add_argument("--rive-dir", default=str(DEFAULT_RIVE_DIR), help="Path to Rive project directory")
    r.set_defaults(func=_cmd_render)

    a = sub.add_parser("analyze", help="Analyze an audio file into a timeline.json")
    a.add_argument("--audio", required=True, help="Input mono 16-bit WAV file")
    a.add_argument("--out", required=True, help="Output JSON path")
    a.add_argument("--fps", type=int, default=24)
    a.set_defaults(func=_cmd_analyze)

    pv = sub.add_parser("preview", help="Open the live interactive Rive preview window")
    pv.add_argument("--rive-dir", default=str(DEFAULT_RIVE_DIR))
    pv.set_defaults(func=_cmd_preview)

    lv = sub.add_parser("live", help="Launch standalone 60fps live mic/audio avatar playground in browser")
    lv.add_argument("--host", default="127.0.0.1")
    lv.add_argument("--port", type=int, default=8765)
    lv.add_argument("--audio", default=None, help="Optional demo .wav/.mp3/.mp4 for the Play Demo button")
    lv.add_argument("--rive-dir", default=str(DEFAULT_RIVE_DIR))
    lv.set_defaults(func=_cmd_live)

    return p


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    return int(args.func(args))


if __name__ == "__main__":
    raise SystemExit(main())
