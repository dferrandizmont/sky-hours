# sky_hours wallpapers

Ten gradient-only wallpapers (one per sky in `app/src/main/assets/sky-hours.json`),
with a sun or moon only in the skies where the reference captures show one, at the same
relative position and size. No text, hex values or frames.

## Regenerate

```
python make_wallpapers.py                      # 1280x2856 -> tools/wallpapers/output/
python make_wallpapers.py --size 1344x2992     # other resolution (WxH)
python make_wallpapers.py --only sky-1204      # one sky (skips the contact sheet)
python check_bands.py --zoom-dir <dir>         # banding report + 16x contrast crops
```

Requires `python` with Pillow and numpy. Options: `--out`, `--palette`, `--celestial`,
`--grain` (sigma in 8-bit levels, default 1.2), `--seed` (default 20261204).

## How it works

- Gradient: 4 stops from the JSON (0/33/67/100 %, top to bottom over the full height),
  interpolated in linear light, float32. Best fit to the references among sRGB, linear and OKLab.
- Sun/moon: soft disc (radius 4.9 % of the width, edge sigma 0.06 R) plus two-gaussian halo,
  alpha-blended in sRGB space toward a warm (sun) or cool (moon) white. Positions and halo
  were measured on the reference JPGs and live in `celestial.json` (x, y as fractions of
  width / height; radius as a fraction of width, so it scales with the resolution).
- Quantisation: monochrome per-pixel gaussian grain (sigma 1.2 levels, fixed seed) added
  before rounding to 8 bit, so it also dithers the sub-level gradient (no banding). PNG is RGB
  (no alpha) with an embedded sRGB profile.
- Contact sheet: 2x5, 2400 px wide, minimal "time name" caption under each.
