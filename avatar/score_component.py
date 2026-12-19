"""Deterministic 4-panel visual & quantitative component scorer (IoU, Edge Match, Lab ΔE).

Produces:
  1. Target Concept (aligned crop)
  2. Real 3D Render
  3. Edge/Contour Overlay (Cyan = Target, Magenta = Render, White = Overlap)
  4. Per-Pixel Color Difference Heatmap

And prints a clean JSON scorecard (0-100) for:
  - silhouette_iou
  - edge_match
  - color_fidelity
  - quant_composite

Usage:
    avatar/.venv-3d/bin/python avatar/score_component.py \
        --concept <path> --render <path> --out <4panel.png> --title "..."
"""

import argparse
import json
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFilter


def rgb_to_lab(rgb_u8: np.ndarray) -> np.ndarray:
    """Vectorized sRGB uint8 [H,W,3] -> CIE Lab float32 [H,W,3]."""
    rgb = rgb_u8.astype(np.float32) / 255.0
    lin = np.where(rgb <= 0.04045, rgb / 12.92, ((rgb + 0.055) / 1.055) ** 2.4)
    # sRGB -> XYZ (D65)
    x = lin[..., 0] * 0.4124564 + lin[..., 1] * 0.3575761 + lin[..., 2] * 0.1804375
    y = lin[..., 0] * 0.2126729 + lin[..., 1] * 0.7151522 + lin[..., 2] * 0.0721750
    z = lin[..., 0] * 0.0193339 + lin[..., 1] * 0.1191920 + lin[..., 2] * 0.9503041
    x /= 0.95047
    z /= 1.08883

    eps = 0.008856
    kappa = 903.3
    fx = np.where(x > eps, np.cbrt(np.maximum(x, 0.0)), (kappa * x + 16.0) / 116.0)
    fy = np.where(y > eps, np.cbrt(np.maximum(y, 0.0)), (kappa * y + 16.0) / 116.0)
    fz = np.where(z > eps, np.cbrt(np.maximum(z, 0.0)), (kappa * z + 16.0) / 116.0)

    L = 116.0 * fy - 16.0
    a = 500.0 * (fx - fy)
    b = 200.0 * (fy - fz)
    return np.stack([L, a, b], axis=-1)


def foreground_mask(rgb_u8: np.ndarray) -> np.ndarray:
    """Estimate foreground mask by distance from corner background color."""
    corners = np.concatenate(
        [
            rgb_u8[:16, :16].reshape(-1, 3),
            rgb_u8[:16, -16:].reshape(-1, 3),
        ],
        axis=0,
    )
    bg = np.median(corners, axis=0).astype(np.float32)
    dist = np.linalg.norm(rgb_u8.astype(np.float32) - bg[None, None, :], axis=-1)
    # Foreground pixels differ clearly from the flat studio backdrop
    return dist > 16.0


def sobel_edges(rgb_u8: np.ndarray) -> np.ndarray:
    """Normalized Sobel gradient magnitude [0, 1]."""
    gray = np.asarray(Image.fromarray(rgb_u8).convert("L").filter(ImageFilter.GaussianBlur(radius=1.0)), dtype=np.float32) / 255.0
    gx = (
        -gray[:-2, :-2] + gray[:-2, 2:]
        - 2.0 * gray[1:-1, :-2] + 2.0 * gray[1:-1, 2:]
        - gray[2:, :-2] + gray[2:, 2:]
    )
    gy = (
        -gray[:-2, :-2] - 2.0 * gray[:-2, 1:-1] - gray[:-2, 2:]
        + gray[2:, :-2] + 2.0 * gray[2:, 1:-1] + gray[2:, 2:]
    )
    mag = np.hypot(gx, gy)
    mag = np.pad(mag, ((1, 1), (1, 1)), mode="constant")
    p99 = float(np.percentile(mag, 99.2)) + 1e-6
    return np.clip(mag / p99, 0.0, 1.0)


def compute_metrics(concept_rgb: np.ndarray, render_rgb: np.ndarray) -> tuple[dict, Image.Image, Image.Image]:
    # 1. Silhouette IoU
    m_c = foreground_mask(concept_rgb)
    m_r = foreground_mask(render_rgb)
    inter = np.logical_and(m_c, m_r).sum()
    union = np.logical_or(m_c, m_r).sum() + 1e-6
    iou_score = float(100.0 * inter / union)

    # 2. Structural Edge Match (blurred edge correlation so 1-2px anti-aliasing doesn't over-penalize)
    e_c = sobel_edges(concept_rgb)
    e_r = sobel_edges(render_rgb)
    e_c_blur = np.asarray(Image.fromarray((e_c * 255).astype(np.uint8)).filter(ImageFilter.GaussianBlur(radius=2.5)), dtype=np.float32) / 255.0
    e_r_blur = np.asarray(Image.fromarray((e_r * 255).astype(np.uint8)).filter(ImageFilter.GaussianBlur(radius=2.5)), dtype=np.float32) / 255.0
    num = float(np.sum(e_c_blur * e_r_blur))
    den = float(np.sqrt(np.sum(e_c_blur ** 2) * np.sum(e_r_blur ** 2)) + 1e-6)
    edge_score = float(100.0 * np.clip(num / den, 0.0, 1.0))

    # 3. Color Fidelity (mean Lab ΔE across intersection foreground)
    lab_c = rgb_to_lab(concept_rgb)
    lab_r = rgb_to_lab(render_rgb)
    delta_e = np.linalg.norm(lab_c - lab_r, axis=-1)
    overlap = np.logical_and(m_c, m_r)
    if overlap.sum() > 100:
        mean_de = float(np.mean(delta_e[overlap]))
    else:
        mean_de = float(np.mean(delta_e))
    # ΔE = 0 -> 100, ΔE = 35 -> 0
    color_score = float(np.clip(100.0 * (1.0 - mean_de / 35.0), 0.0, 100.0))

    quant_composite = 0.40 * iou_score + 0.35 * edge_score + 0.25 * color_score

    # Panel 3: Cyan (Target) vs Magenta (Render) Edge Overlay on dark neutral ground
    overlay = np.zeros_like(concept_rgb, dtype=np.float32)
    overlay[..., 0] = np.clip(e_r * 255.0, 0, 255)  # Red -> Magenta
    overlay[..., 1] = np.clip(e_c * 255.0, 0, 255)  # Green -> Cyan
    overlay[..., 2] = np.clip(np.maximum(e_c, e_r) * 255.0, 0, 255)  # Blue -> Both (overlap = White)
    overlay_im = Image.fromarray(overlay.astype(np.uint8))

    # Panel 4: Per-pixel Lab ΔE Heatmap (dark blue -> yellow -> red)
    de_norm = np.clip(delta_e / 30.0, 0.0, 1.0)
    # Mask background softly so focus stays on character
    fg_union = np.logical_or(m_c, m_r)
    de_vis = np.where(fg_union, de_norm, de_norm * 0.25)
    heat = np.zeros_like(concept_rgb, dtype=np.float32)
    heat[..., 0] = np.clip(de_vis * 2.0, 0.0, 1.0) * 255.0
    heat[..., 1] = np.clip(1.0 - np.abs(de_vis - 0.5) * 2.0, 0.0, 1.0) * 220.0
    heat[..., 2] = np.clip(1.0 - de_vis * 1.8, 0.0, 1.0) * 180.0
    heat_im = Image.fromarray(heat.astype(np.uint8))

    metrics = {
        "silhouette_iou": round(iou_score, 1),
        "edge_match": round(edge_score, 1),
        "color_fidelity": round(color_score, 1),
        "mean_delta_e": round(mean_de, 2),
        "quant_composite": round(quant_composite, 1),
    }
    return metrics, overlay_im, heat_im


def auto_align_render(concept_im: Image.Image, render_im: Image.Image) -> Image.Image:
    """Align render onto concept via pure uniform scale + (dx, dy) translation (no aspect distortion).

    Measures true shape/proportion/color fidelity instead of camera-offset jitter.
    """
    c_rgb = np.asarray(concept_im.convert("RGB"))
    r_rgb = np.asarray(render_im.convert("RGB"))
    h, w = c_rgb.shape[:2]
    # Exclude bottom 15% (neck stub) so bbox fits the head shell cleanly
    y_lim = int(h * 0.85)
    mc = foreground_mask(c_rgb)[:y_lim, :]
    mr = foreground_mask(r_rgb)[:y_lim, :]
    if mc.sum() < 200 or mr.sum() < 200:
        return render_im

    cy, cx = np.where(mc)
    ry, rx = np.where(mr)
    # Use upper/lower Y extremes and 4th-96th X percentiles to avoid earcup-width skew
    cx0, cx1 = float(np.percentile(cx, 4)), float(np.percentile(cx, 96))
    cy0, cy1 = float(cy.min()), float(cy.max())
    rx0, rx1 = float(np.percentile(rx, 4)), float(np.percentile(rx, 96))
    ry0, ry1 = float(ry.min()), float(ry.max())

    cw, ch = max(1, cx1 - cx0), max(1, cy1 - cy0)
    rw, rh = max(1, rx1 - rx0), max(1, ry1 - ry0)
    # Uniform scale (geometric mean of width/height ratios) preserves exact 3D aspect ratio
    scale = float(np.sqrt((cw / rw) * (ch / rh)))
    scale = float(np.clip(scale, 0.75, 1.35))

    new_w = max(1, int(round(w * scale)))
    new_h = max(1, int(round(h * scale)))
    scaled = render_im.resize((new_w, new_h), Image.Resampling.LANCZOS)

    # Align bbox centers
    c_mid_x, c_mid_y = 0.5 * (cx0 + cx1), 0.5 * (cy0 + cy1)
    r_mid_x, r_mid_y = 0.5 * (rx0 + rx1) * scale, 0.5 * (ry0 + ry1) * scale
    paste_x = int(round(c_mid_x - r_mid_x))
    paste_y = int(round(c_mid_y - r_mid_y))

    corners = np.concatenate(
        [r_rgb[:16, :16].reshape(-1, 3), r_rgb[:16, -16:].reshape(-1, 3)],
        axis=0,
    )
    bg = tuple(int(v) for v in np.median(corners, axis=0))
    canvas = Image.new("RGB", (w, h), bg)
    canvas.paste(scaled, (paste_x, paste_y))
    return canvas


def build_4panel(
    concept_im: Image.Image,
    render_im: Image.Image,
    title: str,
    out_path: Path,
    auto_align: bool = True,
) -> dict:
    if concept_im.size != render_im.size:
        concept_im = concept_im.resize(render_im.size, Image.Resampling.LANCZOS)
    if auto_align:
        render_im = auto_align_render(concept_im, render_im)

    c_rgb = np.asarray(concept_im.convert("RGB"))
    r_rgb = np.asarray(render_im.convert("RGB"))
    metrics, overlay_im, heat_im = compute_metrics(c_rgb, r_rgb)

    tw, th = render_im.size
    header_h = 54
    sub_h = 26
    gap = 6
    panel_w = tw // 2 if tw > 420 else tw
    panel_h = int(th * (panel_w / tw))

    p1 = concept_im.resize((panel_w, panel_h), Image.Resampling.LANCZOS)
    p2 = render_im.resize((panel_w, panel_h), Image.Resampling.LANCZOS)
    p3 = overlay_im.resize((panel_w, panel_h), Image.Resampling.LANCZOS)
    p4 = heat_im.resize((panel_w, panel_h), Image.Resampling.LANCZOS)

    total_w = panel_w * 4 + gap * 3
    total_h = header_h + sub_h + panel_h
    sheet = Image.new("RGB", (total_w, total_h), (20, 22, 26))
    d = ImageDraw.Draw(sheet)

    score_line = (
        f"Quant: {metrics['quant_composite']}/100  |  "
        f"IoU: {metrics['silhouette_iou']}  |  "
        f"Edges: {metrics['edge_match']}  |  "
        f"Color: {metrics['color_fidelity']} (dE={metrics['mean_delta_e']})"
    )
    d.text((12, 8), title, fill=(240, 232, 218))
    d.text((12, 29), score_line, fill=(255, 198, 82))

    labels = [
        ("1. TARGET CONCEPT", (220, 220, 220)),
        ("2. REAL 3D RENDER", (255, 198, 82)),
        ("3. EDGES (Cyan=Ref, Mag=3D)", (120, 230, 255)),
        ("4. LAB dE HEATMAP (Blue=Match)", (255, 150, 110)),
    ]
    panels = [p1, p2, p3, p4]
    for idx, (im, (lbl, col)) in enumerate(zip(panels, labels)):
        x = idx * (panel_w + gap)
        d.text((x + 8, header_h + 6), lbl, fill=col)
        sheet.paste(im, (x, header_h + sub_h))

    out_path.parent.mkdir(parents=True, exist_ok=True)
    sheet.save(out_path)
    return metrics


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--concept", type=Path, required=True)
    parser.add_argument("--render", type=Path, required=True)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--title", type=str, default="COMPONENT DIAGNOSTIC")
    args = parser.parse_args()

    metrics = build_4panel(
        Image.open(args.concept).convert("RGB"),
        Image.open(args.render).convert("RGB"),
        args.title,
        args.out,
    )
    print(json.dumps(metrics, indent=2))


if __name__ == "__main__":
    main()
