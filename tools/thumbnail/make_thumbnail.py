"""Wallpaper picker thumbnail: one day left to right (the ten skies blended in linear light).

Usage: python make_thumbnail.py  -> app/src/main/res/drawable-nodpi/wallpaper_thumbnail.png
"""
import json
from pathlib import Path

import numpy as np
from PIL import Image

ROOT = Path(__file__).resolve().parents[2]
pal = json.loads((ROOT / "app/src/main/assets/sky-hours.json").read_text(encoding="utf-8"))
skies = sorted(pal["skies"], key=lambda s: s["order"])
stops = np.array(pal["stops"]) / 100.0


def lin(c):
    c = np.array([int(c[i:i + 2], 16) for i in (1, 3, 5)]) / 255.0
    return np.where(c <= 0.04045, c / 12.92, ((c + 0.055) / 1.055) ** 2.4)


def srgb(c):
    c = np.clip(c, 0, 1)
    return np.where(c <= 0.0031308, c * 12.92, 1.055 * c ** (1 / 2.4) - 0.055)


W, H = 288, 512
times = [int(s["time"][:2]) * 60 + int(s["time"][3:]) for s in skies]
cols = np.array([[lin(c) for c in s["colors"]] for s in skies])  # (10, 4, 3)
rng = np.random.default_rng(7)
img = np.zeros((H, W, 3))
t = (np.arange(H) + 0.5) / H
for x in range(W):
    # Sort the ten skies on the strip by order, evenly spread over the width.
    f = x / (W - 1) * (len(skies) - 1)
    i = min(int(f), len(skies) - 2)
    m = f - i
    mix = cols[i] * (1 - m) + cols[i + 1] * m  # (4, 3)
    col = np.stack([np.interp(t, stops, mix[:, k]) for k in range(3)], 1)
    img[:, x, :] = srgb(col)
img = np.rint(img * 255 + rng.standard_normal((H, W, 1)) * 0.8)
out = ROOT / "app/src/main/res/drawable-nodpi/wallpaper_thumbnail.png"
Image.fromarray(np.clip(img, 0, 255).astype(np.uint8)).save(out, optimize=True)
print("wrote", out, out.stat().st_size, "bytes")
