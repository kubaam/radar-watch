"""Build app/src/main/assets/countries.txt, the borders of countries in hundredths of a degree.

    python make_countries.py

Source: Natural Earth 1:50m, public domain. One line per country: code, then rings of "lon,lat" separated by ";".
"""

import json
import urllib.request
from pathlib import Path

SOURCE = "https://raw.githubusercontent.com/nvkelso/natural-earth-vector/master/geojson/ne_50m_admin_0_countries.geojson"
TARGET = Path(__file__).parent.parent / "app/src/main/assets/countries.txt"


def ring(points: list[list[float]]) -> str:
    rounded = [f"{round(lon * 100)},{round(lat * 100)}" for lon, lat, *_ in points]
    kept = [p for i, p in enumerate(rounded) if i == 0 or p != rounded[i - 1]]
    return " ".join(kept) if len(kept) >= 4 else ""


def main() -> None:
    with urllib.request.urlopen(SOURCE, timeout=60) as answer:
        features = json.load(answer)["features"]
    lines = []
    for feature in features:
        code, shape = feature["properties"]["ISO_A2_EH"], feature["geometry"]
        if len(code) != 2 or not code.isalpha():
            continue
        polygons = [shape["coordinates"]] if shape["type"] == "Polygon" else shape["coordinates"]
        rings = [text for polygon in polygons for points in polygon if (text := ring(points))]
        if rings:
            lines.append(f"{code} {';'.join(rings)}")
    TARGET.write_text("\n".join(sorted(lines)) + "\n", encoding="utf-8", newline="\n")
    print(f"{len(lines)} countries, {TARGET.stat().st_size} bytes")


if __name__ == "__main__":
    main()
