"""Side-by-side zoomed component comparison pipeline: Concept Target vs Real .glb Render.

Renders a focused close-up of a single Jarvis component from `build_jarvis_3d.py` and
stitches it directly beside the matching zoomed crop from our approved 3D concept renders
(`jarvis_3d_concept_light` / `jarvis_3d_concept_dark`) so each part can be iterated to
studio fidelity one component at a time.

Usage:
    avatar/.venv-3d/bin/python avatar/compare_3d.py --part head --tag p1_v1
"""

import argparse
from pathlib import Path

from PIL import Image, ImageDraw

import build_jarvis_3d as builder

CONCEPT_LIGHT = Path(
    "/home/roiguri/.gemini/antigravity/brain/98503f29-9bfb-4784-83cb-2af3031da08b/jarvis_3d_concept_light_1797583250122.jpg"
)
CONCEPT_DARK = Path(
    "/home/roiguri/.gemini/antigravity/brain/98503f29-9bfb-4784-83cb-2af3031da08b/jarvis_3d_concept_dark_1797583273142.jpg"
)
OUT_DIR = Path("/home/roiguri/.gemini/antigravity/brain/98503f29-9bfb-4784-83cb-2af3031da08b")

# Each part defines:
#   concept: which reference image to crop
#   crop_box: normalized (x0, y0, x1, y1) crop on the concept image
#   pose: "rest" | "wave"
#   dark: bool
#   cam_loc, cam_target, lens_mm
PARTS = {
    "head": {
        "title": "PART 1 — HEAD, VISOR, HEADBAND & EARCUPS",
        "concept": CONCEPT_DARK,
        "crop_box": (0.28, 0.14, 0.92, 0.56),
        "pose": "wave",
        "dark": True,
        "bg": "#15171B",
        "cam_loc": (-0.06, -0.78, 0.89),
        "cam_target": (0.00, 0.00, 0.88),
        "lens_mm": 72.0,
    },
    "torso": {
        "title": "PART 2 — TORSO, NECK, COLLAR, CHEST ARCH & BADGE",
        "concept": CONCEPT_LIGHT,
        "crop_box": (0.25, 0.27, 0.72, 0.58),
        "pose": "rest",
        "dark": False,
        "bg": "#F8F6F1",
        "cam_loc": (0.22, -0.95, 0.62),
        "cam_target": (0.01, 0.00, 0.60),
        "lens_mm": 68.0,
    },
    "hands": {
        "title": "PART 3 — HANDS, FINGERS & ARMS",
        "concept": CONCEPT_DARK,
        "crop_box": (0.00, 0.40, 0.42, 0.86),
        "pose": "wave",
        "dark": True,
        "bg": "#15171B",
        "cam_loc": (-0.30, -0.72, 0.77),
        "cam_target": (-0.28, 0.00, 0.76),
        "lens_mm": 72.0,
    },
    "legs": {
        "title": "PART 4 — PELVIS, KNEES, LEGS & BOOTS",
        "concept": CONCEPT_LIGHT,
        "crop_box": (0.26, 0.52, 0.74, 0.96),
        "pose": "rest",
        "dark": False,
        "bg": "#F8F6F1",
        "cam_loc": (0.28, -1.25, 0.26),
        "cam_target": (0.00, 0.00, 0.23),
        "lens_mm": 64.0,
    },
}


def crop_concept(path: Path, box_norm: tuple[float, float, float, float], target_size: tuple[int, int]) -> Image.Image:
    im = Image.open(path).convert("RGB")
    w, h = im.size
    x0, y0, x1, y1 = box_norm
    cropped = im.crop((int(w * x0), int(h * y0), int(w * x1), int(h * y1)))
    return cropped.resize(target_size, Image.Resampling.LANCZOS)


def make_comparison_sheet(concept_img: Image.Image, render_img: Image.Image, title: str, out_path: Path) -> None:
    tw, th = render_img.size
    header_h = 44
    gap = 8
    sheet = Image.new("RGB", (tw * 2 + gap, th + header_h), (24, 26, 30))
    draw = ImageDraw.Draw(sheet)
    draw.text((14, 14), f"TARGET CONCEPT  |  {title}", fill=(235, 226, 210))
    draw.text((tw + gap + 14, 14), "REAL .GLB RENDER (BLENDER CYCLES)", fill=(255, 196, 77))
    sheet.paste(concept_img, (0, header_h))
    sheet.paste(render_img, (tw + gap, header_h))
    sheet.save(out_path)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--part", choices=list(PARTS.keys()), required=True)
    parser.add_argument("--tag", type=str, default="v1")
    parser.add_argument("--samples", type=int, default=40)
    args = parser.parse_args()

    spec = PARTS[args.part]
    import bpy

    builder.clear_scene()
    nodes = builder.build_jarvis_rig()
    if spec["pose"] == "wave":
        builder.set_pose_wave(nodes)
    else:
        builder.set_pose_rest(nodes)

    builder.setup_studio_render(
        bg_hex=spec["bg"],
        dark_mode=spec["dark"],
        cam_loc=spec["cam_loc"],
        cam_target=spec["cam_target"],
        lens_mm=spec["lens_mm"],
        with_floor=(args.part == "legs"),
    )
    scene = bpy.context.scene
    scene.cycles.samples = args.samples
    scene.render.resolution_x = 560
    scene.render.resolution_y = 560

    raw_out = OUT_DIR / f"cmp_raw_{args.part}_{args.tag}.png"
    scene.render.filepath = str(raw_out)
    bpy.ops.render.render(write_still=True)

    render_img = Image.open(raw_out).convert("RGB")
    concept_img = crop_concept(spec["concept"], spec["crop_box"], render_img.size)
    sheet_out = OUT_DIR / f"cmp_{args.part}_{args.tag}.png"
    make_comparison_sheet(concept_img, render_img, spec["title"], sheet_out)
    print(f"Saved comparison sheet: {sheet_out}")


if __name__ == "__main__":
    main()
