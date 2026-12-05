"""Build the README header and the 512 px store icon.

Header (docs/readme/<lang>/header.png, 1024x500): the ten skies of
tools/wallpapers/output/*.png as one continuous gradient, dawn on the left to
midnight on the right, with the app name and a short tagline in white.
Icon (docs/readme/icon-512.png): the adaptive icon (ic_launcher_background.xml
gradient + the sun of ic_launcher_foreground.xml), cropped to the 72 dp that
launchers show and given rounded corners like the Google Play icon.

Usage, from anywhere inside the repo:
    python tools/wallpapers/make_wallpapers.py      # only if the skies are missing
    python tools/readme/make_header.py --font path/to/Inter.ttf

The font must be a variable Inter (ExtraBold instance is used). Without --font
the script looks for tools/readme/Inter.ttf, then falls back to DejaVu Sans Bold.
Everything is deterministic (fixed grain seed).
"""
import argparse
import re
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageFont

ROOT = Path(__file__).resolve().parents[2]
SKIES = ROOT / "tools" / "wallpapers" / "output"
OUT = ROOT / "docs" / "readme"
RES = ROOT / "app" / "src" / "main" / "res"

W, H = 1024, 500
TITLE = "Sky Hours"
TAGLINES = {
    "en": "A sky that changes with the day",
    "es": "Un cielo que cambia con el día",
}


def srgb_to_linear(a):
    a = a / 255.0
    return np.where(a <= 0.04045, a / 12.92, ((a + 0.055) / 1.055) ** 2.4)


def linear_to_srgb(a):
    a = np.clip(a, 0.0, 1.0)
    return np.where(a <= 0.0031308, a * 12.92, 1.055 * a ** (1 / 2.4) - 0.055) * 255.0


def sky_columns():
    """One vertical colour strip (H x 3, linear light) per sky.

    Averages the left part of each wallpaper (x 5-30 %), away from the sun and
    moon, so the strip is a clean gradient.
    """
    files = sorted(p for p in SKIES.glob("[0-9][0-9]-*.png"))
    if len(files) != 10:
        raise SystemExit(
            f"expected 10 skies in {SKIES}, found {len(files)}; "
            "run tools/wallpapers/make_wallpapers.py first"
        )
    strips = []
    for f in files:
        im = Image.open(f).convert("RGB")
        w, h = im.size
        arr = srgb_to_linear(np.asarray(im, dtype=np.float32)[:, int(w * 0.05):int(w * 0.30), :])
        col = arr.mean(axis=1)  # (h, 3)
        # resample the strip to H rows by linear interpolation
        src = np.linspace(0, h - 1, H)
        lo = np.floor(src).astype(int)
        hi = np.minimum(lo + 1, h - 1)
        t = (src - lo)[:, None]
        strips.append(col[lo] * (1 - t) + col[hi] * t)
    return np.stack(strips, axis=0)  # (10, H, 3)


def smooth(t):
    return t * t * (3 - 2 * t)


def gradient():
    strips = sky_columns()
    n = strips.shape[0]
    # sky i is centred at x = (i + 0.5) / n; blend smoothly between neighbours
    xs = (np.arange(W) + 0.5) / W * n - 0.5
    lo = np.clip(np.floor(xs).astype(int), 0, n - 1)
    hi = np.clip(lo + 1, 0, n - 1)
    t = smooth(np.clip(xs - lo, 0, 1))[:, None, None]
    img = strips[lo] * (1 - t) + strips[hi] * t  # (W, H, 3)
    img = np.transpose(img, (1, 0, 2))  # (H, W, 3)
    # widen the transitions and tuck the whole thing a little towards navy so white text reads
    k = np.exp(-0.5 * (np.arange(-120, 121) / 45.0) ** 2)
    k /= k.sum()
    pad = np.pad(img, ((0, 0), (120, 120), (0, 0)), mode="edge")
    img = sum(k[i] * pad[:, i:i + W, :] for i in range(k.size))
    navy = srgb_to_linear(np.array([12.0, 16.0, 44.0]))
    img = img * 0.80 + navy * 0.20
    rng = np.random.default_rng(7)
    out = linear_to_srgb(img) + rng.normal(0.0, 0.9, (H, W, 1))  # fine mono grain, also dithers
    return Image.fromarray(np.clip(out + 0.5, 0, 255).astype(np.uint8))


def load_font(path, size):
    candidates = [path] if path else []
    candidates += [Path(__file__).resolve().parent / "Inter.ttf", "DejaVuSans-Bold.ttf"]
    for c in candidates:
        if not c:
            continue
        try:
            font = ImageFont.truetype(str(c), size)
        except OSError:
            continue
        try:
            font.set_variation_by_name("ExtraBold")
        except Exception:
            try:
                font.set_variation_by_axes([800])
            except Exception:
                pass
        return font
    raise SystemExit("no usable font; pass --font")


def draw_text(base, lang, font_path):
    title_font = load_font(font_path, 118)
    tag_font = load_font(font_path, 38)
    try:
        tag_font.set_variation_by_name("Medium")
    except Exception:
        pass
    tag = TAGLINES[lang]
    left = 72

    # soft shadow keeps white readable on the pale middle skies
    shadow = Image.new("L", (W, H), 0)
    sd = ImageDraw.Draw(shadow)
    tb = sd.textbbox((0, 0), TITLE, font=title_font)
    gb = sd.textbbox((0, 0), tag, font=tag_font)
    gap = 26
    block_h = (tb[3] - tb[1]) + gap + (gb[3] - gb[1])
    y0 = (H - block_h) // 2 - tb[1]
    y1 = y0 + tb[3] + gap - gb[1]
    sd.text((left, y0), TITLE, font=title_font, fill=255)
    sd.text((left, y1), tag, font=tag_font, fill=255)
    shadow = shadow.filter(ImageFilter.GaussianBlur(14)).point(lambda v: int(v * 0.45))
    dark = Image.new("RGB", (W, H), (10, 14, 40))
    base = Image.composite(dark, base, shadow)

    d = ImageDraw.Draw(base)
    d.text((left, y0), TITLE, font=title_font, fill=(255, 255, 255))
    d.text((left, y1), tag, font=tag_font, fill=(255, 255, 255))
    return base


def color_res(name):
    text = (RES / "values" / "colors.xml").read_text(encoding="utf-8")
    m = re.search(rf'<color name="{name}">#([0-9A-Fa-f]{{8}})</color>', text)
    if not m:
        raise SystemExit(f"colour {name} not found in colors.xml")
    v = m.group(1)
    return tuple(int(v[i:i + 2], 16) for i in (2, 4, 6))  # drop the alpha byte


def make_icon(size=512, ss=4):
    top, mid, bottom = (color_res(n) for n in
                        ("icon_background_top", "icon_background_mid", "icon_background_bottom"))
    sun = color_res("icon_sun")
    n = size * ss
    # adaptive icon: 108 dp canvas, launchers show the central 72 dp
    y = (np.arange(n) + 0.5) / n * 72 + 18  # dp
    t = y / 108.0
    xp = [0.0, 0.55, 1.0]
    col = np.stack([np.interp(t, xp, [top[k], mid[k], bottom[k]]) for k in range(3)], axis=1)  # (n, 3)
    img = np.repeat(col[:, None, :], n, axis=1)
    base = Image.fromarray(img.astype(np.uint8)).convert("RGBA")
    scale = n / 72.0
    cx, cy = (54 - 18) * scale, (60 - 18) * scale
    halo = Image.new("RGBA", (n, n), (0, 0, 0, 0))
    ImageDraw.Draw(halo).ellipse([cx - 26 * scale, cy - 26 * scale, cx + 26 * scale, cy + 26 * scale],
                                 fill=sun + (int(0.16 * 255),))
    base = Image.alpha_composite(base, halo)
    disc = Image.new("RGBA", (n, n), (0, 0, 0, 0))
    ImageDraw.Draw(disc).ellipse([cx - 15 * scale, cy - 15 * scale, cx + 15 * scale, cy + 15 * scale],
                                 fill=sun + (255,))
    base = Image.alpha_composite(base, disc)
    mask = Image.new("L", (n, n), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, n - 1, n - 1], radius=int(n * 0.22), fill=255)
    base.putalpha(mask)
    return base.resize((size, size), Image.LANCZOS)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--font", help="variable Inter .ttf (ExtraBold is used)")
    args = ap.parse_args()
    bg = gradient()
    for lang in TAGLINES:
        out = OUT / lang
        out.mkdir(parents=True, exist_ok=True)
        draw_text(bg.copy(), lang, args.font).save(out / "header.png", optimize=True)
        print("wrote", (out / "header.png").relative_to(ROOT))
    OUT.mkdir(parents=True, exist_ok=True)
    make_icon().save(OUT / "icon-512.png", optimize=True)
    print("wrote", (OUT / "icon-512.png").relative_to(ROOT))


if __name__ == "__main__":
    main()
