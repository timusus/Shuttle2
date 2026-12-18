#!/usr/bin/env python3
"""Treats store-art covers before import: Gaussian blur, then fractal noise, then grain.

The treatment lowers takedown risk while keeping each cover's hue, so the app's dynamic colour
matches the untreated art. Defaults are the art direction's values; each step is a flag.

  treat-art.py [--in build/store-art/raw] [--out build/store-art/treated] [--sheet]
               [--blur 3] [--noise-opacity 0.07] [--noise-size 200] [--octaves 4] [--grain 0.035]

--sheet also writes check/compare/<id>.jpg (before | after at 600 px, and both at 96 px) and
contact sheets next to the output directory, for checking at lift and thumbnail scale.
Needs Pillow and numpy (README: the venv under build/).
"""

import argparse
import sys
from pathlib import Path

import numpy as np
from PIL import Image, ImageFilter

SIZE = 1200
REPO = Path(__file__).resolve().parents[2]


def value_noise(size: int, cell: float, rng: np.random.Generator) -> np.ndarray:
    """Smooth value noise in [-1, 1]: a random lattice every `cell` px, interpolated with smoothstep."""
    n = int(np.ceil(size / cell)) + 2
    lattice = rng.uniform(-1.0, 1.0, (n, n))
    coords = np.arange(size) / cell
    i = coords.astype(int)
    f = coords - i
    f = f * f * (3 - 2 * f)
    y0, x0 = i[:, None], i[None, :]
    fy, fx = f[:, None], f[None, :]
    top = lattice[y0, x0] * (1 - fx) + lattice[y0, x0 + 1] * fx
    bottom = lattice[y0 + 1, x0] * (1 - fx) + lattice[y0 + 1, x0 + 1] * fx
    return top * (1 - fy) + bottom * fy


def fractal_noise(size: int, base: float, octaves: int, rng: np.random.Generator) -> np.ndarray:
    """Sum of octaves (halving feature size, halving amplitude), normalised to [0, 1]."""
    total = np.zeros((size, size))
    amplitude, cell, norm = 1.0, base, 0.0
    for _ in range(octaves):
        total += amplitude * value_noise(size, max(cell, 2.0), rng)
        norm += amplitude
        amplitude /= 2
        cell /= 2
    total /= norm
    lo, hi = total.min(), total.max()
    return (total - lo) / (hi - lo)


def soft_light(base: np.ndarray, blend: np.ndarray) -> np.ndarray:
    """The W3C soft-light blend of a grey layer `blend` over `base`, both in [0, 1]."""
    d = np.where(base <= 0.25, ((16 * base - 12) * base + 4) * base, np.sqrt(base))
    return np.where(
        blend <= 0.5,
        base - (1 - 2 * blend) * base * (1 - base),
        base + (2 * blend - 1) * (d - base),
    )


def treat(img: Image.Image, args, seed: int) -> Image.Image:
    rng = np.random.default_rng(seed)
    img = img.convert("RGB")
    if img.size != (SIZE, SIZE):
        img = img.resize((SIZE, SIZE), Image.LANCZOS)
    img = img.filter(ImageFilter.GaussianBlur(args.blur))
    rgb = np.asarray(img, dtype=np.float64) / 255.0

    # Luminance-only: the noise is one grey layer applied equally to R, G and B.
    noise = fractal_noise(SIZE, args.noise_size, args.octaves, rng)[..., None]
    rgb = rgb + args.noise_opacity * (soft_light(rgb, noise) - rgb)

    grain = rng.normal(0.0, args.grain, (SIZE, SIZE))[..., None]
    rgb = np.clip(rgb + grain, 0.0, 1.0)
    return Image.fromarray((rgb * 255 + 0.5).astype(np.uint8))


def compare(before: Image.Image, after: Image.Image) -> Image.Image:
    big, thumb = 600, 96
    sheet = Image.new("RGB", (big * 2 + 30, big + thumb + 30), "white")
    sheet.paste(before.convert("RGB").resize((big, big), Image.LANCZOS), (0, 0))
    sheet.paste(after.resize((big, big), Image.LANCZOS), (big + 30, 0))
    sheet.paste(before.convert("RGB").resize((thumb, thumb), Image.LANCZOS), (0, big + 15))
    sheet.paste(after.resize((thumb, thumb), Image.LANCZOS), (big + 30, big + 15))
    return sheet


def contact_sheet(paths: list[Path], out: Path) -> None:
    tile, cols = 200, 8
    rows = (len(paths) + cols - 1) // cols
    sheet = Image.new("RGB", (cols * tile, rows * tile), "white")
    for n, p in enumerate(paths):
        sheet.paste(Image.open(p).convert("RGB").resize((tile, tile)), ((n % cols) * tile, (n // cols) * tile))
    sheet.save(out, quality=85)


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--in", dest="src", type=Path, default=REPO / "build/store-art/raw")
    ap.add_argument("--out", type=Path, default=REPO / "build/store-art/treated")
    ap.add_argument("--blur", type=float, default=3.0, help="Gaussian sigma in px (2-4)")
    ap.add_argument("--noise-opacity", type=float, default=0.07, help="soft-light opacity (0.06-0.08, cap 0.10)")
    ap.add_argument("--noise-size", type=float, default=200.0, help="base feature size in px")
    ap.add_argument("--octaves", type=int, default=4)
    ap.add_argument("--grain", type=float, default=0.035, help="monochrome grain sigma (0.03-0.04, cap 0.05)")
    ap.add_argument("--quality", type=int, default=90)
    ap.add_argument("--sheet", action="store_true", help="also write before/after pairs and a contact sheet")
    args = ap.parse_args()
    if args.noise_opacity > 0.10 or args.grain > 0.05:
        ap.error("noise opacity is capped at 0.10 and grain at 0.05 by the art direction")

    sources = sorted(p for p in args.src.iterdir() if p.suffix.lower() in (".jpg", ".jpeg", ".png"))
    if not sources:
        print(f"treat-art: no covers in {args.src}", file=sys.stderr)
        return 1
    args.out.mkdir(parents=True, exist_ok=True)
    if args.sheet:
        check = args.out.parent / "check"
        (check / "compare").mkdir(parents=True, exist_ok=True)
    written = []
    for n, src in enumerate(sources):
        before = Image.open(src)
        # Seeded per file name, so a re-run reproduces the same grain.
        seed = sum(src.stem.encode()) * 7919 + len(src.stem)
        after = treat(before, args, seed)
        dest = args.out / f"{src.stem}.jpg"
        after.save(dest, quality=args.quality)
        written.append(dest)
        if args.sheet:
            compare(before, after).save(check / "compare" / f"{src.stem}.jpg", quality=88)
    if args.sheet:
        contact_sheet(sources, check / "contact-sheet-raw.jpg")
        contact_sheet(written, check / "contact-sheet.jpg")
    print(f"treat-art: {len(written)} covers -> {args.out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
