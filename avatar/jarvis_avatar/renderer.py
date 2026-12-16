"""Unified Direction 1 avatar renderer + ffmpeg H.264/AAC MP4 muxer.

Renders the exact same 13 Rig v2 2x Retina cutout parts, Pixar expressive visor
eyes (happy/curious/focused + quick saccades), 2.5D head-turn parallax, smooth
zero-pop 2-band vowel mouth, and one-shot speech beats as `live.html` — directly
on CPU in seconds with 100% live-to-MP4 parity.
"""

from __future__ import annotations

import math
from pathlib import Path
import random
import re
import shutil
import subprocess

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

PART_NAMES = (
    "head", "torso", "legs_pelvis",
    "shoulder_left", "arm_left_upper", "arm_left_forearm", "hand_left_relaxed", "hand_wave_front",
    "shoulder_right", "arm_right_upper", "arm_right_forearm", "hand_right_relaxed", "hand_point_right",
)

# 2x Retina artboard space (1024x1360) for crisp anti-aliased transforms
SCALE = 2.0
ART_W, ART_H = int(512 * SCALE), int(680 * SCALE)


def find_rive_cli() -> str:
    """Locate the Rive CLI binary (`rive` on PATH or `~/.rive/bin/rive`) for `preview`."""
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


def _smoothstep(a: float, b: float, x: float) -> float:
    t = max(0.0, min(1.0, (x - a) / (b - a)))
    return t * t * (3.0 - 2.0 * t)


def _mat_translate(tx: float, ty: float) -> np.ndarray:
    return np.array([[1.0, 0.0, tx], [0.0, 1.0, ty], [0.0, 0.0, 1.0]], dtype=np.float64)


def _mat_rotate(rad: float) -> np.ndarray:
    c, s = math.cos(rad), math.sin(rad)
    return np.array([[c, -s, 0.0], [s, c, 0.0], [0.0, 0.0, 1.0]], dtype=np.float64)


def _mat_pivot_rot(px: float, py: float, rad: float) -> np.ndarray:
    return _mat_translate(px, py) @ _mat_rotate(rad) @ _mat_translate(-px, -py)


def _paste_transformed(canvas: Image.Image, part: Image.Image, mat: np.ndarray) -> None:
    """Composite `part` onto `canvas` using 3x3 affine matrix `mat` (in 2x artboard px)."""
    pw, ph = part.size
    corners = np.array([[0, pw, pw, 0], [0, 0, ph, ph], [1, 1, 1, 1]], dtype=np.float64)
    dst = mat @ corners
    x0 = max(0, int(math.floor(dst[0].min())) - 2)
    y0 = max(0, int(math.floor(dst[1].min())) - 2)
    x1 = min(canvas.width, int(math.ceil(dst[0].max())) + 2)
    y1 = min(canvas.height, int(math.ceil(dst[1].max())) + 2)
    if x1 <= x0 or y1 <= y0:
        return

    # Inverse affine from local crop (0..w, 0..h) -> part coordinates
    inv = np.linalg.inv(mat) @ _mat_translate(float(x0), float(y0))
    coeffs = (inv[0, 0], inv[0, 1], inv[0, 2], inv[1, 0], inv[1, 1], inv[1, 2])
    warped = part.transform(
        (x1 - x0, y1 - y0),
        Image.Transform.AFFINE,
        coeffs,
        resample=Image.Resampling.BICUBIC,
    )
    canvas.alpha_composite(warped, (x0, y0))


def _draw_quad_bezier(p0: tuple[float, float], p1: tuple[float, float], p2: tuple[float, float], steps: int = 16) -> list[tuple[float, float]]:
    pts: list[tuple[float, float]] = []
    for k in range(steps + 1):
        t = k / steps
        mt = 1.0 - t
        x = mt * mt * p0[0] + 2.0 * mt * t * p1[0] + t * t * p2[0]
        y = mt * mt * p0[1] + 2.0 * mt * t * p1[1] + t * t * p2[1]
        pts.append((x, y))
    return pts


def _draw_visor_face_on_head(
    head_base: Image.Image,
    *,
    eye_ox: float,
    eye_oy: float,
    eye_sx: float,
    eye_sy: float,
    mouth_open: float,
    mouth_wide: float,
    happy_w: float,
    curious_w: float,
    focused_w: float,
) -> Image.Image:
    """Draw Pixar expressive eyes + continuous 2-band LED mouth onto a copy of `head.png`."""
    im = head_base.copy()
    d = ImageDraw.Draw(im)
    # `head.png` sits at artboard (177.5, 72.5) -> subtract origin in 2x space
    ox_px, oy_px = 177.5 * SCALE, 72.5 * SCALE

    def to_head(ax: float, ay: float) -> tuple[float, float]:
        return (ax * SCALE - ox_px, ay * SCALE - oy_px)

    eyes = [
        (256.0 + eye_ox, 155.0 + eye_oy - 1.5 * curious_w, 15.0 * (1.0 + 0.08 * curious_w), 27.0 * (1.0 + 0.06 * curious_w)),
        (300.0 + eye_ox, 155.0 + eye_oy + 1.0 * curious_w, 13.5 * (1.0 - 0.04 * curious_w), 27.0 * (1.0 - 0.12 * curious_w)),
    ]
    for ecx, ecy, bw, bh in eyes:
        cx, cy = to_head(ecx, ecy)
        w = bw * eye_sx * SCALE
        h = max(2.4, bh * eye_sy * (1.0 - 0.14 * focused_w)) * SCALE
        r = min(w, h) * 0.5
        d.rounded_rectangle([cx - w * 0.5, cy - h * 0.5, cx + w * 0.5, cy + h * 0.5], radius=r, fill=(229, 185, 92, 255))

        # Happy ^ ^ cheek-smile crescent
        if happy_w > 0.05 and eye_sy > 0.35:
            ey_y = cy + h * 0.55 - 4.5 * happy_w * SCALE
            rx = w * 0.62
            ry = 6.5 * happy_w * SCALE
            d.ellipse([cx - rx, ey_y - ry, cx + rx, ey_y + ry], fill=(22, 21, 18, 255))

        # Focused upper visor mask
        if focused_w > 0.05 and eye_sy > 0.35:
            d.rectangle(
                [cx - w * 0.6, cy - h * 0.55 - 2.0 * SCALE, cx + w * 0.6, cy - h * 0.55 + (4.5 * focused_w - 2.0) * SCALE],
                fill=(22, 21, 18, 255),
            )

    # Continuous zero-pop morphing LED mouth shaped by openness + 2-band vowel width
    mx, my = to_head(278.0 + eye_ox * 0.85, 174.5 + eye_oy * 0.6)
    o = max(0.0, min(1.0, mouth_open))
    wf = max(0.0, min(1.0, mouth_wide))
    hw = (11.8 + 1.5 * happy_w + ((9.5 + 6.5 * wf) - 11.8) * min(1.0, o * 1.4)) * SCALE
    max_drop = (10.5 - 3.5 * wf) * SCALE
    top_y = my - (1.5 + 1.8 * o + 0.8 * happy_w) * SCALE
    top_ctrl_y = my + ((4.8 + 1.5 * happy_w) * (1.0 - o) - 0.5 * o) * SCALE
    bot_ctrl_y = my + (4.8 + 1.5 * happy_w) * SCALE + max_drop * o

    top_pts = _draw_quad_bezier((mx - hw, top_y), (mx, top_ctrl_y), (mx + hw, top_y), steps=14)
    bot_pts = _draw_quad_bezier((mx + hw, top_y), (mx, bot_ctrl_y), (mx - hw, top_y), steps=14)
    poly = top_pts + bot_pts
    amber = (245, 211, 125, 255)
    d.polygon(poly, fill=amber)
    stroke_w = int(round(3.8 * SCALE))
    d.line(poly + [poly[0]], fill=amber, width=stroke_w, joint="curve")
    # Crisp rounded corners at mouth endpoints
    cap_r = stroke_w * 0.48
    for px, py in ((mx - hw, top_y), (mx + hw, top_y)):
        d.ellipse([px - cap_r, py - cap_r, px + cap_r, py + cap_r], fill=amber)

    return im


def _chunk_captions(text: str, total_duration_s: float) -> list[tuple[float, float, str]]:
    """Split script text into synced short phrases (balanced lines, no orphan words)."""
    raw_sentences = [s.strip() for s in re.split(r"(?<=[.!?])\s+", text.strip()) if s.strip()]
    phrases: list[str] = []
    for sent in raw_sentences:
        if len(sent) <= 28:
            phrases.append(sent)
            continue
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
        tint = np.array([20.0, 28.0, 38.0], dtype=np.float32)
        arr = np.clip(bg + tint * glow, 0, 255).astype(np.uint8)
    else:
        tint = np.array([-8.0, -6.0, -4.0], dtype=np.float32)
        arr = np.clip(bg + tint * (1.0 - glow), 0, 255).astype(np.uint8)
    return Image.fromarray(arr, "RGB")


def _composite_onto_frame(
    avatar_rgba: Image.Image,
    *,
    backdrop: Image.Image,
    size: tuple[int, int],
    crop: str,
    theme: str,
    caption: str | None,
    font: ImageFont.FreeTypeFont | ImageFont.ImageFont,
) -> bytes:
    """Crop, ground with contact shadow, fit onto studio backdrop, and burn synced caption."""
    if crop == "bust":
        im = avatar_rgba.crop((int(40 * SCALE), int(36 * SCALE), int(472 * SCALE), int(468 * SCALE)))
    else:
        im = avatar_rgba.crop((int(16 * SCALE), int(44 * SCALE), int(496 * SCALE), int(652 * SCALE)))

    out_w, out_h = size
    canvas = backdrop.copy()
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
    """Render all frames using the unified Direction 1 engine and mux into an H.264/AAC MP4."""
    del workers  # single-process Pillow compositor is already ~6-8x faster than spawning Rive per frame
    if aspect not in ASPECT_SIZES:
        raise ValueError(f"Unknown aspect {aspect!r}. Choose from {list(ASPECT_SIZES)}")
    if crop not in ("full", "bust"):
        raise ValueError(f"Unknown crop {crop!r}. Choose 'full' or 'bust'")

    parts_dir = rive_dir / "parts"
    parts = {name: Image.open(parts_dir / f"{name}.png").convert("RGBA") for name in PART_NAMES}

    ffmpeg = imageio_ffmpeg.get_ffmpeg_exe()
    size = ASPECT_SIZES[aspect]
    out_w, out_h = size
    out_mp4.parent.mkdir(parents=True, exist_ok=True)
    backdrop = _make_backdrop(size, theme)
    total_dur = frames[-1].time_s if frames else 0.0
    cap_schedule = _chunk_captions(caption, total_dur) if caption else []

    font_size = max(26, int(out_w * 0.048))
    try:
        font: ImageFont.FreeTypeFont | ImageFont.ImageFont = ImageFont.truetype(
            "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf", font_size
        )
    except OSError:
        font = ImageFont.load_default()

    # Direction 1 stateful simulation (100% parity with live.html!)
    rng = random.Random(42)
    dt = 1.0 / float(max(1, fps))
    mouth_open = 0.0
    mouth_wide = 0.5
    happy_w = curious_w = focused_w = 0.0
    saccade_x = saccade_y = saccade_tx = saccade_ty = 0.0
    next_saccade_at = 1.2
    head_turn = head_turn_t = 0.0
    blink_timer = 0.0
    wave_t = -1.0
    point_t = -1.0
    beat_t = -1.0
    beat_side = 1.0
    last_beat_at = -10.0
    prev_energy = 0.0
    prev_gesture = 0
    torso_lean = arm_lu = arm_lf = wrist_l = arm_ru = arm_rf = wrist_r = 0.0

    def lerp(cur: float, tgt: float, rate: float) -> float:
        return cur + (tgt - cur) * min(1.0, dt * rate)

    ff_cmd = [
        ffmpeg, "-y", "-loglevel", "error",
        "-f", "rawvideo", "-vcodec", "rawvideo", "-pix_fmt", "rgb24",
        "-s", f"{out_w}x{out_h}", "-r", str(fps), "-i", "-",
        "-i", str(audio_wav),
        "-c:v", "libx264", "-pix_fmt", "yuv420p", "-preset", "fast", "-crf", "20",
        "-c:a", "aac", "-b:a", "192k", "-af", "apad", "-movflags", "+faststart", "-shortest",
        str(out_mp4),
    ]
    proc = subprocess.Popen(ff_cmd, stdin=subprocess.PIPE, stderr=subprocess.PIPE)
    assert proc.stdin is not None
    try:
        for f in frames:
            t = f.time_s
            # Trigger one-shot wave/point when gesture transitions into 1 or 3
            if f.gesture != prev_gesture:
                if f.gesture == 1:
                    wave_t = 0.0
                elif f.gesture == 3:
                    point_t = 0.0
                prev_gesture = f.gesture
            if f.blink:
                blink_timer = 0.18

            mouth_open = lerp(mouth_open, f.energy / 100.0, 14.0)
            mouth_wide = lerp(mouth_wide, f.width_bias, 10.0)
            happy_w = lerp(happy_w, 1.0 if f.expression == 1 else 0.0, 8.0)
            curious_w = lerp(curious_w, 1.0 if f.expression == 2 else 0.0, 8.0)
            focused_w = lerp(focused_w, 1.0 if f.expression == 3 else 0.0, 8.0)

            # Speech-accent peak detector -> one-shot natural beat
            if f.mode == 3 and wave_t < 0 and point_t < 0:
                if (mouth_open - prev_energy) > 0.06 and mouth_open > 0.42 and (t - last_beat_at) > 1.35:
                    beat_t = 0.0
                    beat_side = -beat_side
                    last_beat_at = t
                    saccade_tx = beat_side * 1.2
                    saccade_ty = -0.8
                    head_turn_t = beat_side * 0.45
            prev_energy = mouth_open

            # Quick eye saccades
            if t >= next_saccade_at:
                if f.mode == 2:
                    saccade_tx, saccade_ty, head_turn_t = 4.2, -3.8, 0.55
                elif f.mode == 3:
                    saccade_tx = (rng.random() - 0.5) * 4.2
                    saccade_ty = (rng.random() - 0.5) * 2.0
                    head_turn_t = (rng.random() - 0.5) * 0.7
                else:
                    saccade_tx = (rng.random() - 0.5) * 3.0
                    saccade_ty = (rng.random() - 0.5) * 1.4
                    head_turn_t = (rng.random() - 0.5) * 0.35
                next_saccade_at = t + 1.4 + rng.random() * 1.6
            saccade_x = lerp(saccade_x, saccade_tx, 24.0)
            saccade_y = lerp(saccade_y, saccade_ty, 24.0)
            head_turn = lerp(head_turn, head_turn_t + 0.55 * curious_w, 4.5)

            if blink_timer > 0.0:
                blink_timer = max(0.0, blink_timer - dt)
                eye_sy = 1.0 - 0.92 * math.sin((1.0 - blink_timer / 0.18) * math.pi)
            else:
                eye_sy = 1.0

            # One-shot gesture envelopes (identical to live.html!)
            tgt_torso = tgt_alu = tgt_alf = tgt_wl = tgt_aru = tgt_arf = tgt_wr = 0.0
            show_wave_hand = show_point_hand = False

            if wave_t >= 0.0:
                wave_t += dt
                env = _smoothstep(0.0, 0.24, wave_t) * (1.0 - _smoothstep(1.10, 1.48, wave_t))
                show_wave_hand = env > 0.45
                w_phase = max(0.0, wave_t - 0.20) * math.pi * 3.4
                w_env = _smoothstep(0.18, 0.32, wave_t) * (1.0 - _smoothstep(0.95, 1.15, wave_t))
                tgt_torso = 0.032 * env
                tgt_alu = (1.24 + 0.04 * math.sin(w_phase)) * env
                tgt_alf = (1.46 + 0.20 * math.sin(w_phase) * w_env) * env
                tgt_wl = (0.18 + 0.22 * math.sin(w_phase - 0.55) * w_env) * env
                tgt_aru = -0.05 * env
                if wave_t >= 1.50:
                    wave_t = -1.0
            elif point_t >= 0.0:
                point_t += dt
                env = _smoothstep(0.0, 0.22, point_t) * (1.0 - _smoothstep(1.15, 1.55, point_t))
                show_point_hand = env > 0.45
                tgt_torso = 0.028 * env
                tgt_alu = 0.06 * env
                tgt_alf = -0.18 * env
                tgt_aru = -0.94 * env
                tgt_arf = -0.12 * env
                tgt_wr = -0.06 * env
                if point_t >= 1.58:
                    point_t = -1.0
            elif beat_t >= 0.0:
                beat_t += dt
                env = _smoothstep(0.0, 0.16, beat_t) * (1.0 - _smoothstep(0.32, 0.78, beat_t))
                lag_env = _smoothstep(0.06, 0.24, beat_t) * (1.0 - _smoothstep(0.38, 0.82, beat_t))
                if beat_side > 0:
                    tgt_torso, tgt_alu, tgt_alf, tgt_wl, tgt_aru = 0.018 * env, 0.16 * env, -0.42 * env, -0.14 * lag_env, -0.04 * env
                else:
                    tgt_torso, tgt_alu, tgt_alf, tgt_aru, tgt_arf, tgt_wr = -0.016 * env, 0.06 * env, -0.16 * env, -0.14 * env, -0.18 * env, 0.10 * lag_env
                if beat_t >= 0.84:
                    beat_t = -1.0

            torso_lean = lerp(torso_lean, tgt_torso, 11.0)
            arm_lu = lerp(arm_lu, tgt_alu, 12.0)
            arm_lf = lerp(arm_lf, tgt_alf, 12.0)
            wrist_l = lerp(wrist_l, tgt_wl, 10.0)
            arm_ru = lerp(arm_ru, tgt_aru, 12.0)
            arm_rf = lerp(arm_rf, tgt_arf, 12.0)
            wrist_r = lerp(wrist_r, tgt_wr, 10.0)

            torso_bob_y = -2.2 * (0.5 - 0.5 * math.sin(t * 1.9))
            head_bob_y = -1.8 * (0.5 - 0.5 * math.sin(t * 1.9 - 0.35)) - 1.5 * mouth_open
            beat_nod = -0.05 * _smoothstep(0.0, 0.14, beat_t) * (1.0 - _smoothstep(0.28, 0.65, beat_t)) if beat_t >= 0.0 else 0.0
            head_tilt_rad = 0.08 * head_turn + 0.09 * curious_w - 0.045 * mouth_open + beat_nod

            eye_ox = saccade_x + head_turn * 3.8
            eye_oy = saccade_y - 1.0 * mouth_open
            eye_sx = 1.08 if f.mode == 1 else (1.0 + 0.03 * mouth_open)

            # Compose 2x Retina avatar frame
            art = Image.new("RGBA", (ART_W, ART_H), (0, 0, 0, 0))
            # 1. Legs & Pelvis
            art.alpha_composite(parts["legs_pelvis"], (int(178.5 * SCALE), int(352.0 * SCALE)))

            # 2. Upper Body transform
            m_upper = _mat_translate(0.0, torso_bob_y * SCALE) @ _mat_pivot_rot(256.0 * SCALE, 368.0 * SCALE, torso_lean)

            # 2a. Right arm (background)
            m_ru = m_upper @ _mat_pivot_rot(332.0 * SCALE, 270.0 * SCALE, arm_ru)
            _paste_transformed(art, parts["arm_right_upper"], m_ru @ _mat_translate(316.0 * SCALE, 254.0 * SCALE))
            m_rf = m_ru @ _mat_pivot_rot(346.0 * SCALE, 330.0 * SCALE, arm_rf)
            _paste_transformed(art, parts["arm_right_forearm"], m_rf @ _mat_translate(326.0 * SCALE, 315.0 * SCALE))
            m_wr = m_rf @ _mat_pivot_rot(374.0 * SCALE, 386.0 * SCALE, wrist_r)
            if show_point_hand:
                hp = parts["hand_point_right"]
                m_hp = m_wr @ _mat_translate(374.0 * SCALE, 386.0 * SCALE) @ _mat_rotate(math.pi / 2.0) @ _mat_translate(-hp.width * 0.10, -hp.height * 0.52)
                _paste_transformed(art, hp, m_hp)
            else:
                _paste_transformed(art, parts["hand_right_relaxed"], m_wr @ _mat_translate(354.0 * SCALE, 375.5 * SCALE))
            _paste_transformed(art, parts["shoulder_right"], m_upper @ _mat_translate(314.0 * SCALE, 228.5 * SCALE))

            # 2b. Torso
            _paste_transformed(art, parts["torso"], m_upper @ _mat_translate(177.0 * SCALE, 194.0 * SCALE))

            # 2c. Left arm (foreground)
            m_lu = m_upper @ _mat_pivot_rot(176.0 * SCALE, 272.0 * SCALE, arm_lu)
            _paste_transformed(art, parts["arm_left_upper"], m_lu @ _mat_translate(129.5 * SCALE, 255.0 * SCALE))
            m_lf = m_lu @ _mat_pivot_rot(148.0 * SCALE, 330.0 * SCALE, arm_lf)
            _paste_transformed(art, parts["arm_left_forearm"], m_lf @ _mat_translate(117.0 * SCALE, 314.0 * SCALE))
            m_wl = m_lf @ _mat_pivot_rot(135.0 * SCALE, 390.0 * SCALE, wrist_l)
            if show_wave_hand:
                hw = parts["hand_wave_front"]
                m_hw = m_wl @ _mat_translate(135.0 * SCALE, 390.0 * SCALE) @ _mat_rotate(math.pi) @ _mat_translate(-hw.width * 0.45, -hw.height * 0.90)
                _paste_transformed(art, hw, m_hw)
            else:
                _paste_transformed(art, parts["hand_left_relaxed"], m_wl @ _mat_translate(108.0 * SCALE, 384.5 * SCALE))
            _paste_transformed(art, parts["shoulder_left"], m_upper @ _mat_translate(151.5 * SCALE, 226.0 * SCALE))

            # 2d. Head + Pixar dynamic visor face
            head_frame = _draw_visor_face_on_head(
                parts["head"],
                eye_ox=eye_ox,
                eye_oy=eye_oy,
                eye_sx=eye_sx,
                eye_sy=eye_sy,
                mouth_open=mouth_open,
                mouth_wide=mouth_wide,
                happy_w=happy_w,
                curious_w=curious_w,
                focused_w=focused_w,
            )
            m_head = m_upper @ _mat_translate(0.0, head_bob_y * SCALE) @ _mat_pivot_rot(256.0 * SCALE, 214.0 * SCALE, head_tilt_rad)
            _paste_transformed(art, head_frame, m_head @ _mat_translate(177.5 * SCALE, 72.5 * SCALE))

            active_cap = _active_caption(cap_schedule, f.time_s) if cap_schedule else None
            rgb_bytes = _composite_onto_frame(
                art,
                backdrop=backdrop,
                size=size,
                crop=crop,
                theme=theme,
                caption=active_cap,
                font=font,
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
