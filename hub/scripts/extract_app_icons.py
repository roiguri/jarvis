#!/usr/bin/env python3
"""Cut the app icons out of their source renders and write them into the Android tree.

The renders are 1024x1024 illustrations of an icon *sitting on a desk or a shelf* —
the icon itself is a cream card floating in the middle of a photographic background,
with a drop shadow. What ships is the card alone, on a clean alpha.

The card lands in the same place in every render, so the crop is a fixed box rather
than something detected per image. If a future batch of renders is composed
differently, this box is the first thing to check.

Paper tone is deliberately NOT normalised across the set: some cards are warmer, some
greyer, and some carry a drawn outline the others lack. That variation is in the
source art, and flattening it would make the icons look machine-made rather than
drawn.

Usage:
    python scripts/extract_app_icons.py <source-dir> [--out DIR]

Requires Pillow. Output is committed, so this only needs running when icons change.
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

from PIL import Image, ImageDraw

REPO_ROOT = Path(__file__).resolve().parent.parent
DEFAULT_OUT = REPO_ROOT / "android" / "app" / "src" / "main" / "res" / "drawable-xxxhdpi"

# The card's bounding box in the 1024x1024 source render.
CARD_BOX = (129, 128, 896, 896)

# Pulled in from each edge, because the box traces the card's outer edge and the render
# puts a drop shadow right there. Asymmetric, and that is the point: the renders light
# the card from the upper left, so the shadow pools along the bottom and a little down
# the right. Pull every edge in by the same 3px and the top comes out clean while the
# bottom corners keep a dark fringe. Bigger is not safer either — past about 20 at the
# bottom the mask starts biting into the card's own cream edge.
INSET_TOP = 3
INSET_RIGHT = 8
INSET_BOTTOM = 16
INSET_LEFT = 3

# The card's own corner radius, in source-render pixels. The mask is synthetic rather
# than keyed from the art: the rendered corners carry shadow and anti-aliased
# background, so cutting along them keeps the very pixels this exists to remove.
CORNER_RADIUS = 125

# The mask is drawn this many times oversized and averaged down. Drawn at final size,
# the corner arc stair-steps visibly at the sizes these are viewed at.
SUPERSAMPLE = 4

# Working size, then the size that ships. 288 is a 72dp tile at xxxhdpi exactly, and
# only that bucket is written: adding an app should cost one file, not one per density.
# Lower-density devices downscale this one.
MASTER_SIZE = 512
SHIP_SIZE = 288

# Pencil drawings on textured paper — soft gradients everywhere, which is what PNG
# handles worst and WebP handles best. Lossless would be seven times the bytes for a
# difference invisible at a tile's size.
WEBP_QUALITY = 90

PREFIX = "ic_app_"


def extract(source: Path):
    """Return the card from one render, squared, at MASTER_SIZE, on a rounded alpha."""
    left, top, right, bottom = CARD_BOX
    with Image.open(source) as render:
        card = render.convert("RGB").crop(
            (
                left + INSET_LEFT,
                top + INSET_TOP,
                right - INSET_RIGHT,
                bottom - INSET_BOTTOM,
            )
        )

    # Squared by taking the middle of the longer axis rather than by resizing to a
    # square, which would stretch the art — the box is not square to begin with and the
    # asymmetric inset widens the gap.
    width, height = card.size
    side = min(width, height)
    card = card.crop(
        (
            (width - side) // 2,
            (height - side) // 2,
            (width - side) // 2 + side,
            (height - side) // 2 + side,
        )
    ).resize((MASTER_SIZE, MASTER_SIZE), Image.LANCZOS)

    big = MASTER_SIZE * SUPERSAMPLE
    # CORNER_RADIUS is measured on the source render, so it has to be carried through
    # the same scaling the art went through to stay aligned with the drawn corner.
    radius = CORNER_RADIUS * big / side

    mask = Image.new("L", (big, big), 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, big - 1, big - 1), radius=radius, fill=255)
    mask = mask.resize((MASTER_SIZE, MASTER_SIZE), Image.LANCZOS)

    icon = card.convert("RGBA")
    icon.putalpha(mask)
    return icon


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("source", type=Path, help="directory of 1024x1024 source renders")
    parser.add_argument("--out", type=Path, default=DEFAULT_OUT, help="drawable directory")
    args = parser.parse_args()

    renders = sorted(args.source.glob("*.png"))
    if not renders:
        print(f"no *.png under {args.source}", file=sys.stderr)
        return 1

    args.out.mkdir(parents=True, exist_ok=True)
    for render in renders:
        icon = extract(render)
        target = args.out / f"{PREFIX}{render.stem}.webp"
        icon.resize((SHIP_SIZE, SHIP_SIZE), Image.LANCZOS).save(
            target, "WEBP", quality=WEBP_QUALITY, method=6
        )
        print(f"{render.name} -> {target.relative_to(REPO_ROOT)}")

    print(f"{len(renders)} icons at {SHIP_SIZE}px")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
