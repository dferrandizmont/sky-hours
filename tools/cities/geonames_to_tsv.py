"""Convert GeoNames cities15000.txt into app/src/main/assets/cities.tsv.

GeoNames data: https://www.geonames.org (CC BY 4.0). Download cities15000.zip from
https://download.geonames.org/export/dump/ and pass the unzipped cities15000.txt.

Output: UTF-8, tab separated, no header, biggest cities first, one line per city:
    name  ascii_name  country_code  admin1  lat  lon  timezone  population
- ascii_name is left empty when it equals name (saves ~15 % of the file).
- lat / lon are rounded to 3 decimals (~110 m, plenty for sunrise and sunset).
- admin1 is the GeoNames admin1 code (kept for disambiguation, not shown by the app).

Usage:
    python geonames_to_tsv.py cities15000.txt [-o ../../app/src/main/assets/cities.tsv] [--min-population 15000]
"""
import argparse
import sys
from pathlib import Path

DEFAULT_OUT = Path(__file__).resolve().parents[2] / "app" / "src" / "main" / "assets" / "cities.tsv"


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("source", type=Path, help="GeoNames cities15000.txt (tab separated, UTF-8)")
    ap.add_argument("-o", "--out", type=Path, default=DEFAULT_OUT)
    ap.add_argument("--min-population", type=int, default=0)
    args = ap.parse_args()

    rows = []
    with args.source.open(encoding="utf-8", newline="") as f:
        for n, line in enumerate(f, 1):
            p = line.rstrip("\r\n").split("\t")
            if len(p) < 19:
                print(f"skip line {n}: {len(p)} columns", file=sys.stderr)
                continue
            # GeoNames columns: 0 id, 1 name, 2 asciiname, 3 alternatenames, 4 lat, 5 lon, 6 fclass,
            # 7 fcode, 8 country, 9 cc2, 10 admin1, 11 admin2, 12 admin3, 13 admin4, 14 population,
            # 15 elevation, 16 dem, 17 timezone, 18 modification date.
            name, ascii_name, lat, lon, cc, admin1, pop, tz = p[1], p[2], p[4], p[5], p[8], p[10], p[14], p[17]
            population = int(pop or 0)
            if population < args.min_population or not name or not tz:
                continue
            rows.append((population, name.replace("\t", " "), "" if ascii_name == name else ascii_name.replace("\t", " "),
                         cc, admin1, f"{float(lat):.3f}", f"{float(lon):.3f}", tz))
    rows.sort(key=lambda r: (-r[0], r[1]))
    args.out.parent.mkdir(parents=True, exist_ok=True)
    with args.out.open("w", encoding="utf-8", newline="\n") as f:
        for pop, name, ascii_name, cc, admin1, lat, lon, tz in rows:
            f.write("\t".join((name, ascii_name, cc, admin1, lat, lon, tz, str(pop))) + "\n")
    print(f"wrote {args.out}: {len(rows)} cities, {args.out.stat().st_size / 1e6:.2f} MB")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
