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
from .mocap import export_rml_animation, extract_landmarks_from_video, smooth_pose_sequence, solve_rig_angles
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


def _cmd_mocap(args: argparse.Namespace) -> int:
    landmarks = extract_landmarks_from_video(Path(args.video), sample_fps=args.fps)
    if not landmarks:
        print("Error: no human pose landmarks detected in video.", file=sys.stderr)
        return 1
    poses = smooth_pose_sequence([solve_rig_angles(lm) for lm in landmarks])
    rml = export_rml_animation(
        poses,
        name=args.name,
        anim_id=args.id,
        src_fps=float(args.fps),
        sample_step=args.sample_step,
        loop=not args.one_shot,
    )
    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(rml, encoding="utf-8")
    print(f"Exported {len(poses)} pose frames -> {out}")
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

    mc = sub.add_parser("mocap", help="Extract human pose motion from video into a Rive RML LinearAnimation")
    mc.add_argument("--video", required=True, help="Input reference video (.mp4/.mov/.webm)")
    mc.add_argument("--name", required=True, help="Animation name (e.g. gesture_wave_human)")
    mc.add_argument("--id", default="0:120", help="Rive RML animation id (default: 0:120)")
    mc.add_argument("--fps", type=int, default=24, help="Video sampling FPS (default: 24)")
    mc.add_argument("--sample-step", type=int, default=3, help="Emit 1 keyframe every N frames (default: 3)")
    mc.add_argument("--one-shot", action="store_true", help="Emit non-looping animation")
    mc.add_argument("--out", required=True, help="Output .rml snippet path")
    mc.set_defaults(func=_cmd_mocap)

    return p


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    return int(args.func(args))


if __name__ == "__main__":
    raise SystemExit(main())
