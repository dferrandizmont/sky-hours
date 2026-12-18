import tempfile
import unittest
from pathlib import Path

from apply_region_overrides import apply_overrides, read_overrides, spanish_fallback


class RegionOverridesTest(unittest.TestCase):
    def test_strips_english_admin_types_at_either_end(self):
        for name, expected in (
            ("Yaroslavl Oblast", "Yaroslavl"),
            ("Leningradskaya Oblast'", "Leningradskaya"),
            ("Region of Murcia", "Murcia"),
            ("County of Osijek-Baranja", "Osijek-Baranja"),
            ("Lima region", "Lima"),
            ("Chukotka Autonomous Okrug", "Chukotka"),
            ("Prefecture: Nara", "Nara"),
            ("Yazd (PROVINCE)", "Yazd"),
            ("Urban Municipality of Maribor", "Maribor"),
            ("Dhaka Division", "Dhaka"),
            ("Oyo State", "Oyo"),
            ("Saint James Parish", "Saint James"),
            ("Borough of Arima", "Arima"),
        ):
            with self.subTest(name=name):
                self.assertEqual(expected, spanish_fallback(name))

    def test_leaves_the_spanish_field_empty_without_a_removable_type(self):
        for name in ("Murcia", "Regional Center", "Krayston", "Region", "Republic of", "Autonomous Okrug"):
            with self.subTest(name=name):
                self.assertEqual("", spanish_fallback(name))

    def test_patch_and_clear_preserve_other_bytes(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "regions.tsv"
            path.write_bytes(
                b"CH.GE\tGeneva\tGeneva\tOld\nCH.ZG\tZug\t\tOld\n"
                b"DK.17\tCapital Region\t\t\nXX.1\tName Region\tEnglish\tSpanish\n"
                b"XX.2\tName Region\tEnglish\t\r\nXX.3\tOther Region\t\t"
            )
            overrides = Path(directory) / "overrides.tsv"
            overrides.write_text(
                "# comment\nCH.GE\tGinebra\nCH.ZG\t\nDK.17\tRegión Capital\nXX.3\t\n", encoding="utf-8"
            )
            for _ in range(2):
                apply_overrides(path, read_overrides(overrides))
                self.assertEqual(
                    ("CH.GE\tGeneva\tGeneva\tGinebra\nCH.ZG\tZug\t\t\n"
                     "DK.17\tCapital Region\t\tRegión Capital\nXX.1\tName Region\tEnglish\tSpanish\n"
                     "XX.2\tName Region\tEnglish\tName\r\nXX.3\tOther Region\t\t").encode(),
                    path.read_bytes(),
                )

    def test_unknown_key_fails_without_writing(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "regions.tsv"
            original = b"CH.GE\tGeneva\t\t\n"
            path.write_bytes(original)
            with self.assertRaisesRegex(ValueError, "XX.1"):
                apply_overrides(path, {"CH.GE": "Ginebra", "XX.1": "Unknown"})
            self.assertEqual(original, path.read_bytes())
