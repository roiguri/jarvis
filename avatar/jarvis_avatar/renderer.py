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


def _mat_pivot_scale_y(px: float, py: float, sy: float) -> np.ndarray:
    s = np.array([[1.0, 0.0, 0.0], [0.0, sy, 0.0], [0.0, 0.0, 1.0]], dtype=np.float64)
    return _mat_translate(px, py) @ s @ _mat_translate(-px, -py)


class _Spring:
    """Framerate-independent sub-stepped 2nd-order damped spring (identical at 24fps, 60Hz, 120Hz)."""

    __slots__ = ("pos", "vel", "stiffness", "damping")

    def __init__(self, initial: float = 0.0, stiffness: float = 95.0, damping: float = 15.0) -> None:
        self.pos = initial
        self.vel = 0.0
        self.stiffness = stiffness
        self.damping = damping

    def step(self, target: float, dt: float) -> float:
        rem = min(0.06, max(0.0, dt))
        max_sub = 1.0 / 120.0
        while rem > 1e-6:
            h = min(max_sub, rem)
            acc = self.stiffness * (target - self.pos) - self.damping * self.vel
            self.vel += acc * h
            self.pos += self.vel * h
            rem -= h
        return self.pos


def _draw_ball_joint(
    canvas: Image.Image,
    mat: np.ndarray,
    ax: float,
    ay: float,
    radius: float = 9.0,
    highlight: bool = True,
) -> None:
    """Draw a clean two-tone mechanical ball joint (dark ink rim + slate-metallic sphere + subtle highlight)."""
    pt = mat @ np.array([ax * SCALE, ay * SCALE, 1.0], dtype=np.float64)
    cx, cy = float(pt[0]), float(pt[1])
    r_out = radius * SCALE
    r_in = max(1.0, (radius - 1.8) * SCALE)
    d = ImageDraw.Draw(canvas)
    d.ellipse([cx - r_out, cy - r_out, cx + r_out, cy + r_out], fill=(22, 21, 18, 255))
    d.ellipse([cx - r_in, cy - r_in, cx + r_in, cy + r_in], fill=(46, 54, 66, 255))
    if highlight:
        hr = max(1.0, radius * 0.34 * SCALE)
        hx, hy = cx - radius * 0.24 * SCALE, cy - radius * 0.24 * SCALE
        d.ellipse([hx - hr, hy - hr, hx + hr, hy + hr], fill=(245, 236, 220, 52))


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


def _bake_visor_sheen(head_base: Image.Image) -> Image.Image:
    """Pre-bake a soft diagonal matte-glass visor sheen clipped cleanly inside the rounded visor."""
    im = head_base.copy()
    ox_px, oy_px = 177.5 * SCALE, 72.5 * SCALE

    def to_head(ax: float, ay: float) -> tuple[float, float]:
        return (ax * SCALE - ox_px, ay * SCALE - oy_px)

    sheen_layer = Image.new("RGBA", im.size, (0, 0, 0, 0))
    sd = ImageDraw.Draw(sheen_layer)
    sx0, sy0 = to_head(238.0, 134.0)
    sx1, sy1 = to_head(264.0, 134.0)
    sx2, sy2 = to_head(242.0, 186.0)
    sx3, sy3 = to_head(229.0, 186.0)
    sd.polygon([(sx0, sy0), (sx1, sy1), (sx2, sy2), (sx3, sy3)], fill=(255, 250, 240, 12))
    sheen_layer = sheen_layer.filter(ImageFilter.GaussianBlur(radius=3.0 * SCALE))

    # Clip strictly to the rounded visor interior so sheen never bleeds onto the cream bezel
    mask = Image.new("L", im.size, 0)
    md = ImageDraw.Draw(mask)
    vx0, vy0 = to_head(229.5, 134.5)
    vx1, vy1 = to_head(319.5, 185.5)
    md.rounded_rectangle([vx0, vy0, vx1, vy1], radius=18.5 * SCALE, fill=255)
    clipped = Image.new("RGBA", im.size, (0, 0, 0, 0))
    clipped.paste(sheen_layer, (0, 0), mask)
    im.alpha_composite(clipped)
    return im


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
    empathetic_w: float = 0.0,
    surprised_w: float = 0.0,
    ear_glow: float = 0.0,
    speaking_w: float | None = None,
) -> Image.Image:
    """Draw original-faithful glowing LED eyes + idle-fading mouth + subtle ear glow."""
    im = head_base.copy()
    # `head.png` sits at artboard (177.5, 72.5) -> subtract origin in 2x space
    ox_px, oy_px = 177.5 * SCALE, 72.5 * SCALE

    def to_head(ax: float, ay: float) -> tuple[float, float]:
        return (ax * SCALE - ox_px, ay * SCALE - oy_px)

    # Subtle terracotta ear-disk pulse (synced to speech energy / listening breath)
    if ear_glow > 0.02:
        ear_layer = Image.new("RGBA", im.size, (0, 0, 0, 0))
        ed = ImageDraw.Draw(ear_layer)
        ecx, ecy = to_head(189.9, 159.6)
        erx, ery = 4.6 * SCALE, 10.8 * SCALE
        e_alpha = int(round(min(1.0, ear_glow) * 145))
        ed.ellipse([ecx - erx, ecy - ery, ecx + erx, ecy + ery], fill=(235, 102, 68, e_alpha))
        ear_layer = ear_layer.filter(ImageFilter.GaussianBlur(radius=4.0 * SCALE))
        im.alpha_composite(ear_layer)

    o = max(0.0, min(1.0, mouth_open))
    wf = max(0.0, min(1.0, mouth_wide))
    # Smoothly fade mouth in only while speaking; at rest Jarvis matches the iconic mouthless original mark
    mouth_vis = _smoothstep(0.015, 0.14, o)
    # Eyes lift once per utterance via slow-release speaking_w so they NEVER pump vertically across word pauses!
    lift_w = mouth_vis if speaking_w is None else max(mouth_vis, min(1.0, max(0.0, speaking_w)))
    eye_lift = -5.2 * lift_w

    eyes = [
        (255.2 + eye_ox, 160.4 + eye_lift + eye_oy - 1.5 * curious_w, 14.6 * (1.0 + 0.08 * curious_w), 25.8 * (1.0 + 0.06 * curious_w)),
        (301.2 + eye_ox, 159.4 + eye_lift + eye_oy + 1.0 * curious_w, 12.7 * (1.0 - 0.04 * curious_w), 24.6 * (1.0 - 0.12 * curious_w)),
    ]

    # Draw crisp eyes + mouth on `face_layer`, then derive mood-scaled warm amber LED glow
    face_layer = Image.new("RGBA", im.size, (0, 0, 0, 0))
    fd = ImageDraw.Draw(face_layer)
    # Subtle LED color warmth/brightness shift per mood (brighter on happy/surprised, softer on empathetic)
    glow_boost = max(0.78, min(1.30, 1.0 + 0.14 * happy_w + 0.26 * surprised_w - 0.16 * empathetic_w))
    eye_amber = (
        int(min(255, round(230 * (0.94 + 0.06 * glow_boost)))),
        int(min(255, round(185 * (0.92 + 0.08 * glow_boost)))),
        int(min(255, round(96 * (0.90 + 0.10 * glow_boost)))),
        255,
    )
    erase = (0, 0, 0, 0)

    for ecx, ecy, bw, bh in eyes:
        cx, cy = to_head(ecx, ecy)
        w = bw * eye_sx * (1.0 + 0.11 * surprised_w) * SCALE
        h = max(2.4, bh * eye_sy * (1.0 - 0.14 * focused_w - 0.06 * empathetic_w + 0.20 * surprised_w)) * SCALE
        r = min(w, h) * 0.5
        fd.rounded_rectangle([cx - w * 0.5, cy - h * 0.5, cx + w * 0.5, cy + h * 0.5], radius=r, fill=eye_amber)

        # Smooth rounded Happy ^ ^ cheek-smile arc
        if happy_w > 0.05 and eye_sy > 0.35:
            ey_y = cy + h * 0.62 - 4.2 * happy_w * SCALE
            rx = w * 0.72
            ry = 7.4 * happy_w * SCALE
            fd.ellipse([cx - rx, ey_y - ry, cx + rx, ey_y + ry], fill=erase)

        # Confident ~12-deg inward-angled Focused brow mask (\ on left eye, / on right eye)
        if focused_w > 0.05 and eye_sy > 0.35:
            is_left = ecx < 278.0
            top_y = cy - h * 0.55 - 3.0 * SCALE
            outer_drop = (2.8 * focused_w) * SCALE
            inner_drop = (6.8 * focused_w) * SCALE
            lx, rx_e = cx - w * 0.65, cx + w * 0.65
            y_l = cy - h * 0.55 + (outer_drop if is_left else inner_drop)
            y_r = cy - h * 0.55 + (inner_drop if is_left else outer_drop)
            fd.polygon([(lx, top_y), (rx_e, top_y), (rx_e, y_r), (lx, y_l)], fill=erase)

        # Soft caring ~12-deg outward-downward Empathetic brow mask (/ on left eye, \ on right eye)
        if empathetic_w > 0.05 and eye_sy > 0.35:
            is_left = ecx < 278.0
            top_y = cy - h * 0.55 - 3.0 * SCALE
            outer_drop = (7.2 * empathetic_w) * SCALE
            inner_drop = (1.8 * empathetic_w) * SCALE
            lx, rx_e = cx - w * 0.65, cx + w * 0.65
            y_l = cy - h * 0.55 + (outer_drop if is_left else inner_drop)
            y_r = cy - h * 0.55 + (inner_drop if is_left else outer_drop)
            fd.polygon([(lx, top_y), (rx_e, top_y), (rx_e, y_r), (lx, y_l)], fill=erase)

    # Expression-aware zero-ghost LED mouth (also allows subtle rounded 'O' on strong Surprised!)
    eff_o = max(o, 0.42 * surprised_w)
    eff_vis = max(mouth_vis, _smoothstep(0.15, 0.55, surprised_w))
    if eff_vis > 0.01:
        mx, my = to_head(278.5 + eye_ox * 0.85, 175.5 + eye_oy * 0.55)
        m_alpha = int(round(255 * max(_smoothstep(0.01, 0.055, o), _smoothstep(0.15, 0.45, surprised_w))))
        amber = (eye_amber[0], eye_amber[1], eye_amber[2], m_alpha)
        base_hw = 10.6 + 1.4 * happy_w - 0.8 * focused_w - 1.0 * empathetic_w + ((8.8 + 5.8 * wf) - 10.6) * min(1.0, eff_o * 1.4)
        hw = base_hw * (1.0 - 0.16 * curious_w - 0.30 * surprised_w) * (0.25 + 0.75 * eff_vis) * SCALE
        max_drop = (9.6 - 3.0 * wf - 1.4 * focused_w - 1.0 * empathetic_w + 1.0 * curious_w + 2.8 * surprised_w) * SCALE
        curve_bias = (2.4 + 2.2 * happy_w - 2.6 * focused_w - 0.8 * curious_w - 0.9 * empathetic_w - 1.2 * surprised_w) * SCALE
        top_y = my - (0.6 + 1.5 * eff_o + 0.9 * happy_w - 0.9 * focused_w + 0.6 * surprised_w) * SCALE
        top_ctrl_y = my + curve_bias * (1.0 - eff_o) - (0.5 * eff_o) * SCALE
        bot_ctrl_y = my + max(0.0, curve_bias) + max_drop * eff_o * eff_vis

        top_pts = _draw_quad_bezier((mx - hw, top_y), (mx, top_ctrl_y), (mx + hw, top_y), steps=14)
        bot_pts = _draw_quad_bezier((mx + hw, top_y), (mx, bot_ctrl_y), (mx - hw, top_y), steps=14)
        poly = top_pts + bot_pts
        stroke_w = max(2, int(round((1.6 + 1.8 * eff_vis) * SCALE)))
        fd.polygon(poly, fill=amber)
        fd.line(poly + [poly[0]], fill=amber, width=stroke_w, joint="curve")
        cap_r = stroke_w * 0.48
        for px, py in ((mx - hw, top_y), (mx + hw, top_y)):
            fd.ellipse([px - cap_r, py - cap_r, px + cap_r, py + cap_r], fill=amber)

    # Soft warm amber LED glow scaled subtly by mood energy
    glow_layer = face_layer.filter(ImageFilter.GaussianBlur(radius=(5.8 * glow_boost) * SCALE))
    im.alpha_composite(glow_layer)
    im.alpha_composite(face_layer)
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
    shadow_baked: bool = False,
    reserve_caption_space: bool | None = None,
) -> bytes:
    """Crop, fit onto studio backdrop (with pre-baked or dynamic shadow), and burn synced caption."""
    if crop == "bust":
        im = avatar_rgba.crop((int(40 * SCALE), int(36 * SCALE), int(472 * SCALE), int(468 * SCALE)))
    else:
        im = avatar_rgba.crop((int(16 * SCALE), int(44 * SCALE), int(496 * SCALE), int(652 * SCALE)))

    out_w, out_h = size
    canvas = backdrop.copy()
    has_cap_space = (caption is not None) if reserve_caption_space is None else reserve_caption_space
    bottom_pad = int(out_h * 0.16) if has_cap_space else int(out_h * 0.06)
    top_pad = int(out_h * 0.05)
    avail_h = max(64, out_h - top_pad - bottom_pad)
    avail_w = int(out_w * 0.96)

    scale = min(avail_w / im.width, avail_h / im.height)
    new_w = max(1, int(round(im.width * scale)))
    new_h = max(1, int(round(im.height * scale)))
    resized = im.resize((new_w, new_h), Image.Resampling.LANCZOS)

    paste_x = (out_w - new_w) // 2
    paste_y = top_pad + (avail_h - new_h) // 2

    if crop == "full" and not shadow_baked:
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
    parts_dir: Path,
    audio_wav: Path,
    frames: list[TimelineFrame],
    out_mp4: Path,
    fps: int = 24,
    aspect: str = "9:16",
    crop: str = "full",
    theme: str = "dark",
    caption: str | None = None,
) -> Path:
    """Render all frames using the unified Direction 1 engine and mux into an H.264/AAC MP4."""
    if aspect not in ASPECT_SIZES:
        raise ValueError(f"Unknown aspect {aspect!r}. Choose from {list(ASPECT_SIZES)}")
    if crop not in ("full", "bust"):
        raise ValueError(f"Unknown crop {crop!r}. Choose 'full' or 'bust'")

    parts = {name: Image.open(parts_dir / f"{name}.png").convert("RGBA") for name in PART_NAMES}
    # Pre-bake static diagonal visor sheen once onto head (avoids per-frame Gaussian blur)
    parts["head"] = _bake_visor_sheen(parts["head"])

    ffmpeg = imageio_ffmpeg.get_ffmpeg_exe()
    size = ASPECT_SIZES[aspect]
    out_w, out_h = size
    out_mp4.parent.mkdir(parents=True, exist_ok=True)
    backdrop_base = _make_backdrop(size, theme)
    total_dur = frames[-1].time_s if frames else 0.0
    cap_schedule = _chunk_captions(caption, total_dur) if caption else []

    # Pre-bake static ground contact shadow onto backdrop (separate variants for captioned vs uncaptioned frames)
    def _with_shadow(bg_im: Image.Image, has_cap: bool) -> Image.Image:
        if crop != "full":
            return bg_im
        c = bg_im.copy()
        bottom_pad = int(out_h * 0.16) if has_cap else int(out_h * 0.06)
        top_pad = int(out_h * 0.05)
        avail_h = max(64, out_h - top_pad - bottom_pad)
        avail_w = int(out_w * 0.96)
        crop_w, crop_h = int(480 * SCALE), int(608 * SCALE)
        sc = min(avail_w / crop_w, avail_h / crop_h)
        nw, nh = max(1, int(round(crop_w * sc))), max(1, int(round(crop_h * sc)))
        py = top_pad + (avail_h - nh) // 2
        shadow = Image.new("RGBA", (out_w, out_h), (0, 0, 0, 0))
        sd = ImageDraw.Draw(shadow)
        foot_y = py + int(nh * 0.965)
        sw = int(nw * 0.44)
        sh = max(10, int(nh * 0.032))
        s_color = (4, 6, 9, 175) if theme == "dark" else (30, 26, 22, 65)
        sd.ellipse([out_w // 2 - sw // 2, foot_y - sh // 2, out_w // 2 + sw // 2, foot_y + sh // 2], fill=s_color)
        shadow = shadow.filter(ImageFilter.GaussianBlur(radius=max(6, sh // 2)))
        c.paste(shadow, (0, 0), shadow)
        return c

    backdrop_cap = _with_shadow(backdrop_base, True)
    backdrop_nocap = _with_shadow(backdrop_base, False)

    # Scale caption font off min(out_w, out_h) so 16:9 never overflows bottom_pad
    font_size = max(24, int(min(out_w, out_h) * 0.046))
    try:
        font: ImageFont.FreeTypeFont | ImageFont.ImageFont = ImageFont.truetype(
            "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf", font_size
        )
    except OSError:
        font = ImageFont.load_default()

    # Direction 1 stateful simulation with 2nd-order springs + prosody (100% parity with live.html!)
    rng = random.Random(42)
    dt = 1.0 / float(max(1, fps))
    mouth_open = 0.0
    mouth_wide = 0.5
    speaking_w = 0.0
    pitch_smooth = 0.0
    arousal = 0.35
    happy_w = curious_w = focused_w = empathetic_w = surprised_w = 0.0
    saccade_x = saccade_y = saccade_tx = saccade_ty = 0.0
    next_saccade_at = 1.2
    head_turn = head_turn_t = 0.0
    blink_timer = 0.0
    blink_dur = 0.18
    listen_nod_t = -1.0
    next_listen_nod_at = 2.6
    wave_t = -1.0
    point_t = -1.0
    beat_t = -1.0
    beat_amp = 1.0
    beat_side = 1.0
    beat_with_arms = False
    last_beat_at = -10.0
    prev_energy = 0.0
    prev_gesture = 0
    prev_mode = 0
    pause_dur = 0.0
    was_paused = False

    sp_torso = _Spring(0.0, stiffness=75.0, damping=14.0)
    sp_head = _Spring(0.0, stiffness=110.0, damping=16.0)
    sp_alu = _Spring(-0.10, stiffness=95.0, damping=15.0)
    sp_alf = _Spring(-0.22, stiffness=115.0, damping=15.0)
    sp_wl = _Spring(0.05, stiffness=135.0, damping=14.0)
    sp_aru = _Spring(0.08, stiffness=95.0, damping=15.0)
    sp_arf = _Spring(0.18, stiffness=115.0, damping=15.0)
    sp_wr = _Spring(-0.05, stiffness=135.0, damping=14.0)

    def lerp(cur: float, tgt: float, rate: float) -> float:
        # Framerate-independent exponential damping (identical at 24fps, 60Hz, and 120Hz!)
        return cur + (tgt - cur) * (1.0 - math.exp(-dt * rate))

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
            # Trigger one-shot wave/explain/point or cancel on explicit gesture_trigger (supports repeated identical tags & preemption!)
            trig = f.gesture_trigger
            if trig is None and f.gesture != prev_gesture:
                trig = f.gesture
            prev_gesture = f.gesture
            if trig is not None:
                if trig == 0:
                    wave_t = point_t = beat_t = -1.0
                elif trig == 1:
                    wave_t = 0.0
                    point_t = beat_t = -1.0
                elif trig == 2:
                    beat_t = 0.0
                    beat_amp = 1.0
                    beat_with_arms = True
                    beat_side = -beat_side
                    wave_t = point_t = -1.0
                elif trig == 3:
                    point_t = 0.0
                    wave_t = beat_t = -1.0
            if f.blink:
                blink_dur = 0.25 if empathetic_w > 0.4 else (0.14 if surprised_w > 0.3 else 0.18)
                blink_timer = blink_dur

            mouth_open = lerp(mouth_open, f.energy / 100.0, 26.0)
            mouth_wide = lerp(mouth_wide, f.width_bias, 14.0)
            # Slow-release speaking_w holds eye_lift steady across word pauses!
            spk_tgt = 1.0 if (f.mode == 3 or mouth_open > 0.08) else 0.0
            speaking_w = lerp(speaking_w, spk_tgt, 16.0 if spk_tgt > speaking_w else 2.4)
            pitch_smooth = lerp(pitch_smooth, f.pitch_norm, 9.0)
            # Continuous arousal from voice energy + pitch activity (drives posture, sway & beat vigor!)
            arousal_tgt = min(1.0, 0.20 + 0.55 * mouth_open + 0.25 * abs(pitch_smooth) + 0.18 * happy_w + 0.25 * surprised_w - 0.18 * empathetic_w)
            arousal = lerp(arousal, arousal_tgt, 3.2)

            # Automatic prosody-to-emotion when no explicit expression tag is active!
            auto_curious = 0.42 * _smoothstep(0.28, 0.75, pitch_smooth) if (f.expression == 0 and f.mode == 3) else 0.0
            auto_warm = 0.24 * _smoothstep(0.62, 0.90, arousal) if (f.expression == 0 and f.mode == 3) else 0.0
            happy_w = lerp(happy_w, 1.0 if f.expression == 1 else auto_warm, 8.0)
            curious_w = lerp(curious_w, 1.0 if f.expression == 2 else auto_curious, 8.0)
            focused_w = lerp(focused_w, 1.0 if f.expression == 3 else 0.0, 8.0)
            empathetic_w = lerp(empathetic_w, 1.0 if f.expression == 4 else 0.0, 6.5)
            surprised_w = lerp(surprised_w, 1.0 if f.expression == 5 else 0.0, 14.0)

            # Reactive Listening backchannel acknowledgment micro-nod every ~3s
            if f.mode == 1:
                if t >= next_listen_nod_at:
                    listen_nod_t = 0.0
                    next_listen_nod_at = t + 2.8 + rng.random() * 1.4
            if listen_nod_t >= 0.0:
                listen_nod_t += dt
                if listen_nod_t >= 0.52:
                    listen_nod_t = -1.0

            # Immediate up-right gaze on entering Thinking mode (no 1.6s wait!)
            if f.mode == 2 and prev_mode != 2:
                saccade_tx, saccade_ty, head_turn_t = 6.2, -4.8, 0.65
                next_saccade_at = t + 1.8
            prev_mode = f.mode

            # Prosody-driven pause gaze aversion & eye-contact lock on speech resume
            if f.mode == 3:
                if mouth_open < 0.08:
                    pause_dur += dt
                    if 0.18 <= pause_dur <= 0.30 and not was_paused:
                        was_paused = True
                        saccade_tx = 3.4 * (1.0 if rng.random() > 0.5 else -1.0)
                        saccade_ty = -1.2
                        head_turn_t = 0.25 if saccade_tx > 0 else -0.25
                else:
                    pause_dur = 0.0
                    if was_paused and mouth_open > 0.20:
                        saccade_tx, saccade_ty, head_turn_t = 0.0, -0.4, 0.0
                        was_paused = False
            else:
                pause_dur = 0.0
                was_paused = False

            # Prosody-driven stress peak detector -> composed HEAD-FIRST nod + torso lean (no arm flapping!)
            if f.mode == 3 and wave_t < 0 and point_t < 0:
                rising_rate = (mouth_open - prev_energy) / max(1e-3, dt)
                if rising_rate > 1.35 and mouth_open > 0.36 and (t - last_beat_at) > 0.95:
                    beat_t = 0.0
                    beat_amp = max(0.65, min(1.25, 0.62 + 0.52 * mouth_open + 0.25 * abs(pitch_smooth)))
                    beat_with_arms = False
                    beat_side = -beat_side
                    last_beat_at = t
                    saccade_tx = beat_side * 1.1
                    saccade_ty = -0.8 - 0.8 * max(0.0, pitch_smooth)
                    head_turn_t = beat_side * 0.42
            prev_energy = mouth_open

            # Quick eye saccades
            if t >= next_saccade_at:
                if f.mode == 2:
                    saccade_tx, saccade_ty, head_turn_t = 6.2, -4.8, 0.65
                elif f.mode == 3:
                    saccade_tx = (rng.random() - 0.5) * 4.0
                    saccade_ty = (rng.random() - 0.5) * 1.8
                    head_turn_t = (rng.random() - 0.5) * 0.65
                else:
                    saccade_tx = (rng.random() - 0.5) * 3.0
                    saccade_ty = (rng.random() - 0.5) * 1.4
                    head_turn_t = (rng.random() - 0.5) * 0.35
                next_saccade_at = t + 1.4 + rng.random() * 1.6
            saccade_x = lerp(saccade_x, saccade_tx, 24.0)
            saccade_y = lerp(saccade_y, saccade_ty, 24.0)
            head_turn = lerp(head_turn, head_turn_t + 0.55 * curious_w + 0.35 * max(0.0, pitch_smooth), 4.8)

            if blink_timer > 0.0:
                blink_timer = max(0.0, blink_timer - dt)
                eye_sy = 1.0 - 0.92 * math.sin((1.0 - blink_timer / max(0.08, blink_dur)) * math.pi)
            else:
                eye_sy = 1.0

            # Whole-body mood posture & arousal-scaled sway (steady on focused, gentle on empathetic, lively on happy)
            sway_scale = max(0.45, 1.0 - 0.52 * focused_w - 0.25 * empathetic_w + 0.25 * arousal)
            idle_sway = 0.015 * sway_scale * math.sin(t * (0.85 - 0.15 * empathetic_w)) + 0.018 * empathetic_w
            rest_alu = -0.10 + 0.024 * math.sin(t * 1.15)
            rest_alf = -0.22 + 0.022 * math.sin(t * 1.15 - 0.5)
            rest_wl = 0.05
            rest_aru = 0.08 + 0.020 * math.sin(t * 1.15 - 0.9)
            rest_arf = 0.18 + 0.018 * math.sin(t * 1.15 - 1.3)
            rest_wr = -0.05

            # Base targets (+ unmistakable chin-ponder Thinking pose!)
            tgt_torso = idle_sway
            tgt_alu, tgt_alf, tgt_wl = rest_alu, rest_alf, rest_wl
            tgt_aru, tgt_arf, tgt_wr = rest_aru, rest_arf, rest_wr
            if f.mode == 2:
                tgt_torso = idle_sway - 0.028
                tgt_alu = 0.42
                tgt_alf = -1.62
                tgt_wl = -0.18
            show_wave_hand = show_point_hand = False

            if wave_t >= 0.0:
                wave_t += dt
                # Bent-elbow entry (forearm leads up) and tucked exit (upper arm drops first, zero 55-deg plank!)
                ant = math.sin(min(1.0, wave_t / 0.12) * math.pi) * -0.06 if wave_t < 0.12 else 0.0
                up_env = _smoothstep(0.06, 0.30, wave_t) * (1.0 - _smoothstep(1.00, 1.34, wave_t))
                fore_env = _smoothstep(0.0, 0.22, wave_t) * (1.0 - _smoothstep(0.96, 1.24, wave_t))
                tuck = _smoothstep(1.02, 1.26, wave_t) * (1.0 - _smoothstep(1.30, 1.56, wave_t))
                show_wave_hand = fore_env > 0.44
                w_phase = max(0.0, wave_t - 0.22) * math.pi * 3.4
                w_env = _smoothstep(0.18, 0.32, wave_t) * (1.0 - _smoothstep(0.92, 1.10, wave_t))
                tgt_torso = idle_sway + 0.036 * up_env + ant * 0.25
                tgt_alu = rest_alu * (1.0 - up_env) + (1.18 + 0.04 * math.sin(w_phase)) * up_env + ant
                tgt_alf = rest_alf * (1.0 - fore_env) + (1.42 + 0.20 * math.sin(w_phase) * w_env) * fore_env - 0.36 * tuck
                tgt_wl = rest_wl * (1.0 - fore_env) + (0.18 + 0.22 * math.sin(w_phase - 0.55) * w_env) * fore_env
                tgt_aru = rest_aru - 0.07 * up_env
                if wave_t >= 1.58:
                    wave_t = -1.0
            elif point_t >= 0.0:
                point_t += dt
                ant = math.sin(min(1.0, point_t / 0.12) * math.pi) * 0.06 if point_t < 0.12 else 0.0
                up_env = _smoothstep(0.04, 0.24, point_t) * (1.0 - _smoothstep(1.12, 1.52, point_t))
                tuck = _smoothstep(1.06, 1.32, point_t) * (1.0 - _smoothstep(1.34, 1.60, point_t))
                show_point_hand = up_env > 0.44
                # Eye-hand coordination: glance toward pointed side (+x), then return eye contact
                if 0.08 <= point_t <= 1.05:
                    saccade_tx, saccade_ty, head_turn_t = 5.0, -0.4, 0.55
                elif point_t > 1.05:
                    saccade_tx, saccade_ty, head_turn_t = 0.0, -0.3, 0.0
                tgt_torso = idle_sway + 0.034 * up_env
                tgt_alu = rest_alu + 0.10 * up_env
                tgt_alf = rest_alf - 0.24 * up_env
                tgt_aru = rest_aru * (1.0 - up_env) - 0.92 * up_env + ant
                tgt_arf = rest_arf * (1.0 - up_env) - 0.10 * up_env + 0.34 * tuck
                tgt_wr = rest_wr * (1.0 - up_env) - 0.06 * up_env
                if point_t >= 1.62:
                    point_t = -1.0
            elif beat_t >= 0.0:
                # Composed head-first emphasis during natural speech; subtle hand gesture only on explicit [explain]
                beat_t += dt
                env = _smoothstep(0.0, 0.16, beat_t) * (1.0 - _smoothstep(0.32, 0.78, beat_t)) * beat_amp
                lag_env = _smoothstep(0.06, 0.24, beat_t) * (1.0 - _smoothstep(0.38, 0.82, beat_t)) * beat_amp
                tgt_torso = idle_sway + (0.022 if beat_side > 0 else -0.020) * env
                if beat_with_arms:
                    if beat_side > 0:
                        tgt_alu = rest_alu + 0.26 * env
                        tgt_alf = rest_alf + 0.48 * env
                        tgt_wl = rest_wl + 0.18 * lag_env
                    else:
                        tgt_aru = rest_aru - 0.26 * env
                        tgt_arf = rest_arf - 0.48 * env
                        tgt_wr = rest_wr - 0.16 * lag_env
                else:
                    # Keep arms calm & grounded at his sides with only tiny natural weight counterbalance
                    tgt_alu = rest_alu + 0.03 * env
                    tgt_aru = rest_aru - 0.03 * env
                if beat_t >= 0.84:
                    beat_t = -1.0
                    beat_with_arms = False

            # 2nd-order damped spring integration (natural momentum, subtle overshoot, organic settle!)
            torso_lean = sp_torso.step(tgt_torso, dt)
            arm_lu = sp_alu.step(tgt_alu, dt)
            arm_lf = sp_alf.step(tgt_alf, dt)
            wrist_l = sp_wl.step(tgt_wl, dt)
            arm_ru = sp_aru.step(tgt_aru, dt)
            arm_rf = sp_arf.step(tgt_arf, dt)
            wrist_r = sp_wr.step(tgt_wr, dt)

            torso_bob_y = -2.4 * (0.5 - 0.5 * math.sin(t * (1.9 - 0.35 * empathetic_w))) - 1.8 * happy_w - 2.6 * surprised_w
            head_bob_y = -1.9 * (0.5 - 0.5 * math.sin(t * 1.9 - 0.35)) - 1.6 * mouth_open - 1.6 * happy_w - 3.2 * surprised_w
            beat_nod = -0.065 * beat_amp * _smoothstep(0.0, 0.13, beat_t) * (1.0 - _smoothstep(0.26, 0.62, beat_t)) if beat_t >= 0.0 else 0.0
            listen_nod = 0.055 * math.sin((listen_nod_t / 0.52) * math.pi) if listen_nod_t >= 0.0 else 0.0
            think_tilt = 0.12 if f.mode == 2 else 0.0
            mood_tilt = 0.075 * empathetic_w - 0.03 * focused_w - 0.04 * surprised_w
            tgt_head_tilt = 0.08 * head_turn + 0.09 * curious_w + 0.075 * pitch_smooth + think_tilt + mood_tilt - 0.045 * mouth_open + beat_nod + listen_nod
            head_tilt_rad = sp_head.step(tgt_head_tilt, dt)

            eye_ox = saccade_x + head_turn * 3.8
            eye_oy = saccade_y - 1.0 * mouth_open - 1.8 * max(0.0, pitch_smooth)
            eye_sx = 1.08 if f.mode == 1 else (1.0 + 0.03 * mouth_open + 0.03 * max(0.0, pitch_smooth))

            # Compose 2x Retina avatar frame
            art = Image.new("RGBA", (ART_W, ART_H), (0, 0, 0, 0))
            # 1. Legs & Pelvis with subtle grounded breathing micro-squash anchored at feet (y=626)
            leg_sy = 1.0 + 0.008 * math.sin(t * 1.9)
            m_legs = _mat_pivot_scale_y(256.0 * SCALE, 626.0 * SCALE, leg_sy)
            _paste_transformed(art, parts["legs_pelvis"], m_legs @ _mat_translate(178.5 * SCALE, 352.0 * SCALE))

            # 2. Upper Body transform
            m_upper = _mat_translate(0.0, torso_bob_y * SCALE) @ _mat_pivot_rot(256.0 * SCALE, 368.0 * SCALE, torso_lean)

            # Subtle expressive shoulder micro-shrug on rising pitch/questions & emphasis!
            prosody_shrug = -3.2 * max(0.0, pitch_smooth) - (1.8 * beat_amp * _smoothstep(0.0, 0.14, beat_t) * (1.0 - _smoothstep(0.28, 0.65, beat_t)) if beat_t >= 0.0 else 0.0)
            # 2a. Right arm (background) + concentric shoulder socket, metallic elbow ball-joint & clean wrist
            shrug_r = -5.5 * max(0.0, math.sin(-arm_ru)) + prosody_shrug
            m_sh_r = m_upper @ _mat_translate(0.0, shrug_r * SCALE)
            _draw_ball_joint(art, m_sh_r, 332.0, 266.0, 10.5, highlight=False)
            m_ru = m_sh_r @ _mat_pivot_rot(332.0 * SCALE, 266.0 * SCALE, arm_ru)
            _paste_transformed(art, parts["arm_right_upper"], m_ru @ _mat_translate(316.0 * SCALE, 254.0 * SCALE))
            _draw_ball_joint(art, m_ru, 346.0, 330.0, 10.6, highlight=True)
            m_rf = m_ru @ _mat_pivot_rot(346.0 * SCALE, 330.0 * SCALE, arm_rf)
            _paste_transformed(art, parts["arm_right_forearm"], m_rf @ _mat_translate(326.0 * SCALE, 315.0 * SCALE))
            m_wr = m_rf @ _mat_pivot_rot(374.0 * SCALE, 386.0 * SCALE, wrist_r)
            if show_point_hand:
                hp = parts["hand_point_right"]
                sc_p = np.array([[1.08, 0.0, 0.0], [0.0, 1.08, 0.0], [0.0, 0.0, 1.0]], dtype=np.float64)
                m_hp = m_wr @ _mat_translate(374.0 * SCALE, 386.0 * SCALE) @ _mat_rotate(math.pi / 2.0) @ sc_p @ _mat_translate(-hp.width * 0.14, -hp.height * 0.50)
                _paste_transformed(art, hp, m_hp)
            else:
                _draw_ball_joint(art, m_rf, 374.0, 386.0, 6.2, highlight=True)
                _paste_transformed(art, parts["hand_right_relaxed"], m_wr @ _mat_translate(354.0 * SCALE, 375.5 * SCALE))
            sh_r_rot = max(-0.42, min(0.42, 0.32 * arm_ru))
            m_sr = m_sh_r @ _mat_pivot_rot(332.0 * SCALE, 266.0 * SCALE, sh_r_rot)
            _paste_transformed(art, parts["shoulder_right"], m_sr @ _mat_translate(314.0 * SCALE, 228.5 * SCALE))

            # 2b. Torso (+ emotional chest atom heartbeat: pulse on thinking, soft breath on listening, golden shimmer on happy)
            if f.mode == 2 or f.mode == 1 or happy_w > 0.35:
                torso_img = parts["torso"].copy()
                badge_layer = Image.new("RGBA", torso_img.size, (0, 0, 0, 0))
                bd = ImageDraw.Draw(badge_layer)
                bcx, bcy = (304.4 - 177.0) * SCALE, (262.2 - 194.0) * SCALE
                if f.mode == 2:
                    pulse = 0.5 + 0.5 * math.sin(t * 5.2)
                    br = (9.0 + 3.5 * pulse) * SCALE
                    bd.ellipse([bcx - br, bcy - br, bcx + br, bcy + br], fill=(246, 138, 72, int(round(220 * (0.5 + 0.5 * pulse)))))
                    badge_layer = badge_layer.filter(ImageFilter.GaussianBlur(radius=4.5 * SCALE))
                    torso_img.alpha_composite(badge_layer)
                    cd = ImageDraw.Draw(torso_img)
                    cr = (4.0 + 1.2 * pulse) * SCALE
                    cd.ellipse([bcx - cr, bcy - cr, bcx + cr, bcy + cr], fill=(255, 224, 150, int(round(215 * (0.55 + 0.45 * pulse)))))
                elif f.mode == 1:
                    pulse = 0.5 + 0.5 * math.sin(t * 2.6)
                    br = (7.5 + 2.0 * pulse) * SCALE
                    bd.ellipse([bcx - br, bcy - br, bcx + br, bcy + br], fill=(235, 118, 72, int(round(130 * (0.4 + 0.6 * pulse)))))
                    badge_layer = badge_layer.filter(ImageFilter.GaussianBlur(radius=4.0 * SCALE))
                    torso_img.alpha_composite(badge_layer)
                else:
                    br = (8.0 * happy_w) * SCALE
                    bd.ellipse([bcx - br, bcy - br, bcx + br, bcy + br], fill=(245, 200, 108, int(round(110 * happy_w))))
                    badge_layer = badge_layer.filter(ImageFilter.GaussianBlur(radius=4.0 * SCALE))
                    torso_img.alpha_composite(badge_layer)
            else:
                torso_img = parts["torso"]
            _paste_transformed(art, torso_img, m_upper @ _mat_translate(177.0 * SCALE, 194.0 * SCALE))

            # 2c. Left arm (foreground) + concentric shoulder socket, metallic elbow ball-joint & clean wrist
            shrug_l = -5.5 * max(0.0, math.sin(arm_lu)) + prosody_shrug
            m_sh_l = m_upper @ _mat_translate(0.0, shrug_l * SCALE)
            _draw_ball_joint(art, m_sh_l, 176.0, 266.0, 10.5, highlight=False)
            m_lu = m_sh_l @ _mat_pivot_rot(176.0 * SCALE, 266.0 * SCALE, arm_lu)
            _paste_transformed(art, parts["arm_left_upper"], m_lu @ _mat_translate(129.5 * SCALE, 255.0 * SCALE))
            _draw_ball_joint(art, m_lu, 148.0, 330.0, 10.6, highlight=True)
            m_lf = m_lu @ _mat_pivot_rot(148.0 * SCALE, 330.0 * SCALE, arm_lf)
            _paste_transformed(art, parts["arm_left_forearm"], m_lf @ _mat_translate(117.0 * SCALE, 314.0 * SCALE))
            m_wl = m_lf @ _mat_pivot_rot(135.0 * SCALE, 390.0 * SCALE, wrist_l)
            if show_wave_hand:
                hw = parts["hand_wave_front"]
                m_hw = m_wl @ _mat_translate(135.0 * SCALE, 390.0 * SCALE) @ _mat_rotate(math.pi) @ _mat_translate(-hw.width * 0.46, -hw.height * 0.86)
                _paste_transformed(art, hw, m_hw)
            else:
                _draw_ball_joint(art, m_lf, 135.0, 390.0, 6.2, highlight=True)
                _paste_transformed(art, parts["hand_left_relaxed"], m_wl @ _mat_translate(108.0 * SCALE, 384.5 * SCALE))
            sh_l_rot = max(-0.42, min(0.42, 0.32 * arm_lu))
            m_sl = m_sh_l @ _mat_pivot_rot(176.0 * SCALE, 266.0 * SCALE, sh_l_rot)
            _paste_transformed(art, parts["shoulder_left"], m_sl @ _mat_translate(151.5 * SCALE, 226.0 * SCALE))

            # 2d. Head + Pixar dynamic visor face + hardware life cues
            ear_glow = (0.35 + 0.35 * math.sin(t * 3.0)) if f.mode == 1 else (0.18 + 0.68 * mouth_open if mouth_open > 0.02 else 0.0)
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
                empathetic_w=empathetic_w,
                surprised_w=surprised_w,
                ear_glow=ear_glow,
                speaking_w=speaking_w,
            )
            m_head = m_upper @ _mat_translate(0.0, head_bob_y * SCALE) @ _mat_pivot_rot(256.0 * SCALE, 214.0 * SCALE, head_tilt_rad)
            _paste_transformed(art, head_frame, m_head @ _mat_translate(177.5 * SCALE, 72.5 * SCALE))

            active_cap = _active_caption(cap_schedule, f.time_s) if cap_schedule else None
            has_video_caps = bool(cap_schedule)
            rgb_bytes = _composite_onto_frame(
                art,
                backdrop=backdrop_cap if has_video_caps else backdrop_nocap,
                size=size,
                crop=crop,
                theme=theme,
                caption=active_cap,
                font=font,
                shadow_baked=True,
                reserve_caption_space=has_video_caps,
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
