"""Extract display and local language alternateNamesV2 rows for cities and regions."""
import argparse
from pathlib import Path

from geonames_to_tsv import ALL_LANGUAGES, TOOL_DIR


def filter_altnames(cities: Path, admin1: Path, alternates: Path, output: Path) -> None:
    with cities.open(encoding="utf-8") as source:
        ids = {line.split("\t", 1)[0] for line in source if "\t" in line}
    with admin1.open(encoding="utf-8") as source:
        for line in source:
            fields = line.rstrip("\r\n").split("\t")
            if len(fields) == 4 and fields[3]:
                ids.add(fields[3])
    with (alternates.open(encoding="utf-8") as source,
          output.open("w", encoding="utf-8", newline="\n") as dest):
        for line in source:
            fields = line.split("\t", 3)
            if len(fields) == 4 and fields[1] in ids and fields[2] in ALL_LANGUAGES:
                dest.write(line)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    source = TOOL_DIR / "src"
    parser.add_argument("alternates", type=Path)
    parser.add_argument("--cities", type=Path, default=source / "cities15000.txt")
    parser.add_argument("--admin1", type=Path, default=source / "admin1CodesASCII.txt")
    parser.add_argument("-o", "--out", type=Path, default=source / "altnames_filtered.txt")
    args = parser.parse_args()
    filter_altnames(args.cities, args.admin1, args.alternates, args.out)
