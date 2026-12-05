"""Generate the offline sky event asset. No input files or network required."""

import json
from datetime import datetime, timedelta, timezone
from math import cos, radians, sin, sqrt
from pathlib import Path


ASSET = Path(__file__).resolve().parents[2] / "app/src/main/assets/sky-events.json"
J2000 = 2451545.0
NEW_MOON_EPOCH = 2451550.09765
SYNODIC_MONTH = 29.530588853
UNIX_EPOCH = datetime(1970, 1, 1, tzinfo=timezone.utc)

# IMO meteor shower working list. Longitudes are referred to the J2000 equinox.
SHOWERS = (
    ("quadrantids", 283.15, 120, 49, "01-03"),
    ("lyrids", 32.32, 18, 34, "04-22"),
    ("eta_aquariids", 45.5, 50, -1, "05-06"),
    ("southern_delta_aquariids", 127.0, 25, -16, "07-30"),
    ("perseids", 140.0, 100, 58, "08-12"),
    ("orionids", 208.0, 20, 16, "10-21"),
    ("leonids", 235.27, 15, 22, "11-17"),
    ("geminids", 262.2, 150, 33, "12-14"),
    ("ursids", 270.7, 10, 76, "12-22"),
)


def eclipse_at_full_moon(k):
    """Meeus, Astronomical Algorithms, 2nd ed., ch. 54. k = lunation + 0.5."""
    t = k / 1236.85
    jde = NEW_MOON_EPOCH + SYNODIC_MONTH * k + t**2 * (0.0001337 - t * (0.000000150 - 0.00000000073 * t))
    e = 1 - t * (0.002516 + 0.0000074 * t)
    m = radians((2.5534 + 29.10535669 * k - t**2 * (0.0000014 + 0.00000011 * t)) % 360)
    moon = radians((201.5643 + 385.81693528 * k + t**2 * (0.0107582 + t * (0.00001238 - 0.000000058 * t))) % 360)
    f = radians((160.7108 + 390.67050284 * k - t**2 * (0.0016118 + t * (0.00000227 - 0.000000011 * t))) % 360)
    if abs(sin(f)) > 0.36:
        return None

    node = radians((124.7746 - 1.56375588 * k + t**2 * (0.0020672 + 0.00000215 * t)) % 360)
    f1 = f - radians(0.02665) * sin(node)
    a1 = radians((299.77 + 0.107408 * k - 0.009173 * t**2) % 360)
    greatest = jde + (
        -0.4065 * sin(moon) + 0.1727 * e * sin(m)
        + 0.0161 * sin(2 * moon) - 0.0097 * sin(2 * f1)
        + 0.0073 * e * sin(moon - m) - 0.0050 * e * sin(moon + m)
        - 0.0023 * sin(moon - 2 * f1) + 0.0021 * e * sin(2 * m)
        + 0.0012 * sin(moon + 2 * f1) + 0.0006 * e * sin(2 * moon + m)
        - 0.0004 * sin(3 * moon) - 0.0003 * e * sin(m + 2 * f1)
        + 0.0003 * sin(a1) - 0.0002 * e * sin(m - 2 * f1)
        - 0.0002 * e * sin(2 * moon - m) - 0.0002 * sin(node)
    )
    p = (
        0.2070 * e * sin(m) + 0.0024 * e * sin(2 * m)
        - 0.0392 * sin(moon) + 0.0116 * sin(2 * moon)
        - 0.0073 * e * sin(moon + m) + 0.0067 * e * sin(moon - m) + 0.0118 * sin(2 * f1)
    )
    q = (
        5.2207 - 0.0048 * e * cos(m) + 0.0020 * e * cos(2 * m)
        - 0.3299 * cos(moon) - 0.0060 * e * cos(moon + m) + 0.0041 * e * cos(moon - m)
    )
    gamma = (p * cos(f1) + q * sin(f1)) * (1 - 0.0048 * abs(cos(f1)))
    u = 0.0059 + 0.0046 * e * cos(m) - 0.0182 * cos(moon) + 0.0004 * cos(2 * moon) - 0.0005 * cos(m + moon)
    partial_radius = 1.0128 - u
    total_radius = 0.4678 - u
    magnitude = (partial_radius - abs(gamma)) / 0.5450
    if magnitude <= 0:
        return None

    # Chapter 54 gives semidurations in minutes. The asset stores full U1–U4 and U2–U3 durations.
    n = 0.5458 + 0.0400 * cos(moon)
    partial = 120 / n * sqrt(partial_radius**2 - gamma**2)
    total = 120 / n * sqrt(total_radius**2 - gamma**2) if magnitude >= 1 else 0

    # Espenak/Meeus ΔT polynomial for 2005–2050, in seconds (TT minus UT).
    years = (greatest - J2000) / 365.2425
    delta_t = 62.92 + years * (0.32217 + 0.005589 * years)
    utc = UNIX_EPOCH + timedelta(days=greatest - 2440587.5, seconds=-delta_t)
    maximum = (utc + timedelta(seconds=30)).isoformat(timespec="minutes").replace("+00:00", "Z")
    return {
        "max": maximum,
        "type": "total" if total else "partial",
        "partial_min": round(partial, 3),
        "total_min": round(total, 3),
        "umbral_mag": round(magnitude, 6),
    }


def lunar_eclipses(first_year, last_year):
    """Calculate all umbral lunar eclipses for the inclusive range of UTC years."""
    first = datetime(first_year, 1, 1, tzinfo=timezone.utc)
    end = datetime(last_year + 1, 1, 1, tzinfo=timezone.utc)

    def lunation(date):
        return int(((date - UNIX_EPOCH).days + 2440587.5 - NEW_MOON_EPOCH) / SYNODIC_MONTH)

    eclipses = []
    for k in range(lunation(first) - 1, lunation(end) + 2):
        event = eclipse_at_full_moon(k + 0.5)
        if event and first_year <= int(event["max"][:4]) <= last_year:
            eclipses.append(event)
    return eclipses


def make_events():
    return {
        "showers": [
            {"id": name, "solar_longitude": longitude, "zhr": zhr, "radiant_dec": dec, "around": around}
            for name, longitude, zhr, dec, around in SHOWERS
        ],
        "lunar_eclipses": lunar_eclipses(2026, 2040),
        "meteor": {
            "length_w": 0.07,
            "width_w": 0.0012,
            "min_width_px": 0.8,
            "head_alpha": 0.5,
            "x_range": [0.15, 0.85],
            "y_range": [0.10, 0.36],
            "angle_degrees": [12, 45],
        },
        "eclipse_color": "#93482F",
    }


if __name__ == "__main__":
    ASSET.write_text(json.dumps(make_events(), indent=2) + "\n", encoding="utf-8", newline="\n")
