"""Generate the ten sky_hours wallpapers (gradient + optional sun/moon) and a contact sheet.

Gradient: a monotone cubic through 4 stops from sky-hours.json (0/33/67/100 %, top to bottom)
in linear light, sampled at the same 64 positions as Android. Stars (night skies only):
the fixed field of celestial.json "stars". Sun: soft disc + gaussian halo from celestial.json. Moon: the same
halo scaled by the lit fraction, faint earthshine on the whole disc and the lit part cut by
the terminator ellipse (always the waxing crescent of celestial.json "moon_phase" here).
Output: 8-bit sRGB PNG (no alpha) with fine monochrome gaussian grain that also acts
as dither (fixed seed, reproducible).
"""
import argparse
import json
import struct
from pathlib import Path

import numpy as np
from PIL import Image, ImageCms, ImageDraw, ImageFont

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
PALETTE = ROOT / "app" / "src" / "main" / "assets" / "sky-hours.json"
OUTPUT = HERE / "output"
GRADIENT_SAMPLES = 64
NEW_MOON_ILLUMINATION = 0.03


def srgb_profile():
    # LittleCMS stamps profiles with the current time; normalize the ICC creation date
    # so identical pixels produce identical PNG files on repeated runs.
    profile = bytearray(ImageCms.ImageCmsProfile(ImageCms.createProfile("sRGB")).tobytes())
    profile[24:36] = struct.pack(">6H", 2026, 12, 4, 0, 0, 0)
    return bytes(profile)


def hex_rgb(h):
    h = h.lstrip("#")
    return np.array([int(h[i:i + 2], 16) for i in (0, 2, 4)], np.float64) / 255.0


def srgb_to_lin(c):
    return np.where(c <= 0.04045, c / 12.92, ((c + 0.055) / 1.055) ** 2.4)


def lin_to_srgb(c):
    c = np.clip(c, 0.0, 1.0)
    return np.where(c <= 0.0031308, c * 12.92, 1.055 * c ** (1 / 2.4) - 0.055)


def _stop_positions(stops):
    error = "Palette stops must be four finite, strictly increasing positions"
    try:
        positions = np.asarray(stops, dtype=np.float64) / 100.0
    except (TypeError, ValueError, OverflowError) as exc:
        raise ValueError(error) from exc
    if (positions.shape != (4,) or not np.isfinite(positions).all()
            or not (positions[1:] > positions[:-1]).all()):
        raise ValueError(error)
    return positions


def _monotone_cubic(stops, values, positions):
    """Monotone Hermite interpolation per channel, as in SkyRenderer.buildStrip."""
    widths = np.diff(stops)
    slopes = np.diff(values, axis=0) / widths[:, None]
    tangents = np.zeros_like(values)
    tangents[0], tangents[-1] = slopes[0], slopes[-1]
    for i in range(1, len(stops) - 1):
        w1 = 2 * widths[i] + widths[i - 1]
        w2 = widths[i] + 2 * widths[i - 1]
        left, right = slopes[i - 1], slopes[i]
        same_sign = left * right > 0
        tangents[i, same_sign] = (w1 + w2) / (w1 / left[same_sign] + w2 / right[same_sign])

    seg = np.clip(np.searchsorted(stops, positions, side="left") - 1, 0, len(widths) - 1)
    u = np.clip((positions - stops[seg]) / widths[seg], 0, 1)[:, None]
    start, end = values[seg], values[seg + 1]
    blend = u * u * (3 - 2 * u)
    tangent_scale = widths[seg, None] * u * (1 - u)
    curve = start + blend * (end - start) + tangent_scale * ((1 - u) * tangents[seg] - u * tangents[seg + 1])
    return np.clip(curve, np.minimum(start, end), np.maximum(start, end))


def gradient(colors, stops, h, w):
    """Vertical gradient (angle 180) as float32 sRGB (h, w, 3) in 0..1."""
    st = _stop_positions(stops)
    t = (np.arange(h, dtype=np.float64) + 0.5) / h
    lin = srgb_to_lin(np.stack([hex_rgb(c) for c in colors]))
    samples = np.linspace(0, 1, GRADIENT_SAMPLES)
    strip = lin_to_srgb(_monotone_cubic(st, lin, samples))
    # Match the shader's interpolation in sRGB between the 64 samples.
    col = np.stack([np.interp(t, samples, channel) for channel in strip.T], axis=1).astype(np.float32)
    return np.broadcast_to(col[:, None, :], (h, w, 3)).copy()


def body_alpha(h, w, cfg, spec):
    """Alpha map of disc + halo, centred on spec (fractions of w / h)."""
    R = cfg["radius_w"] * w
    cx, cy = spec["x"] * w, spec["y"] * h
    # only compute inside the halo reach (~14 R) to keep it cheap
    reach = int(14 * R)
    y0, y1 = max(0, int(cy) - reach), min(h, int(cy) + reach)
    x0, x1 = max(0, int(cx) - reach), min(w, int(cx) + reach)
    yy, xx = np.mgrid[y0:y1, x0:x1].astype(np.float32)
    r = np.hypot(xx + 0.5 - cx, yy + 0.5 - cy) / R
    # soft disc: 0.5*erfc((r-1)/(sqrt2*sigma)) with a vectorised erf approximation
    z = (r - 1.0) / (cfg["edge_sigma"] * np.sqrt(2.0))
    disc = 0.5 * (1.0 - _erf(z))
    halo = np.zeros_like(r)
    for a, s in cfg["bodies"][spec["body"]]["halo"]:
        halo += a * np.exp(-(r ** 2) / (2 * s * s))
    a = disc + (1 - disc) * np.clip(halo, 0, 1)
    full = np.zeros((h, w), np.float32)
    full[y0:y1, x0:x1] = a
    return full


def _erf(x):
    # Abramowitz-Stegun 7.1.26, max error 1.5e-7
    s = np.sign(x)
    x = np.abs(x)
    t = 1.0 / (1.0 + 0.3275911 * x)
    y = 1 - (((((1.061405429 * t - 1.453152027) * t) + 1.421413741) * t - 0.284496736) * t + 0.254829592) * t * np.exp(-x * x)
    return s * y


def _gauss_kernel(sigma):
    n = int(np.ceil(4 * sigma))
    x = np.arange(-n, n + 1, dtype=np.float32)
    k = np.exp(-(x * x) / (2 * sigma * sigma))
    return k / k.sum()


def lit_alpha(R, sigma, k, lit_right, ss=4):
    """Alpha (n, n) of the lit part of the moon disc, n = 2*pad+1, centred, soft edge.

    Lit where x_signed >= R*(1-2k)*sqrt(1-(y/R)^2) inside the disc (x_signed = x if lit on the
    right, -x otherwise); the binary shape is supersampled ss times and blurred with a gaussian
    of sigma pixels (the same softness as the sun/moon disc edge).
    """
    pad = int(np.ceil(R + 4 * sigma)) + 2
    n = 2 * pad + 1
    N = n * ss
    c = (np.arange(N, dtype=np.float64) + 0.5) / ss - (pad + 0.5)  # pixel offsets from the centre
    X, Y = np.meshgrid(c, c)
    u, v = X / R, Y / R
    inside = u * u + v * v <= 1.0
    xs = u if lit_right else -u
    lit = inside & (xs >= (1.0 - 2.0 * k) * np.sqrt(np.clip(1.0 - v * v, 0.0, 1.0)))
    m = lit.astype(np.float32)
    ker = _gauss_kernel(sigma * ss)
    m = np.apply_along_axis(lambda a: np.convolve(a, ker, mode="same"), 0, m)
    m = np.apply_along_axis(lambda a: np.convolve(a, ker, mode="same"), 1, m)
    return m.reshape(n, ss, n, ss).mean((1, 3)), pad


def moon_composite(img, cfg, spec, k, lit_right):
    """Composite the phased moon over img (h, w, 3) sRGB float in place of the plain disc."""
    h, w = img.shape[:2]
    R = cfg["radius_w"] * w
    cx, cy = spec["x"] * w, spec["y"] * h
    body = cfg["bodies"]["moon"]
    col = hex_rgb(body["color"]).astype(np.float32)
    # (1) halo only, scaled by k
    reach = int(14 * R)
    y0, y1 = max(0, int(cy) - reach), min(h, int(cy) + reach)
    x0, x1 = max(0, int(cx) - reach), min(w, int(cx) + reach)
    yy, xx = np.mgrid[y0:y1, x0:x1].astype(np.float32)
    r = np.hypot(xx + 0.5 - cx, yy + 0.5 - cy) / R
    sub = img[y0:y1, x0:x1]
    if k >= NEW_MOON_ILLUMINATION:
        halo = np.zeros_like(r)
        for a, s in body["halo"]:
            halo += a * np.exp(-(r ** 2) / (2 * s * s))
        ha = (np.clip(halo, 0, 1) * k)[..., None]
        sub[...] = sub * (1 - ha) + col * ha
    # (2) earthshine: whole disc, soft edge, alpha earthshine*(1-k)
    ea = cfg["moon_phase"]["earthshine_alpha"] * (1 - k)
    disc = 0.5 * (1.0 - _erf((r - 1.0) / (cfg["edge_sigma"] * np.sqrt(2.0))))
    da = (disc * ea)[..., None]
    sub[...] = sub * (1 - da) + col * da
    # (3) the lit part
    if k >= NEW_MOON_ILLUMINATION:
        la, pad = lit_alpha(R, cfg["edge_sigma"] * R, k, lit_right)
        # integer pixel anchor: the disc centre is cx, cy (pixel centres at +0.5), pad+0.5 is the window centre
        ox, oy = int(round(cx - 0.5)) - pad, int(round(cy - 0.5)) - pad
        ys0, xs0 = max(0, oy), max(0, ox)
        ys1, xs1 = min(h, oy + la.shape[0]), min(w, ox + la.shape[1])
        a = la[ys0 - oy:ys1 - oy, xs0 - ox:xs1 - ox][..., None]
        reg = img[ys0:ys1, xs0:xs1]
        reg[...] = reg * (1 - a) + col * a
    return img


def smoothstep(e0, e1, x):
    t = min(max((x - e0) / (e1 - e0), 0.0), 1.0)
    return t * t * (3 - 2 * t)


def add_stars(img, cfg, elevation, ss=4):
    """Fixed star field of celestial.json "stars", before the sun/moon.

    Strength 1 - smoothstep(fade_to, fade_from, sun elevation); each star is also dimmed by the
    relative luminance of the sky behind it (the gradient row at its height). No twinkle.
    """
    st = cfg["stars"]
    strength = 1.0 - smoothstep(st["fade_to"], st["fade_from"], elevation)
    if strength < 0.002:
        return img
    h, w = img.shape[:2]
    col = hex_rgb(st["color"]).astype(np.float32)
    lin = srgb_to_lin(img[:, 0, :].astype(np.float64))
    lum = lin @ np.array([0.2126, 0.7152, 0.0722])
    for x, y, rw, alpha in st["list"]:
        cx, cy = x * w, y * h
        yy = min(max(int(cy), 0), h - 1)
        a = alpha * strength * (1.0 - smoothstep(st["dim_from"], st["dim_to"], lum[yy]))
        if a < 0.004:
            continue
        r = max(rw * w, st["min_radius_px"])
        x0, x1 = max(0, int(cx - r) - 1), min(w, int(cx + r) + 2)
        y0, y1 = max(0, int(cy - r) - 1), min(h, int(cy + r) + 2)
        if x0 >= x1 or y0 >= y1:
            continue
        sub = (np.arange(ss) + 0.5) / ss
        px = (np.arange(x0, x1)[:, None] + sub[None, :]).reshape(-1)
        py = (np.arange(y0, y1)[:, None] + sub[None, :]).reshape(-1)
        inside = ((px[None, :] - cx) ** 2 + (py[:, None] - cy) ** 2) <= r * r
        cov = inside.reshape(len(py) // ss, ss, len(px) // ss, ss).mean((1, 3)).astype(np.float32)
        al = (cov * a)[..., None]
        reg = img[y0:y1, x0:x1]
        reg[...] = reg * (1 - al) + col * al
    return img


def render_float(sky, stops, celestial, w, h, moon=None):
    """Noise-free float32 sRGB image (h, w, 3) in 0..1.

    moon = (lit fraction, lit on the right) overrides celestial.json "moon_phase" (previews).
    """
    img = gradient(sky["colors"], stops, h, w)
    add_stars(img, celestial, sky["sun"])
    spec = celestial["skies"].get(sky["id"])
    if spec and spec["body"] == "moon":
        mp = celestial["moon_phase"]
        k, right = moon if moon else (mp["static_illumination"], mp["static_lit_right"])
        return moon_composite(img, celestial, spec, k, right)
    if spec:
        a = body_alpha(h, w, celestial, spec)[..., None]
        c = hex_rgb(celestial["bodies"][spec["body"]]["color"]).astype(np.float32)
        img = img * (1 - a) + c * a
    return img


def render(sky, stops, celestial, w, h, grain, seed, moon=None):
    img = render_float(sky, stops, celestial, w, h, moon)
    rng = np.random.default_rng(seed)
    noise = rng.standard_normal((h, w), dtype=np.float32) * grain  # monochrome, per pixel
    out = np.rint(img * 255.0 + noise[..., None])
    return np.clip(out, 0, 255).astype(np.uint8)


def slug(name):
    return name.lower().replace(" ", "-")


def contact_sheet(files, skies, path, width=2400, cols=5):
    pad, label_h = 36, 54
    cell_w = (width - pad * (cols + 1)) // cols
    with Image.open(files[0]) as ref:
        cell_h = round(cell_w * ref.height / ref.width)
    rows = -(-len(files) // cols)
    H = pad + rows * (cell_h + label_h + pad)
    sheet = Image.new("RGB", (width, H), (18, 18, 20))
    d = ImageDraw.Draw(sheet)
    try:
        f1 = ImageFont.truetype("segoeui.ttf", 22)
        f2 = ImageFont.truetype("segoeui.ttf", 18)
    except OSError:
        f1 = f2 = ImageFont.load_default()
    for i, (f, sk) in enumerate(zip(files, skies)):
        x = pad + (i % cols) * (cell_w + pad)
        y = pad + (i // cols) * (cell_h + label_h + pad)
        with Image.open(f) as original:
            im = original.convert("RGB").resize((cell_w, cell_h), Image.LANCZOS)
        sheet.paste(im, (x, y))
        d.text((x, y + cell_h + 10), sk["time"], font=f1, fill=(235, 235, 238))
        d.text((x + 62, y + cell_h + 13), sk["name"], font=f2, fill=(150, 150, 158))
    sheet.save(path)


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--size", default="1280x2856", help="WxH in pixels (default 1280x2856, Pixel 10 Pro)")
    ap.add_argument("--palette", default=str(PALETTE))
    ap.add_argument("--celestial", default=str(HERE / "celestial.json"))
    ap.add_argument("--out", default=str(OUTPUT))
    ap.add_argument("--grain", type=float, default=1.2, help="grain sigma in 8-bit levels (default 1.2)")
    ap.add_argument("--seed", type=int, default=20261204)
    ap.add_argument("--only", help="comma-separated sky ids (e.g. sky-1204) to render")
    ap.add_argument("--no-sheet", action="store_true")
    ap.add_argument("--moon", help="write to moon-preview/: LIT[,left] overrides the moon phase (e.g. 0.5 or 0.2,left)")
    a = ap.parse_args()

    w, h = (int(v) for v in a.size.lower().split("x"))
    pal = json.loads(Path(a.palette).read_text(encoding="utf-8"))
    try:
        _stop_positions(pal.get("stops"))
    except ValueError as exc:
        ap.error(f"{a.palette}: {exc}")
    cel = json.loads(Path(a.celestial).read_text(encoding="utf-8"))
    out = Path(a.out)
    icc = srgb_profile()
    only = set(a.only.split(",")) if a.only else None
    moon = None
    if a.moon:
        parts = a.moon.split(",")
        moon = (float(parts[0]), not (len(parts) > 1 and parts[1] == "left"))
        out = out / "moon-preview"
    out.mkdir(parents=True, exist_ok=True)

    files, skies = [], []
    for sk in sorted(pal["skies"], key=lambda s: s["order"]):
        name = f"{sk['order']:02d}-{sk['time'].replace(':', '')}-{slug(sk['name'])}.png"
        path = out / name
        skies.append(sk)
        files.append(path)
        if only and sk["id"] not in only:
            continue
        arr = render(sk, pal["stops"], cel, w, h, a.grain, a.seed + sk["order"], moon)
        Image.fromarray(arr).save(path, icc_profile=icc, optimize=True)
        print("wrote", path)
    if not a.no_sheet and all(f.exists() for f in files):
        contact_sheet(files, skies, out / "contact-sheet.png")
        print("wrote", out / "contact-sheet.png")


if __name__ == "__main__":
    main()
