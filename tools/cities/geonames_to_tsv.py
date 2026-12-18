"""Generate the offline GeoNames assets (CC BY 4.0, https://www.geonames.org/).

UTF-8 TSV, no header:
  cities.tsv: name, ascii_name, country_code, admin1, lat, lon, timezone, population, name_en, name_es, name_local
  regions.tsv: CC.admin1, name, name_en, name_es
ASCII and localized columns are empty when the original name should be used. City
coordinates are rounded to three decimals and cities are sorted by population.
changes.txt lists the localized names of every changed city with at least 1M people.
"""
import argparse
from collections import defaultdict
from pathlib import Path
import re
import sys
import unicodedata
from apply_region_overrides import DEFAULT_OVERRIDES, read_overrides, spanish_fallback

TOOL_DIR = Path(__file__).resolve().parent
DEFAULT_OUT = TOOL_DIR.parents[1] / "app" / "src" / "main" / "assets" / "cities.tsv"
LANGUAGES = ("en", "es")
COUNTRY_LANGUAGES = {
    "AL": ["sq"], "AT": ["de"], "BA": ["bs", "hr", "sr-Latn"],
    "BE": ["nl", "fr", "de"], "BG": ["bg"],
    "CH": ["de", "fr", "it"], "CZ": ["cs"], "DE": ["de"],
    "DK": ["da"], "EE": ["et"], "ES": [],
    "FI": ["fi", "sv"], "FR": ["fr"], "GB": ["en"],
    "GR": ["el"], "HR": ["hr"], "HU": ["hu"], "ID": ["id"],
    "IE": ["en", "ga"], "IS": ["is"], "IT": ["it"], "LT": ["lt"],
    "LU": ["lb", "fr", "de"], "LV": ["lv"], "ME": ["sr-Latn"],
    "MK": ["mk", "sq"], "MT": ["mt", "en"], "MY": ["ms"],
    "NL": ["nl"], "NO": ["nb", "nn", "no"], "PH": ["tl", "en"],
    "PL": ["pl"], "PT": ["pt"], "RO": ["ro"], "RS": ["sr-Latn"],
    "SE": ["sv"], "SI": ["sl"], "SK": ["sk"], "TR": ["tr"],
    "VN": ["vi"], "XK": ["sq", "sr-Latn"],
}
# Co-official languages only count in their own region (Catalan in Catalonia, not in Madrid).
REGION_LANGUAGES = {
    ("ES", "07"): ["ca"], ("ES", "56"): ["ca"], ("ES", "60"): ["ca"],
    ("ES", "32"): ["eu"], ("ES", "59"): ["eu"], ("ES", "58"): ["gl"],
    ("GB", "WLS"): ["cy"], ("GB", "SCT"): ["gd"],
}
ALL_LANGUAGES = set(LANGUAGES).union(*COUNTRY_LANGUAGES.values(), *REGION_LANGUAGES.values())

# GeoNames sometimes leaves standard exonyms unmarked, especially for regions.
# Only accept these spellings when present in the eligible alternates for the entity.
KNOWN_EXONYMS = {
    ("98182", "es"): {"Bagdad"},
    ("99532", "es"): {"Basora"},
    ("104515", "en"): {"Mecca"},
    ("104515", "es"): {"La Meca"},
    ("108410", "es"): {"Riad"},
    ("109223", "en"): {"Medina"},
    ("109223", "es"): {"Medina"},
    ("112931", "es"): {"Teherán"},
    ("162183", "es"): {"Asjabad"},
    ("292672", "es"): {"Sarja"},
    ("311046", "es"): {"Esmirna"},
    ("360995", "es"): {"Guiza"},
    ("361058", "es"): {"Alejandría"},
    ("379251", "es"): {"Jartum Norte"},
    ("379252", "es"): {"Jartum"},
    ("611717", "es"): {"Tiflis"},
    ("616052", "es"): {"Ereván"},
    ("683506", "es"): {"Bucarest"},
    ("756135", "es"): {"Varsovia"},
    ("1185241", "es"): {"Daca"},
    ("1253405", "es"): {"Benarés"},
    ("1275004", "es"): {"Calcuta"},
    ("1283240", "es"): {"Katmandú"},
    ("1298824", "es"): {"Rangún"},
    ("1486209", "es"): {"Ekaterimburgo"},
    ("1512569", "es"): {"Taskent"},
    ("1566083", "es"): {"Ciudad Ho Chi Minh"},
    ("1642911", "es"): {"Yakarta"},
    ("1692192", "es"): {"Ciudad Quezon"},
    ("1799962", "es"): {"Nankín"},
    ("1809858", "es"): {"Cantón"},
    ("1816670", "es"): {"Pekín"},
    ("1821306", "es"): {"Nom Pen"},
    ("1850147", "es"): {"Tokio"},
    ("1857910", "es"): {"Kioto"},
    ("1871859", "es"): {"Pionyang"},
    ("2232593", "es"): {"Duala"},
    ("2293538", "es"): {"Abiyán"},
    ("2347283", "es"): {"Ciudad de Benín"},
    ("2357048", "es"): {"Uagadugú"},
    ("2377450", "es"): {"Nuakchot"},
    ("2507480", "es"): {"Argel"},
    ("2593109", "es"): {"Andalucía"},
    ("2593110", "es"): {"Canarias", "Islas Canarias"},
    ("2634895", "es"): {"Gales"},
    ("2638360", "es"): {"Escocia"},
    ("2657896", "es"): {"Zúrich"},
    ("2660646", "es"): {"Ginebra"},
    ("2641364", "es"): {"Irlanda del Norte"},
    ("2673730", "es"): {"Estocolmo"},
    ("2886242", "es"): {"Colonia"},
    ("3169070", "es"): {"Roma"},
    ("3336901", "es"): {"Cataluña"},
    ("3336903", "es"): {"País Vasco"},
    ("3369157", "es"): {"Ciudad del Cabo"},
    ("3530597", "es"): {"Ciudad de México"},
    ("3553478", "es"): {"La Habana"},
    ("3718426", "es"): {"Puerto Príncipe"},
    ("3946083", "es"): {"El Callao"},
    ("4560349", "es"): {"Filadelfia"},
    ("12908892", "es"): {"Nueva Taipéi"},
}

# Unflagged source errors and nicknames found while reviewing the generated list.
REJECTED_ALTERNATES = {
    ("1798425", "en"): {"Pujiang"},  # A different city.
    ("1843564", "es"): {"Inchon"},  # Older romanization of Incheon.
    ("3530589", "es"): {"Neza", "Cd. Neza", "Ciudad Neza", "Cd. Nezahualcóyotl"},
}

APOSTROPHES = str.maketrans("", "", "'’‘ʼʻ＇")
ADMIN_PREFIX = re.compile(
    r"^(?:autonomous community of|autonomous region of|borough of|city of|"
    r"municipality of|district of|province of|region of|state of|county of|"
    r"comunidad autonoma (?:de|del)|comunidad de|ciudad(?: de| del)?|cd\.|"
    r"(?:delegacion|municipio|distrito|provincia|region|estado|condado)(?: de| del)?)\s+"
)
ADMIN_SUFFIX = re.compile(
    r"\s+(?:city municipality|special administrative region|autonomous region|"
    r"metropolitan municipality|metropolitan area|urban district|special city|"
    r"city|borough|municipality|district|province|region|state|county|"
    r"ciudad|delegacion|municipio|distrito|provincia|region autonoma|estado|condado)$"
)


def unaccented(name: str) -> str:
    return "".join(c for c in unicodedata.normalize("NFD", name.casefold())
                   if not unicodedata.category(c).startswith("M"))


def initial_letters(name: str) -> str:
    return "".join(c for c in unaccented(name) if c.isalnum())[:4]


def adds_spanish_diacritics(name: str, alt: str) -> bool:
    def letters(value: str) -> list[str]:
        decomposed = unicodedata.normalize("NFD", value.casefold().translate(APOSTROPHES))
        groups = []
        for char in decomposed:
            if unicodedata.category(char).startswith("M") and groups:
                groups[-1] += char
            else:
                groups.append(char)
        return groups

    original, alternate = letters(name), letters(alt)
    allowed = set("áéíóúüñ")
    added = False
    for before, after in zip(original, alternate):
        before_marks, after_marks = set(before[1:]), set(after[1:])
        if not before_marks <= after_marks:
            return False
        if after_marks != before_marks:
            if unicodedata.normalize("NFC", after) not in allowed:
                return False
            added = True
    return added


def read_alternates(path: Path) -> dict:
    alternates = defaultdict(list)
    with path.open(encoding="utf-8") as source:
        for line in source:
            p = line.rstrip("\r\n").split("\t")
            if not 4 <= len(p) <= 10 or p[2] not in ALL_LANGUAGES:
                continue
            p += [""] * (10 - len(p))
            name = p[3].strip()
            if (not name or "(" in name or ")" in name or p[6].strip() == "1"
                    or p[7].strip() == "1" or p[9].strip()):
                continue
            rank = 0 if p[4].strip() == "1" else 1 if p[5].strip() == "1" else 2
            alternates[p[1], p[2]].append((rank, name))
            if not p[8].strip():
                alternates[p[1], p[2], "local"].append((rank, name))
    return alternates


def adds_admin_qualifier(name: str, original: str) -> bool:
    prefix = ADMIN_PREFIX.search(name)
    suffix = ADMIN_SUFFIX.search(name)
    return ((prefix is not None and ADMIN_PREFIX.search(original) is None)
            or (suffix is not None and ADMIN_SUFFIX.search(original) is None))


def localized_name(alternates: dict, geoname_id: str, lang: str, name: str, ascii_name: str) -> str:
    key = geoname_id, lang
    names = alternates.get(key, ())
    known = KNOWN_EXONYMS.get(key, ())
    if not names or (any(alt in (name, ascii_name) for _, alt in names)
                     and not any(alt in known and alt not in (name, ascii_name)
                                 and unaccented(alt).translate(APOSTROPHES)
                                 == unaccented(name).translate(APOSTROPHES) for _, alt in names)):
        return ""
    original = unaccented(name)
    original_letters = original.translate(APOSTROPHES)
    initials = {initial_letters(base) for base in (name, ascii_name) if base}
    rejected = REJECTED_ALTERNATES.get(key, ())
    eligible = []
    for rank, alt in names:
        folded = unaccented(alt)
        if alt in rejected or alt[0].islower():
            continue
        if (alt not in known and folded.translate(APOSTROPHES) == original_letters
                and not (lang == "es" and adds_spanish_diacritics(name, alt))):
            continue
        # A verified exonym can contain a translated qualifier, as in Ciudad del Cabo.
        if alt not in known and adds_admin_qualifier(folded, original):
            continue
        # An unmarked longer form commonly adds a jurisdiction or a name used in formal records.
        if alt not in known and rank != 0 and folded.startswith(original + " "):
            continue
        if alt in known or rank == 0 or initial_letters(alt) in initials:
            eligible.append((rank, len(alt), alt))
    return min(eligible)[2] if eligible else ""


LOCAL_QUALIFIER = re.compile(
    r"^(?:stadt|landeshauptstadt|bezirk|citta di|comune di|gemeente|ville de|"
    r"kota|kabupaten|lungsod ng|thanh pho|ciutat de|districte de|london borough of)\s+"
    r"|\s+(?:stadt|landeshauptstadt|gemeente|capital|linn|miestas)$"
)


# Two capitals in a row mark an abbreviation (TPHCM, BH, SJCampos); Dutch IJ is a single letter.
ABBREVIATION = re.compile(r"(?!^IJ)[A-Z]{2}|^IJ[A-Z]")


def local_name(alternates: dict, geoname_id: str, country: str, *existing: str, admin1: str = "") -> str:
    languages = [*COUNTRY_LANGUAGES.get(country, ()), *REGION_LANGUAGES.get((country, admin1), ())]
    original = unaccented(existing[0]).translate(APOSTROPHES) if existing else ""
    folded_existing = {unaccented(value).translate(APOSTROPHES) for value in existing if value}
    eligible = []
    for lang in languages:
        for rank, alt in alternates.get((geoname_id, lang, "local"), ()):
            folded = unaccented(alt).translate(APOSTROPHES)
            # A longer form of the name adds a district or area (Eixample de Barcelona, Campinas e Região).
            if (folded in folded_existing or alt[0].islower() or any(c in alt for c in "[]{}.")
                    or ABBREVIATION.search(alt) or (original and folded.startswith(original + " "))
                    or any(c.isalpha() and "LATIN" not in unicodedata.name(c, "") for c in alt)
                    or LOCAL_QUALIFIER.search(folded)
                    or adds_admin_qualifier(folded, unaccented(existing[0]))):
                continue
            eligible.append((rank != 0, len(alt), alt))
    return min(eligible)[2] if eligible else ""


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("source", type=Path, help="GeoNames cities15000.txt")
    parser.add_argument("-o", "--out", type=Path, default=DEFAULT_OUT)
    parser.add_argument("--min-population", type=int, default=0)
    parser.add_argument("--alternates", type=Path, default=TOOL_DIR / "src" / "altnames_filtered.txt")
    parser.add_argument("--admin1", type=Path, default=TOOL_DIR / "src" / "admin1CodesASCII.txt")
    parser.add_argument("--regions-out", type=Path, help="defaults to regions.tsv alongside the city asset")
    parser.add_argument("--changes-out", type=Path, default=TOOL_DIR / "changes.txt")
    args = parser.parse_args(argv)
    alternates = read_alternates(args.alternates)
    region_overrides = read_overrides(DEFAULT_OVERRIDES)

    rows = []
    with args.source.open(encoding="utf-8") as source:
        for n, line in enumerate(source, 1):
            p = line.rstrip("\r\n").split("\t")
            if len(p) != 19:
                print(f"skip line {n}: {len(p)} columns", file=sys.stderr)
                continue
            # GeoNames columns 0–3: ID, name, ASCII name, unclassified alternate names.
            name, ascii_name = p[1].strip(), p[2].strip()
            population = int(p[14] or 0)
            if population < args.min_population or not name or not p[17].strip():
                continue
            en, es = (localized_name(alternates, p[0], lang, name, ascii_name) for lang in LANGUAGES)
            if p[8] == "ES":
                es = ""
            # Pinyin names take no Spanish accents (Chengdu, Ningbo, Baoding, not Chengdú, Ningbó, Báoding).
            if p[8] == "CN" and es and unaccented(es) == unaccented(name):
                es = ""
            local = local_name(alternates, p[0], p[8], name, ascii_name, en, es, admin1=p[10])
            rows.append((population, name, "" if ascii_name == name else ascii_name, p[8], p[10],
                         f"{float(p[4]):.3f}", f"{float(p[5]):.3f}", p[17].strip(), en, es, local))

    rows.sort(key=lambda row: (-row[0], row[1]))
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.changes_out.parent.mkdir(parents=True, exist_ok=True)
    with (args.out.open("w", encoding="utf-8", newline="\n") as cities,
          args.changes_out.open("w", encoding="utf-8", newline="\n") as changes):
        changes.write("# GeoNames cities with population >= 1,000,000 and a localized name\n")
        changes.write("# population\tcountry\toriginal\ten\tes (empty = original)\n")
        for pop, name, ascii_name, cc, admin1, lat, lon, tz, en, es, local in rows:
            cities.write("\t".join((name, ascii_name, cc, admin1, lat, lon, tz, str(pop), en, es, local)) + "\n")
            if pop >= 1_000_000 and (en or es):
                changes.write("\t".join((str(pop), cc, name, en, es)) + "\n")

    used = {f"{row[3]}.{row[4]}" for row in rows if row[3] and row[4]}
    regions_out = args.regions_out or args.out.with_name("regions.tsv")
    regions_out.parent.mkdir(parents=True, exist_ok=True)
    with (args.admin1.open(encoding="utf-8") as source,
          regions_out.open("w", encoding="utf-8", newline="\n") as dest):
        catalog = set()
        for line in source:
            fields = line.rstrip("\r\n").split("\t")
            catalog.add(fields[0].strip())
            if len(fields) != 4 or fields[0] not in used or not fields[1].strip():
                continue
            code, name, ascii_name, geoname_id = (field.strip() for field in fields)
            en, es = (localized_name(alternates, geoname_id, lang, name, ascii_name) for lang in LANGUAGES)
            if code.startswith("CN.") and name != "Tibet" and es and unaccented(es) == unaccented(name):
                es = ""
            if code in region_overrides:
                es = region_overrides[code]
            elif not es:
                es = spanish_fallback(name)
            dest.write("\t".join((code, name, en, es)) + "\n")
    # A typo in the override file would otherwise be ignored silently.
    unknown = sorted(region_overrides.keys() - catalog)
    if unknown:
        print(f"warning: region overrides not in admin1 codes: {', '.join(unknown)}", file=sys.stderr)
    print(f"wrote {len(rows)} cities ({args.out.stat().st_size} bytes), "
          f"regions ({regions_out.stat().st_size} bytes) and {args.changes_out}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
