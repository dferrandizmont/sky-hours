"""Prints the "stars" table of celestial.json: a fixed, seeded star field.

Each row is [x, y, r, alpha]: x, y fractions of the image width/height, r the radius as a fraction
of the width, alpha the base opacity before the sky fades them. The table lives in both copies of
celestial.json (app/src/main/assets and tools/wallpapers) so the Kotlin renderer and make_wallpapers.py
draw the very same stars; this script only produced it (python make_stars.py, seed 20261204).
120 stars, denser towards the top, none closer than ~2 % of the width to another, none
inside the halo of the moon, a few a little bigger and brighter.
"""
import numpy as np

SEED = 20261204
N = 120
W, H = 1280.0, 2856.0
MOON = (0.639 * W, 0.200 * H, 0.049 * W)  # centre and radius in pixels (celestial.json)
MIN_SEP = 0.022 * W


def main():
    rng = np.random.default_rng(SEED)
    pts = []
    while len(pts) < N:
        x = rng.uniform(0.01, 0.99) * W
        y = (rng.uniform(0.0, 1.0) ** 1.35) * 0.985 * H + 0.005 * H
        if np.hypot(x - MOON[0], y - MOON[1]) < 3.3 * MOON[2]:
            continue
        if any(np.hypot(x - px, y - py) < MIN_SEP for px, py in pts):
            continue
        pts.append((x, y))
    rows = []
    for i, (x, y) in enumerate(pts):
        u = rng.uniform()
        if u < 0.04:
            r, a = rng.uniform(0.0012, 0.0016), rng.uniform(0.92, 1.0)
        elif u < 0.17:
            r, a = rng.uniform(0.0008, 0.0011), rng.uniform(0.75, 0.95)
        else:
            r, a = rng.uniform(0.0005, 0.0008), rng.uniform(0.5, 0.85)
        rows.append([round(x / W, 4), round(y / H, 4), round(r, 5), round(a, 3)])
    print('"list": [')
    for i in range(0, len(rows), 6):
        print("      " + ", ".join(str(r).replace(" ", "") for r in rows[i:i + 6]) + ("," if i + 6 < len(rows) else ""))
    print("    ]")


if __name__ == "__main__":
    main()
