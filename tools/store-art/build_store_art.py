"""Sky Hours store art: Play icon 512x512 + feature graphic 1024x500, built from the app's own assets.

Run: python tools/store-art/build_store_art.py   (needs Pillow + numpy; the wordmark font is in tools/store-art/fonts/)

Icon: ic_launcher_background.xml (gradient) + ic_launcher_foreground.xml (two circles) read and
rasterised at full bleed, no mask. Feature graphic: one horizontal gradient through the ten skies of
sky-hours.json (dawn at the left, midnight at the right, OKLab), a crisp sun and crescent moon in the
colours of celestial.json, the wordmark "Sky Hours" in Archivo (the website's typeface). Writes docs/store/art/ and copies into fastlane/metadata/android/*/images/.
"""
import argparse
import importlib.util
import json
import re
import shutil
import xml.etree.ElementTree as ET
from pathlib import Path

import numpy as np
from PIL import Image, ImageCms, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[2]
RES = ROOT / "app/src/main/res"
ASSETS = ROOT / "app/src/main/assets"
OUT = ROOT / "docs/store/art"
LOCALES = ["es-ES", "en-US"]
# Archivo variable (SIL OFL 1.1, licence next to it): the same file the website uses for its wordmark and hero
FONT = Path(__file__).resolve().parent / "fonts/archivo_variable.ttf"
ANDROID = "{http://schemas.android.com/apk/res/android}"
AAPT = "{http://schemas.android.com/aapt}"

# reuse the wallpaper generator's colour helpers (hex, sRGB transfer)
_spec = importlib.util.spec_from_file_location("make_wallpapers", ROOT / "tools/wallpapers/make_wallpapers.py")
mw = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(mw)


# ---------------------------------------------------------------- icon

def color_resources():
    root = ET.parse(RES / "values/colors.xml").getroot()
    return {c.get("name"): c.text.strip() for c in root.iter("color")}


def resolve(value, colors):
    value = value.strip()
    if value.startswith("@color/"):
        value = colors[value[7:]]
    value = value.lstrip("#")
    if len(value) == 8:  # AARRGGBB
        return np.array([int(value[i:i + 2], 16) for i in (2, 4, 6)], np.float64) / 255.0, int(value[:2], 16) / 255.0
    return np.array([int(value[i:i + 2], 16) for i in (0, 2, 4)], np.float64) / 255.0, 1.0


def parse_circle(path_data):
    """'M54,60m-26,0a26,26 0,1 1,52 0a26,26 0,1 1,-52 0' -> (cx, cy, r)."""
    nums = [float(n) for n in re.findall(r"-?\d+\.?\d*", path_data)]
    return nums[0], nums[1], abs(nums[2])  # centre from M, radius from the relative m


def render_icon(size=512, ss=4):
    colors = color_resources()
    bg = ET.parse(RES / "drawable/ic_launcher_background.xml").getroot()
    fg = ET.parse(RES / "drawable/ic_launcher_foreground.xml").getroot()
    vp = float(bg.get(ANDROID + "viewportWidth"))
    n = size * ss
    px = (np.arange(n) + 0.5) / n * vp
    X, Y = np.meshgrid(px, px)
    # background: linear gradient (startY..endY), items interpolated in gamma space like Android
    grad = bg.find(f".//{AAPT}attr/gradient")
    y0, y1 = float(grad.get(ANDROID + "startY")), float(grad.get(ANDROID + "endY"))
    items = [(float(i.get(ANDROID + "offset")), resolve(i.get(ANDROID + "color"), colors)[0]) for i in grad.findall("item")]
    t = np.clip((Y - y0) / (y1 - y0), 0, 1)
    offs = [o for o, _ in items]
    img = np.stack([np.interp(t, offs, [c[k] for _, c in items]) for k in range(3)], -1)
    # foreground circles, painted in order with their fill alpha
    for p in fg.findall("path"):
        col, a0 = resolve(p.get(ANDROID + "fillColor"), colors)
        alpha = float(p.get(ANDROID + "fillAlpha", 1.0)) * a0
        cx, cy, r = parse_circle(p.get(ANDROID + "pathData"))
        m = (((X - cx) ** 2 + (Y - cy) ** 2) <= r * r).astype(np.float64)[..., None] * alpha
        img = img * (1 - m) + col * m
    img = img.reshape(size, ss, size, ss, 3).mean((1, 3))
    return Image.fromarray(np.clip(np.rint(img * 255), 0, 255).astype(np.uint8), "RGB")


# ---------------------------------------------------------------- feature graphic

W, H = 1024, 500
SS = 4  # supersampling of the shapes and the wordmark
INK_LIGHT = "#FFFBF0"  # the app's sun colour (celestial.json), also the light ink
WORDMARK = dict(text="Sky Hours", size=72, tracking=-0.035, weight=800, width=118, centre=(512, 290))  # as the web hero
SUN = dict(x=455.0, y=134.0, r=19.0)  # above the wordmark, on the High Noon column
MOON = dict(x=944.0, y=134.0, r=19.0, lit=0.30)  # Midnight column, waxing crescent lit on the right


_M1 = np.array([[0.4122214708, 0.5363325363, 0.0514459929], [0.2119034982, 0.6806995451, 0.1073969566], [0.0883024619, 0.2817188376, 0.6299787005]])
_M2 = np.array([[0.2104542553, 0.7936177850, -0.0040720468], [1.9779984951, -2.4285922050, 0.4505937099], [0.0259040371, 0.7827717662, -0.8086757660]])


def lin_to_oklab(c):
    lms = np.cbrt(c @ _M1.T)
    return lms @ _M2.T


def oklab_to_lin(c):
    lms = (c @ np.linalg.inv(_M2).T) ** 3
    return lms @ np.linalg.inv(_M1).T


def hex_oklab(h):
    return lin_to_oklab(mw.srgb_to_lin(mw.hex_rgb(h).astype(np.float64)))


def oklab_srgb(c):
    return mw.lin_to_srgb(np.clip(oklab_to_lin(c), 0, 1))


def sky_colours(pal):
    """One colour per sky, in order: the colour at mid-height of that wallpaper, i.e. the OKLab midpoint of its two
    inner stops (33 % and 67 %). The top stop is nearly the same dark blue in half the skies and the bottom stop is
    the horizon glow only; the middle is what the screen mostly shows and where the ten skies differ most."""
    skies = sorted(pal["skies"], key=lambda s: s["order"])
    return skies, np.stack([(hex_oklab(s["colors"][1]) + hex_oklab(s["colors"][2])) / 2 for s in skies])


def sky_row(cols):
    """(W, 3) sRGB float: the ten colours evenly spaced from the left edge to the right edge, joined in OKLab by a
    Catmull-Rom spline (ends clamped): continuous slope through every sky colour, so no sky shows as a band."""
    n = len(cols)
    p = (np.arange(W) + 0.5) / W * (n - 1)
    i = np.minimum(np.floor(p).astype(int), n - 2)
    t = (p - i)[:, None]
    P = lambda k: cols[np.clip(k, 0, n - 1)]
    p0, p1, p2, p3 = P(i - 1), P(i), P(i + 1), P(i + 2)
    row = 0.5 * (2 * p1 + (p2 - p0) * t + (2 * p0 - 5 * p1 + 4 * p2 - p3) * t ** 2 + (3 * p1 - p0 - 3 * p2 + p3) * t ** 3)
    # a light low-pass (sigma = a quarter of the distance between two skies, edges replicated) melts the fastest
    # turns (Morning Haze -> High Noon) so the eye reads one gradient, not stripes
    sigma = W / (n - 1) * 0.25
    r = int(3 * sigma)
    k = np.exp(-0.5 * (np.arange(-r, r + 1) / sigma) ** 2)
    row = np.stack([np.convolve(np.pad(row[:, c], r, mode="edge"), k / k.sum(), mode="valid") for c in range(3)], -1)
    return oklab_srgb(row)


def over(img, colour, alpha):
    return img * (1 - alpha[..., None]) + np.asarray(colour, np.float64) * alpha[..., None]


def shape_alpha(fn):
    """Coverage (H, W) of an implicit shape fn(X, Y) -> bool, box-filtered from SS x SS samples per pixel: a hard edge
    one pixel wide, nothing softer."""
    X, Y = np.meshgrid((np.arange(W * SS) + 0.5) / SS, (np.arange(H * SS) + 0.5) / SS)
    return fn(X, Y).astype(np.float64).reshape(H, SS, W, SS).mean((1, 3))


def glow(cx, cy, r, strength, reach):
    """A faint halo that starts at the disc edge and is gone at `reach` radii; the disc itself is drawn on top, crisp."""
    X, Y = np.meshgrid(np.arange(W) + 0.5, np.arange(H) + 0.5)
    d = np.hypot(X - cx, Y - cy) / r
    return strength * np.clip((reach - d) / (reach - 1), 0, 1) ** 3


def wordmark_alpha(font):
    """Coverage (H, W) of the wordmark, centred on WORDMARK['centre'] by its ink box. Drawn at SS x with the font's own
    kerning (prefix advances) plus tracking in em."""
    wm = WORDMARK
    f = ImageFont.truetype(str(font), wm["size"] * SS)
    axes = {"Weight": wm["weight"], "Width": wm["width"]}
    try:
        f.set_variation_by_axes([axes.get(a["name"].decode(), a["default"]) for a in f.get_variation_axes()])
    except OSError:
        pass  # a static font passed with --font
    text, track = wm["text"], wm["tracking"] * wm["size"] * SS
    pad = wm["size"] * SS
    canvas = Image.new("L", (W * SS, H * SS), 0)
    tmp = Image.new("L", (int(f.getlength(text) + track * len(text)) + 2 * pad, 3 * pad), 0)
    d = ImageDraw.Draw(tmp)
    for k, ch in enumerate(text):
        d.text((pad + f.getlength(text[:k]) + track * k, pad), ch, font=f, fill=255)
    x0, y0, x1, y1 = tmp.getbbox()
    cx, cy = wm["centre"]
    canvas.paste(tmp.crop((x0, y0, x1, y1)), (round(cx * SS - (x1 - x0) / 2), round(cy * SS - (y1 - y0) / 2)))
    return np.asarray(canvas, np.float64).reshape(H, SS, W, SS).mean((1, 3)) / 255.0


def render_feature(font):
    pal = json.loads((ASSETS / "sky-hours.json").read_text(encoding="utf-8"))
    cel = json.loads((ASSETS / "celestial.json").read_text(encoding="utf-8"))
    skies, cols = sky_colours(pal)
    for s, c in zip(skies, cols):
        print(f"  {s['name']:<18} #" + "".join(f"{int(round(v * 255)):02X}" for v in oklab_srgb(c)))
    img = np.repeat(sky_row(cols)[None], H, axis=0)  # the same row on every line: no vertical variation at all

    light = mw.hex_rgb(INK_LIGHT).astype(np.float64)
    ink = mw.hex_rgb(pal["skies"][-1]["colors"][1]).astype(np.float64)  # Midnight, the darkest sky: the dark ink

    # sun: a hard disc in the app's sun colour, a barely-there halo outside its edge
    s = SUN
    img = over(img, light, glow(s["x"], s["y"], s["r"], 0.16, 3.2))
    img = over(img, light, shape_alpha(lambda X, Y: (X - s["x"]) ** 2 + (Y - s["y"]) ** 2 <= s["r"] ** 2))

    # moon: waxing crescent, lit on the right; the disc cut by the terminator ellipse (same rule as celestial.json)
    m = MOON
    k = m["lit"]

    def crescent(X, Y):
        dx, dy = X - m["x"], Y - m["y"]
        inside = dx * dx + dy * dy <= m["r"] ** 2
        return inside & (dx >= (1 - 2 * k) * np.sqrt(np.clip(m["r"] ** 2 - dy * dy, 0, None)))

    img = over(img, mw.hex_rgb(cel["bodies"]["moon"]["color"]).astype(np.float64), shape_alpha(crescent))

    # wordmark: Midnight ink over the daylight skies, no shadow
    img = over(img, ink, wordmark_alpha(font))
    return img


def to_png(arr, seed=20261204):
    """8-bit with triangular dither of +-1 code value, so the long gradient does not band."""
    rng = np.random.default_rng(seed)
    noise = rng.random(arr.shape[:2] + (1,)) - rng.random(arr.shape[:2] + (1,))
    out = np.clip(np.floor(arr * 255.0 + 0.5 + noise), 0, 255).astype(np.uint8)
    return Image.fromarray(out)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--font", help="path to another wordmark font (default: tools/store-art/fonts/archivo_variable.ttf)")
    ap.add_argument("--no-copy", action="store_true", help="skip copying into fastlane/")
    ap.add_argument("--only", choices=["icon", "feature"])
    a = ap.parse_args()
    OUT.mkdir(parents=True, exist_ok=True)
    icc = ImageCms.ImageCmsProfile(ImageCms.createProfile("sRGB")).tobytes()
    made = {}
    if a.only in (None, "icon"):
        icon = render_icon().convert("RGBA")  # Play asks for a 32-bit PNG; fully opaque, full bleed
        icon.save(OUT / "icon-512.png", icc_profile=icc, optimize=True)
        made["icon.png"] = OUT / "icon-512.png"
    if a.only in (None, "feature"):
        feat = to_png(render_feature(Path(a.font) if a.font else FONT))
        feat.save(OUT / "feature-graphic.png", icc_profile=icc, optimize=True)
        made["featureGraphic.png"] = OUT / "feature-graphic.png"
    if not a.no_copy:
        for loc in LOCALES:
            d = ROOT / "fastlane/metadata/android" / loc / "images"
            d.mkdir(parents=True, exist_ok=True)
            for name, src in made.items():
                shutil.copyfile(src, d / name)
    for name, src in made.items():
        im = Image.open(src)
        print(name, im.size, im.mode, src.stat().st_size, "bytes")


if __name__ == "__main__":
    main()
