import json
from datetime import datetime, timedelta

import pytest

from make_events import ASSET, lunar_eclipses, make_events


@pytest.mark.parametrize(
    "maximum, kind, total_minutes",
    [
        ("2025-09-07T18:12Z", "total", None),
        ("2026-03-03T11:33Z", "total", None),
        ("2026-08-28T04:13Z", "partial", None),
        ("2028-12-31T16:52Z", "total", 71),
        ("2029-06-26T03:22Z", "total", 102),
        ("2029-12-20T22:42Z", "total", 54),
    ],
)
def test_catalogue_eclipses(maximum, kind, total_minutes):
    expected = datetime.fromisoformat(maximum)
    year = expected.year
    event = next(e for e in lunar_eclipses(year, year) if e["max"][:10] == maximum[:10])
    assert abs(datetime.fromisoformat(event["max"]) - expected) <= timedelta(minutes=3)
    assert event["type"] == kind
    if total_minutes is not None:
        assert event["total_min"] == pytest.approx(total_minutes, abs=5)


def test_asset_matches_generator():
    assert json.loads(ASSET.read_text(encoding="utf-8")) == make_events()
