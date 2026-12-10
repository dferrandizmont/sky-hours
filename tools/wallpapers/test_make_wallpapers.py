import contextlib
import io
import json
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import numpy as np

import make_wallpapers as wallpapers


class GradientTest(unittest.TestCase):
    def test_srgb_profile_normalizes_creation_time(self):
        profile = wallpapers.srgb_profile()
        self.assertEqual(profile[24:36], bytes.fromhex("07ea000c0004000000000000"))
        wallpapers.ImageCms.ImageCmsProfile(io.BytesIO(profile))
        self.assertEqual(profile, wallpapers.srgb_profile())

    def test_gradient_rejects_invalid_stop_positions(self):
        colors = ["#000000", "#777777", "#AAAAAA", "#FFFFFF"]
        for stops in ([0, 33, 100], [0, 33, 33, 100], [0, 67, 33, 100],
                      [0, np.nan, 67, 100], [0, 33, 67, np.inf]):
            with self.subTest(stops=stops):
                with self.assertRaisesRegex(ValueError, "four finite, strictly increasing positions"):
                    wallpapers.gradient(colors, stops, 4, 1)

    def test_cli_rejects_an_invalid_palette_before_writing_output(self):
        with tempfile.TemporaryDirectory() as directory:
            palette = Path(directory) / "invalid.json"
            palette.write_text(json.dumps({"stops": [0, 33, 33, 100], "skies": []}), encoding="utf-8")
            output = Path(directory) / "output"
            args = ["make_wallpapers.py", "--palette", str(palette), "--out", str(output)]
            stderr = io.StringIO()
            with patch.object(sys, "argv", args), contextlib.redirect_stderr(stderr):
                with self.assertRaises(SystemExit) as exc:
                    wallpapers.main()
            self.assertEqual(exc.exception.code, 2)
            self.assertIn("invalid.json: Palette stops must be four finite, strictly increasing positions", stderr.getvalue())
            self.assertFalse(output.exists())

    def test_cubic_preserves_stops_and_monotonicity_per_channel(self):
        stops = np.array([0, 0.33, 0.67, 1])
        values = np.array([[0.1, 0.8, 0.2], [0.2, 0.5, 0.2], [0.9, 0.5, 0.8], [0.7, 0.1, 0.8]])
        for i in range(len(stops) - 1):
            positions = np.linspace(stops[i], stops[i + 1], 101)
            curve = wallpapers._monotone_cubic(stops, values, positions)
            np.testing.assert_allclose(curve[[0, -1]], values[i:i + 2])
            delta = values[i + 1] - values[i]
            steps = np.diff(curve, axis=0)
            self.assertTrue(np.all(steps * np.sign(delta) >= 0))
            np.testing.assert_array_equal(steps[:, delta == 0], 0)
        self.assertNotAlmostEqual(wallpapers._monotone_cubic(stops, values, np.array([0.165]))[0, 0], 0.15)


class MoonPreviewTest(unittest.TestCase):
    assets = Path(__file__).resolve().parents[2] / "app" / "src" / "main" / "assets"

    def test_new_moon_only_renders_earthshine_below_three_percent(self):
        config = json.loads((self.assets / "celestial.json").read_text(encoding="utf-8"))
        spec = config["skies"]["sky-2330"]
        width, height = 800, 900
        x, y = round(spec["x"] * width), round(spec["y"] * height)
        halo_x = round(x + 1.5 * config["radius_w"] * width)

        def moon(k, right=True):
            image = np.zeros((height, width, 3), dtype=np.float32)
            return wallpapers.moon_composite(image, config, spec, k, right)

        below = moon(0.0299)
        self.assertGreater(below[y, x, 0], 0)
        self.assertLess(below[y, halo_x, 0], 1e-5)
        np.testing.assert_array_equal(below, moon(0.0299, False))
        boundary = moon(0.03)
        self.assertGreater(boundary[y, halo_x, 0], 1e-4)
        self.assertGreater(np.max(np.abs(boundary - moon(0.03, False))), 0.01)

    def test_moon_preview_keeps_the_standard_png_and_sheet(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory)
            args = [
                "--palette", str(self.assets / "sky-hours.json"),
                "--celestial", str(self.assets / "celestial.json"),
                "--out", directory, "--size", "96x192",
            ]
            with contextlib.redirect_stdout(io.StringIO()):
                with patch.object(sys, "argv", ["make_wallpapers.py", *args]):
                    wallpapers.main()
                midnight = next(output.glob("*-midnight.png"))
                before = midnight.read_bytes()
                sheet = output / "contact-sheet.png"
                before_sheet = sheet.read_bytes()
                with patch.object(sys, "argv", ["make_wallpapers.py", *args, "--only", "sky-2330", "--moon", "1"]):
                    wallpapers.main()
            self.assertEqual(before, midnight.read_bytes())
            self.assertEqual(before_sheet, sheet.read_bytes())
            self.assertNotEqual(before, (output / "moon-preview" / midnight.name).read_bytes())
