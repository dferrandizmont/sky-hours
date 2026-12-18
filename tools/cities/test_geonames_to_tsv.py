"""Tests for filtering and generating the GeoNames assets."""
import tempfile
import unittest
from unittest.mock import patch
from pathlib import Path

from filter_altnames import filter_altnames
from geonames_to_tsv import local_name, localized_name, main, read_alternates


def alternate(name, *, ident="42", lang="es", preferred="", short="", colloquial="", historic="",
              start="", end=""):
    return "\t".join(("1", ident, lang, name, preferred, short, colloquial, historic, start, end))


class AlternateNamesTest(unittest.TestCase):
    def choose(self, rows, name="Original", ascii_name="", lang="es"):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "alternates.txt"
            path.write_text("\n".join(rows), encoding="utf-8")
            return localized_name(read_alternates(path), "42", lang, name, ascii_name)

    def test_from_only_is_current(self):
        self.assertEqual("Actual", self.choose([
            alternate("Old", preferred="1", end="2000"),
            alternate("Past", preferred="1", historic="1"),
            alternate("Pal", preferred="1", colloquial="1"),
            alternate(" Actual ", preferred="1", start="1992"),
        ]))

    def test_malformed_and_empty_names_are_ignored(self):
        self.assertEqual("", self.choose([
            alternate("", preferred="1"),
            alternate("    ", preferred="1"),
            alternate("Original (qualifier)", preferred="1"),
            alternate("Original)", preferred="1"),
            alternate("T\tbroken", preferred="1"),
            alternate("Foreign", lang="fr", preferred="1"),
        ]))

    def test_preferred_then_short_then_ordinary_with_shortest_in_each_rank(self):
        ordinary = alternate("Santero")
        short = alternate("Santera Alta", short="1")
        preferred = alternate("Sanito del Río", preferred="1", short="1")
        brief_preferred = alternate("Santa", preferred="1")
        self.assertEqual("Santero", self.choose([ordinary], "Santería"))
        self.assertEqual("Santera Alta", self.choose([ordinary, short], "Santería"))
        self.assertEqual("Santa", self.choose([ordinary, short, preferred, brief_preferred], "Santería"))

    def test_an_existing_original_or_ascii_name_wins(self):
        for original_alternate in ("Málaga", "Malaga"):
            self.assertEqual("", self.choose([
                alternate("Other", preferred="1"),
                alternate(original_alternate),
            ], "Málaga", "Malaga"))

    def test_rejects_diacritics_apostrophes_admin_qualifiers_and_typos(self):
        examples = [
            ("Álvaro Obregón", "Alvaro Obregon"), ("Kazan", "Kazan’"),
            ("Hyderabad", "Hyderābād"), ("Málaga", "Malagá"),
            ("Queens", "Borough of Queens"), ("Iztapalapa", "Delegación Iztapalapa"),
            ("Sharjah", "Sharjah city"), ("Carabobo", "Estado Carabobo"),
            ("Itabashi", "tabashi City"), ("Sharjah", "sharja"),
        ]
        for name, alt in examples:
            with self.subTest(name=name, alt=alt):
                self.assertEqual("", self.choose([alternate(alt, preferred="1")], name))
        for name, alt in [("Ząbkowice Śląskie", "Frankenstein"), ("Tlalnepantla", "Tlanepantla de baz")]:
            with self.subTest(name=name, alt=alt):
                self.assertEqual("", self.choose([alternate(alt)], name))

    def test_spanish_diacritics_can_be_added(self):
        for name, alt in (("Paris", "París"), ("Munich", "Múnich"), ("Malaga", "Málaga")):
            with self.subTest(name=name):
                self.assertEqual(alt, self.choose([alternate(alt, preferred="1")], name))
        self.assertEqual("", self.choose([alternate("Hyderābād", lang="en", preferred="1")],
                                         "Hyderabad", lang="en"))

    def test_local_names_are_distinct_latin_current_and_unqualified(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "alternates"
            path.write_text("\n".join([
                alternate("Stadt München", lang="de", preferred="1"),
                alternate("Landeshauptstadt München", lang="de", preferred="1"),
                alternate("Мюнхен", lang="de", preferred="1"),
                alternate("München Alt", lang="de", preferred="1", start="1900"),
                alternate("München", lang="de", preferred="1"),
                alternate("Minga", lang="de"),
            ]), encoding="utf-8")
            names = read_alternates(path)
            self.assertEqual("München", local_name(names, "42", "DE", "Munich", "Munich", "", "Múnich"))
            self.assertEqual("", local_name(names, "42", "XX", "Munich"))
            self.assertEqual("", local_name(names, "42", "DE", "München", "Minga", "München Alt"))

    def test_local_names_skip_abbreviations_longer_forms_and_other_regions(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "alternates"
            path.write_text("\n".join([
                alternate("TPHCM", ident="1", lang="vi", preferred="1"),
                alternate("B.H.", ident="1", lang="vi", preferred="1"),
                alternate("Eixample de Barcelona", ident="2", lang="ca", preferred="1"),
                alternate("Bartzelona", ident="3", lang="eu", preferred="1"),
                alternate("Barcelona", ident="3", lang="ca", preferred="1"),
                alternate("Bilbo", ident="4", lang="eu", preferred="1"),
                alternate("IJmuiden", ident="5", lang="nl", preferred="1"),
            ]), encoding="utf-8")
            names = read_alternates(path)
            self.assertEqual("", local_name(names, "1", "VN", "Ho Chi Minh City"))
            self.assertEqual("", local_name(names, "2", "ES", "Eixample", admin1="56"))
            self.assertEqual("", local_name(names, "3", "ES", "Barcelona", admin1="56"))
            self.assertEqual("", local_name(names, "4", "ES", "Bilbao", admin1="29"))
            self.assertEqual("Bilbo", local_name(names, "4", "ES", "Bilbao", admin1="59"))
            self.assertEqual("IJmuiden", local_name(names, "5", "NL", "Ijmuiden City"))

    def test_known_swiss_exonyms(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "alternates"
            path.write_text("\n".join([alternate("Zúrich", ident="2657896"),
                                       alternate("Ginebra", ident="2660646"),
                                       alternate("Makkah", ident="104515", lang="en"),
                                       alternate("Mecca", ident="104515", lang="en")]), encoding="utf-8")
            names = read_alternates(path)
            self.assertEqual("Zúrich", localized_name(names, "2657896", "es", "Zürich", "Zurich"))
            self.assertEqual("Ginebra", localized_name(names, "2660646", "es", "Geneva", "Geneva"))
            self.assertEqual("", localized_name(names, "104515", "en", "Makkah", "Makkah"))

    def test_generates_cities_regions_and_change_report(self):
        def city(ident, name, population, country="XX"):
            return "\t".join((ident, name, name, "", "40.00124", "-5", "P", "PPL", country, "", "01", "",
                              "", "", str(population), "", "", "Europe/Madrid", "2026-01-01"))

        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            source, admin1, alternates, cities, changes = (
                root / filename for filename in ("source", "admin1", "alternates", "cities.tsv", "changes.txt")
            )
            source.write_text("\n".join((city("1", " Ciudad ", 1_000_000), city("2", "Villa", 999_999),
                                         city("5", "A Coruña", 250_000, "ES"),
                                         city("3", "    ", 2_000_000), city("4", "Broken", 1) + "\textra")),
                              encoding="utf-8")
            admin1.write_text(
                "XX.01\t Regiona \tRegiona\t42\nXX.02\tUnused\tUnused\t43\n"
                "ES.01\tRegion of Demo\tRegion of Demo\t44\n", encoding="utf-8"
            )
            alternates.write_text("\n".join((
                alternate("Big City", ident="1", lang="en", preferred="1"),
                alternate("Urbana", ident="1", preferred="1"),
                alternate("Town", ident="2", lang="en", preferred="1"),
                alternate("Province", lang="en", preferred="1"),
                alternate("Región Nueva", preferred="1"),
                alternate("La Coruña", ident="5", preferred="1"),
                alternate("Corunya", ident="5", lang="ca", preferred="1"),
            )), encoding="utf-8")
            with patch("geonames_to_tsv.read_overrides", return_value={"XX.01": "Región corregida"}):
                self.assertEqual(0, main([str(source), "-o", str(cities), "--alternates", str(alternates),
                                          "--admin1", str(admin1), "--changes-out", str(changes)]))
            self.assertEqual([
                "Ciudad\t\tXX\t01\t40.001\t-5.000\tEurope/Madrid\t1000000\t\tUrbana\t",
                "Villa\t\tXX\t01\t40.001\t-5.000\tEurope/Madrid\t999999\tTown\t\t",
                # Catalan is not a local language outside Catalonia, Valencia and the Balearic Islands.
                "A Coruña\t\tES\t01\t40.001\t-5.000\tEurope/Madrid\t250000\t\t\t",
            ], cities.read_text(encoding="utf-8").splitlines())
            self.assertEqual("XX.01\tRegiona\tProvince\tRegión corregida\nES.01\tRegion of Demo\t\tDemo\n",
                             (root / "regions.tsv").read_text(encoding="utf-8"))
            self.assertEqual(["1000000\tXX\tCiudad\t\tUrbana"],
                             changes.read_text(encoding="utf-8").splitlines()[2:])

    def test_filters_by_language_and_ids_from_both_sources(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            cities, admin1, alternates, output = (root / name for name in ("cities", "regions", "all", "filtered"))
            cities.write_text("1\tCity\n", encoding="utf-8")
            admin1.write_text("XX.01\tRegion\tRegion\t42\n", encoding="utf-8")
            retained = [alternate("City", ident="1", lang="en"), alternate("Región", start="1992"),
                        alternate("Ville", ident="1", lang="fr")]
            alternates.write_text("\n".join(retained + [
                alternate("Unknown language", ident="1", lang="zz"),
                alternate("Unknown", ident="3", lang="en"),
            ]), encoding="utf-8")
            filter_altnames(cities, admin1, alternates, output)
            self.assertEqual(retained, output.read_text(encoding="utf-8").splitlines())


if __name__ == "__main__":
    unittest.main()
