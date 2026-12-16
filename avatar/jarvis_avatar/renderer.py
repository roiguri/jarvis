"""Headless Rive frame renderer + compositor + ffmpeg MP4 muxer."""

from __future__ import annotations

from concurrent.futures import ThreadPoolExecutor, as_completed
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import textwrap

import imageio_ffmpeg
import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageFont

from .analyze import TimelineFrame


ASPECT_SIZES: dict[str, tuple[int, int]] = {
    "native": (512, 680),
    "9:16": (720, 1280),
    "16:9": (1280, 720),
    "1:1": (720, 720),
}

THEME_COLORS: dict[str, tuple[int, int, int]] = {
    "dark": (18, 22, 28),      # #12161c
    "light": (248, 244, 238),  # #f8f4ee
}


def find_rive_cli() -> str:
    """Locate the Rive CLI binary (`rive` on PATH or `~/.rive/bin/rive`)."""
    on_path = shutil.which("rive")
    if on_path:
        return on_path
    home_bin = Path.home() / ".rive" / "bin" / "rive"
    if home_bin.exists():
        return str(home_bin)
    raise FileNotFoundError(
        "Rive CLI not found. Install it from https://rive.app/cli "
        "(curl -fsSL https://releases.rive.app/cli/install.sh | sh)."
    )


def _build_frame_commands(
    frames: list[TimelineFrame],
    idx: int,
    fps: int,
    out_png: Path,
) -> str:
    """Build deterministic `rive --commands` script for frame `idx`.

    Each worker takes exactly 1 screenshot at the end so EGL headless rendering
    is 100% artifact-free, while replaying recent mode/gesture transitions and
    active blinks so cross-fades and blink curves remain completely smooth.
    """
    cur = frames[idx]
    step_ms = 1000.0 / float(fps)
    cmds: list[str] = []

    # Check if a gesture or mode transition occurred within the last 360ms
    lookback = max(1, int(round(0.36 * fps)))
    start_idx = max(0, idx - lookback)
    prev = frames[start_idx]

    # Set baseline state at start_idx and advance to exact timeline clock (no modulo wrap!)
    cmds.append(f"data mode={prev.mode}")
    cmds.append(f"data gesture={prev.gesture}")
    cmds.append(f"data energy={cur.energy}")
    cmds.append(f"data headTilt={cur.head_tilt}")

    # Exact phase-locked advance so all looping animations (idle/wave/explain/point) stay seamless
    base_ms = max(16, int(round(start_idx * step_ms)))
    if base_ms > 0:
        cmds.append(f"advance {base_ms}ms")

    # Step through any mode/gesture/blink events inside the lookback window
    last_mode = prev.mode
    last_gesture = prev.gesture
    acc_ms = 0.0
    for j in range(start_idx + 1, idx + 1):
        fj = frames[j]
        acc_ms += step_ms
        changed = (
            fj.mode != last_mode
            or fj.gesture != last_gesture
            or fj.blink
            or j == idx
        )
        if changed:
            if acc_ms >= 1.0:
                cmds.append(f"advance {acc_ms:.1f}ms")
                acc_ms = 0.0
            if fj.mode != last_mode:
                cmds.append(f"data mode={fj.mode}")
                last_mode = fj.mode
            if fj.gesture != last_gesture:
                cmds.append(f"data gesture={fj.gesture}")
                last_gesture = fj.gesture
            if fj.blink:
                cmds.append("data blink=fire")
            if j == idx:
                cmds.append(f"data energy={fj.energy}")
                cmds.append(f"data headTilt={fj.head_tilt}")
                cmds.append("advance 1ms")

    cmds.append(f"screenshot {out_png}")
    cmds.append("quit")
    return "\n".join(cmds) + "\n"


def _render_single_frame(
    rive_bin: str,
    rive_dir: Path,
    frames: list[TimelineFrame],
    idx: int,
    fps: int,
    out_png: Path,
) -> Path:
    script = _build_frame_commands(frames, idx, fps, out_png)
    proc = subprocess.run(
        [rive_bin, str(rive_dir), "--commands"],
        input=script,
        text=True,
        capture_output=True,
        check=False,
    )
    if proc.returncode != 0 or not out_png.exists():
        raise RuntimeError(
            f"Rive render failed on frame {idx} (rc={proc.returncode}):\n"
            f"{proc.stderr}\n{proc.stdout}"
        )
    return out_png


def _chunk_captions(text: str, total_duration_s: float) -> list[tuple[float, float, str]]:
    """Split script text into synced short phrases (balanced lines, no orphan words)."""
    # Split on sentence boundaries first, then split long sentences at natural pauses/midpoints
    raw_sentences = [s.strip() for s in re.split(r"(?<=[.!?])\s+", text.strip()) if s.strip()]
    phrases: list[str] = []
    for sent in raw_sentences:
        if len(sent) <= 28:
            phrases.append(sent)
            continue
        # Split long sentence cleanly into balanced 2-chunk phrases (preferring 'and '/'but '/comma)
        words = sent.split()
        best_split = len(words) // 2
        for i, w in enumerate(words):
            if 2 <= i <= len(words) - 2 and (w.lower() in ("and", "but", "so", "while") or words[i - 1].endswith(",")):
                best_split = i
                break
        p1 = " ".join(words[:best_split]).strip()
        p2 = " ".join(words[best_split:]).strip()
        if p1:
            phrases.append(p1)
        if p2:
            phrases.append(p2)

    if not phrases:
        return []

    total_chars = max(1, sum(len(p) for p in phrases))
    # Reserve last 0.35s tail for clean fade-out
    speech_dur = max(0.5, total_duration_s - 0.35)
    schedule: list[tuple[float, float, str]] = []
    cursor = 0.0
    for p in phrases:
        dur = speech_dur * (len(p) / total_chars)
        schedule.append((cursor, cursor + dur, p))
        cursor += dur
    return schedule


def _active_caption(schedule: list[tuple[float, float, str]], t_s: float) -> str | None:
    for start, end, text in schedule:
        if start <= t_s <= end:
            return text
    return None


def _make_backdrop(size: tuple[int, int], theme: str) -> Image.Image:
    """Create a subtle studio radial-gradient backdrop."""
    out_w, out_h = size
    bg = np.array(THEME_COLORS.get(theme, THEME_COLORS["dark"]), dtype=np.float32)
    yy, xx = np.mgrid[0:out_h, 0:out_w]
    cx, cy = out_w * 0.5, out_h * 0.44
    rx, ry = out_w * 0.65, out_h * 0.45
    r2 = ((xx - cx) / rx) ** 2 + ((yy - cy) / ry) ** 2
    glow = np.exp(-r2 * 1.6)[:, :, None]
    if theme == "dark":
        # Soft slate-blue studio lift behind Jarvis
        tint = np.array([20.0, 28.0, 38.0], dtype=np.float32)
        arr = np.clip(bg + tint * glow, 0, 255).astype(np.uint8)
    else:
        tint = np.array([-8.0, -6.0, -4.0], dtype=np.float32)
        arr = np.clip(bg + tint * (1.0 - glow), 0, 255).astype(np.uint8)
    return Image.fromarray(arr, "RGB")


def _extract_avatar_rgba(raw_png: Path) -> Image.Image:
    """Key out the flat #12161c Rive artboard background cleanly (including arm/waist gaps)."""
    arr = np.array(Image.open(raw_png).convert("RGBA"))
    rgb = arr[:, :, :3].astype(np.int16)
    diff = np.abs(rgb[:, :, 0] - 18) + np.abs(rgb[:, :, 1] - 22) + np.abs(rgb[:, :, 2] - 28)
    # Exact Rive artboard fill is (18, 22, 28); Jarvis's dark visor is (22, 21, 18) and joints are (30, 34, 41)
    bg = diff <= 3
    arr[bg, 3] = 0
    return Image.fromarray(arr, "RGBA")


def _composite_frame(
    raw_png: Path,
    *,
    backdrop: Image.Image,
    size: tuple[int, int],
    crop: str,
    theme: str,
    caption: str | None = None,
) -> bytes:
    """Crop, ground with contact shadow, fit onto studio backdrop, draw synced caption."""
    im = _extract_avatar_rgba(raw_png)

    if crop == "bust":
        im = im.crop((40, 36, 472, 468))
    else:
        # Tight vertical trim on artboard padding so Jarvis fills the frame generously
        im = im.crop((16, 44, 496, 652))

    out_w, out_h = size
    canvas = backdrop.copy()

    # Generous framing (~72% of frame height for full body) with balanced caption zone
    bottom_pad = int(out_h * 0.16) if caption is not None else int(out_h * 0.06)
    top_pad = int(out_h * 0.05)
    avail_h = max(64, out_h - top_pad - bottom_pad)
    avail_w = int(out_w * 0.96)

    scale = min(avail_w / im.width, avail_h / im.height)
    new_w = max(1, int(round(im.width * scale)))
    new_h = max(1, int(round(im.height * scale)))
    resized = im.resize((new_w, new_h), Image.Resampling.LANCZOS)

    paste_x = (out_w - new_w) // 2
    paste_y = top_pad + (avail_h - new_h) // 2

    # Soft elliptical ground contact shadow right under Jarvis's boots (full-body mode)
    if crop == "full":
        shadow = Image.new("RGBA", (out_w, out_h), (0, 0, 0, 0))
        sd = ImageDraw.Draw(shadow)
        foot_y = paste_y + int(new_h * 0.965)
        sw = int(new_w * 0.44)
        sh = max(10, int(new_h * 0.032))
        s_color = (4, 6, 9, 175) if theme == "dark" else (30, 26, 22, 65)
        sd.ellipse(
            [out_w // 2 - sw // 2, foot_y - sh // 2, out_w // 2 + sw // 2, foot_y + sh // 2],
            fill=s_color,
        )
        shadow = shadow.filter(ImageFilter.GaussianBlur(radius=max(6, sh // 2)))
        canvas.paste(shadow, (0, 0), shadow)

    canvas.paste(resized, (paste_x, paste_y), resized)

    if caption:
        draw = ImageDraw.Draw(canvas)
        font_size = max(26, int(out_w * 0.048))
        try:
            font = ImageFont.truetype(
                "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf", font_size
            )
        except OSError:
            font = ImageFont.load_default()
        # Balanced 2-line wrap (no 1-word orphans!)
        words = caption.split()
        if len(caption) > 22 and len(words) >= 4:
            mid = len(words) // 2
            wrapped = " ".join(words[:mid]) + "\n" + " ".join(words[mid:])
        else:
            wrapped = caption
        bbox = draw.multiline_textbbox((0, 0), wrapped, font=font, align="center", spacing=8)
        tw = bbox[2] - bbox[0]
        th = bbox[3] - bbox[1]
        tx = (out_w - tw) // 2
        ty = out_h - bottom_pad + max(10, (bottom_pad - th) // 2 - 12)
        text_color = (245, 238, 224) if theme == "dark" else (24, 26, 31)
        # Subtle drop shadow for crisp readability
        if theme == "dark":
            draw.multiline_text((tx + 2, ty + 2), wrapped, fill=(6, 8, 12), font=font, align="center", spacing=8)
        draw.multiline_text((tx, ty), wrapped, fill=text_color, font=font, align="center", spacing=8)

    return canvas.tobytes()


def render_video(
    *,
    rive_dir: Path,
    audio_wav: Path,
    frames: list[TimelineFrame],
    out_mp4: Path,
    fps: int = 24,
    aspect: str = "9:16",
    crop: str = "full",
    theme: str = "dark",
    caption: str | None = None,
    workers: int | None = None,
) -> Path:
    """Render all frames with Rive CLI in parallel and mux into an H.264 MP4."""
    if aspect not in ASPECT_SIZES:
        raise ValueError(f"Unknown aspect {aspect!r}. Choose from {list(ASPECT_SIZES)}")
    if crop not in ("full", "bust"):
        raise ValueError(f"Unknown crop {crop!r}. Choose 'full' or 'bust'")

    rive_bin = find_rive_cli()
    ffmpeg = imageio_ffmpeg.get_ffmpeg_exe()
    size = ASPECT_SIZES[aspect]
    out_w, out_h = size
    out_mp4.parent.mkdir(parents=True, exist_ok=True)
    n_workers = workers or min(6, max(2, (os.cpu_count() or 4)))

    with tempfile.TemporaryDirectory(prefix="jarvis_frames_") as tmp:
        tmp_dir = Path(tmp)
        frame_paths = [tmp_dir / f"f_{i:05d}.png" for i in range(len(frames))]

        # 1. Parallel native Rive frame rendering
        with ThreadPoolExecutor(max_workers=n_workers) as pool:
            futs = [
                pool.submit(
                    _render_single_frame,
                    rive_bin,
                    rive_dir,
                    frames,
                    i,
                    fps,
                    frame_paths[i],
                )
                for i in range(len(frames))
            ]
            for fut in as_completed(futs):
                fut.result()

        # 2. Stream composited RGB frames directly into ffmpeg + mux audio
        ff_cmd = [
            ffmpeg,
            "-y",
            "-loglevel",
            "error",
            "-f",
            "rawvideo",
            "-vcodec",
            "rawvideo",
            "-pix_fmt",
            "rgb24",
            "-s",
            f"{out_w}x{out_h}",
            "-r",
            str(fps),
            "-i",
            "-",
            "-i",
            str(audio_wav),
            "-c:v",
            "libx264",
            "-pix_fmt",
            "yuv420p",
            "-preset",
            "fast",
            "-crf",
            "20",
            "-c:a",
            "aac",
            "-b:a",
            "192k",
            "-af",
            "apad",
            "-movflags",
            "+faststart",
            "-shortest",
            str(out_mp4),
        ]
        proc = subprocess.Popen(ff_cmd, stdin=subprocess.PIPE, stderr=subprocess.PIPE)
        assert proc.stdin is not None
        backdrop = _make_backdrop(size, theme)
        total_dur = frames[-1].time_s if frames else 0.0
        cap_schedule = _chunk_captions(caption, total_dur) if caption else []
        try:
            for f, p in zip(frames, frame_paths):
                active_cap = _active_caption(cap_schedule, f.time_s) if cap_schedule else None
                rgb_bytes = _composite_frame(
                    p,
                    backdrop=backdrop,
                    size=size,
                    crop=crop,
                    theme=theme,
                    caption=active_cap,
                )
                try:
                    proc.stdin.write(rgb_bytes)
                except BrokenPipeError:
                    break
        finally:
            try:
                proc.stdin.close()
            except BrokenPipeError:
                pass
        stderr = proc.stderr.read().decode("utf-8", errors="replace") if proc.stderr else ""
        rc = proc.wait()
        if rc != 0:
            raise RuntimeError(f"ffmpeg mux failed (rc={rc}): {stderr}")

    return out_mp4
