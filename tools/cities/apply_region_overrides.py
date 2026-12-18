"""Apply Spanish region names to an existing GeoNames TSV."""
import argparse
from pathlib import Path
import re

TOOL_DIR = Path(__file__).resolve().parent
DEFAULT_REGIONS = TOOL_DIR.parents[1] / "app/src/main/assets/regions.tsv"
DEFAULT_OVERRIDES = TOOL_DIR / "region_names_es.tsv"

ADMIN_TYPE = (
    r"(?:autonomous\s+okrug|urban\s+municipality|oblast['’]?|krai|kray|republic|region|province|county|"
    r"department|voivodeship|governorate|prefecture|district|municipality|division|state|parish|borough)"
)
ADMIN_SEPARATOR = r"[\s,.:;()–—-]"
ADMIN_PREFIX = re.compile(
    rf"^{ADMIN_TYPE}{ADMIN_SEPARATOR}+(?:of\b{ADMIN_SEPARATOR}*)?", re.IGNORECASE
)
ADMIN_SUFFIX = re.compile(
    rf"(?:{ADMIN_SEPARATOR}+of)?{ADMIN_SEPARATOR}+{ADMIN_TYPE}(?:{ADMIN_SEPARATOR}+of)?"
    rf"{ADMIN_SEPARATOR}*$", re.IGNORECASE
)


def spanish_fallback(name: str) -> str:
    """Return the name without an English admin type, or an empty TSV field."""
    prefix = ADMIN_PREFIX.match(name)
    if prefix:
        return name[prefix.end():]
    suffix = ADMIN_SUFFIX.search(name)
    return name[:suffix.start()] if suffix else ""


def read_overrides(path: Path) -> dict[str, str]:
    overrides = {}
    for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        if not line or line.startswith("#"):
            continue
        fields = line.split("\t")
        if len(fields) != 2 or not fields[0] or fields[0] in overrides:
            raise ValueError(f"{path}:{number}: invalid or duplicate override")
        overrides[fields[0]] = fields[1]
    return overrides


def apply_overrides(regions: Path, overrides: dict[str, str]) -> None:
    data = regions.read_bytes()
    rows = data.splitlines(keepends=True)
    seen = set()
    result = []
    for row in rows:
        ending = b"\r\n" if row.endswith(b"\r\n") else b"\n" if row.endswith(b"\n") else b""
        fields = (row[:-len(ending)] if ending else row).split(b"\t")
        key = fields[0].decode("utf-8")
        if len(fields) != 4:
            if key in overrides:
                raise ValueError(f"{regions}: invalid region row {key}")
            result.append(row)
            continue
        if key in overrides:
            fields[3] = overrides[key].encode("utf-8")
            seen.add(key)
        elif not fields[3]:
            fields[3] = spanish_fallback(fields[1].decode("utf-8")).encode("utf-8")
        result.append(b"\t".join(fields) + ending)
    unknown = overrides.keys() - seen
    if unknown:
        raise ValueError(f"Unknown region keys: {', '.join(sorted(unknown))}")
    regions.write_bytes(b"".join(result))


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("regions", nargs="?", type=Path, default=DEFAULT_REGIONS)
    parser.add_argument("overrides", nargs="?", type=Path, default=DEFAULT_OVERRIDES)
    args = parser.parse_args()
    apply_overrides(args.regions, read_overrides(args.overrides))


if __name__ == "__main__":
    main()
