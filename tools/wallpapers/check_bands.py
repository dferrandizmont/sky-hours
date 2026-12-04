"""Banding check for the generated wallpapers.

For a clean strip of columns (left margin, away from sun/moon) it reports, per image:
  distinct   distinct 8-bit values in one column (per channel, min over RGB)
  run        longest run of identical consecutive values down one column (rows)
  ctrl_run   same for the same gradient rounded WITHOUT grain (the banded control)
  bias       max |row-wise mean error| of image vs the float gradient, averaged over the strip
             (near 0 = the grain dithers the sub-level gradient faithfully)
  std        std of (image - float gradient): should be ~ grain sigma, no structure
Also writes zoom crops (400x400, contrast stretched x16 around the local mean) to --zoom-dir.
"""
import argparse
import json
from pathlib import Path

import numpy as np
from PIL import Image

import make_wallpapers as mw


def longest_run(col):
    ch = np.flatnonzero(np.diff(col) != 0)
    edges = np.concatenate([[-1], ch, [len(col) - 1]])
    return int(np.diff(edges).max())


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", default=str(mw.DESIGN / "wallpapers" / "pixel10pro"))
    ap.add_argument("--palette", default=str(mw.DESIGN / "sky-hours.json"))
    ap.add_argument("--celestial", default=str(mw.HERE / "celestial.json"))
    ap.add_argument("--zoom-dir", default=None)
    a = ap.parse_args()
    pal = json.loads(Path(a.palette).read_text(encoding="utf-8"))
    cel = json.loads(Path(a.celestial).read_text(encoding="utf-8"))
    for sk in sorted(pal["skies"], key=lambda s: s["order"]):
        f = Path(a.dir) / f"{sk['order']:02d}-{sk['time'].replace(':', '')}-{mw.slug(sk['name'])}.png"
        im = np.asarray(Image.open(f).convert("RGB")).astype(np.float64)
        h, w, _ = im.shape
        ideal = mw.gradient(sk["colors"], pal["stops"], h, 1)[:, 0, :].astype(np.float64) * 255
        x0, x1 = int(.02 * w), int(.12 * w)
        # noise-free float render (gradient + sun/moon halo tail) as ground truth
        full = mw.render_float(sk, pal["stops"], cel, w, h).astype(np.float64) * 255
        err = im[:, x0:x1, :] - full[:, x0:x1, :]
        col = im[:, (x0 + x1) // 2, :].astype(int)
        ctrl = np.rint(ideal).astype(int)
        distinct = min(len(np.unique(col[:, k])) for k in range(3))
        run = max(longest_run(col[:, k]) for k in range(3))
        ctrl_run = max(longest_run(ctrl[:, k]) for k in range(3))
        bias = np.abs(err.mean(1)).max()
        print(f"{sk['order']:02d} {sk['name']:<20} distinct={distinct:3d} run={run:3d} ctrl_run={ctrl_run:3d} bias={bias:.2f} std={err.std():.2f}")
        if a.zoom_dir:
            Path(a.zoom_dir).mkdir(parents=True, exist_ok=True)
            # crop where the gradient is slowest-changing (longest control band)
            k = int(np.argmax([longest_run(ctrl[:, c]) for c in range(3)]))
            ch = np.flatnonzero(np.diff(ctrl[:, k]) != 0)
            edges = np.concatenate([[-1], ch, [h - 1]])
            j = int(np.argmax(np.diff(edges)))
            yc = int((edges[j] + edges[j + 1]) // 2)
            y0 = min(max(0, yc - 200), h - 400)
            crop = im[y0:y0 + 400, x0:x0 + 400, :]
            crop = np.clip((crop - crop.mean((0, 1))) * 16 + 128, 0, 255).astype(np.uint8)
            Image.fromarray(crop).save(Path(a.zoom_dir) / f"zoom-{sk['order']:02d}.png")


if __name__ == "__main__":
    main()
