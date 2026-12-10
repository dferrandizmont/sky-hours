"""Regression tests for Spanish names of Chinese cities and regions."""
import tempfile
import unittest
from pathlib import Path

from geonames_to_tsv import main


class ChineseNamesTest(unittest.TestCase):
    def test_pinyin_and_exonyms(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            source, admin1, alternates, cities, changes = (
                root / filename for filename in ("source", "admin1", "alternates", "cities.tsv", "changes.txt")
            )
            def city(ident, name, admin):
                return "\t".join((ident, name, name, "", "30", "104", "P", "PPL", "CN", "", admin,
                                  "", "", "", "1000000", "", "", "Asia/Shanghai", "2026-01-01"))
            def alt(ident, name):
                return "\t".join(("1", ident, "es", name, "1"))
            source.write_text("\n".join((city("1", "Chengdu", "01"), city("1816670", "Beijing", "02"))), encoding="utf-8")
            admin1.write_text("CN.01\tTianjin\tTianjin\t3\nCN.02\tTibet\tTibet\t4\n", encoding="utf-8")
            alternates.write_text("\n".join((alt("1", "Chengdú"), alt("1816670", "Pekín"),
                                              alt("3", "Tianjín"), alt("4", "Tíbet"))), encoding="utf-8")
            main([str(source), "-o", str(cities), "--alternates", str(alternates),
                  "--admin1", str(admin1), "--changes-out", str(changes)])
            rows = {parts[0]: parts for line in cities.read_text(encoding="utf-8").splitlines() if (parts := line.split("\t"))}
            self.assertEqual("", rows["Chengdu"][9])
            self.assertEqual("Pekín", rows["Beijing"][9])
            self.assertEqual(["CN.01\tTianjin\t\t", "CN.02\tTibet\t\tTíbet"],
                             (root / "regions.tsv").read_text(encoding="utf-8").splitlines())
