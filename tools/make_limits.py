"""Pack Czech roads with their speed limits into the file that RoadFile.kt reads.

    osmium tags-filter czech-republic-latest.osm.pbf w/highway=motorway,motorway_link,trunk,... -o roads.pbf
    python make_limits.py roads.pbf app/src/main/assets/limits_cz.bin

Roads without a known limit are included too, so that the app does not borrow the limit of a parallel road.

Big-endian. Header of seven int32: magic, rows, columns, south, west, cell height, cell width (1e-5 degree),
then rows * columns + 1 int32 offsets of cells. A cell is a list of lines:
    uint8 limit along the line, uint8 limit against it, uint8 kind of the road, uint8 point count, points as int16 lat, lon
    relative to the south-west corner of the cell (1e-5 degree).
Limits are in km/h, 0 is unknown and 255 means that this direction is not allowed.
Needs: python3-pyosmium
"""

import math
import re
import struct
import sys
from collections import defaultdict
from pathlib import Path

import osmium

MAGIC = 0x52574C32
CELL_LAT, CELL_LON = 2_000, 3_000
MARGIN = 40  # At least 28 m, more than the matching distance in RoadLimits.kt.
TOLERANCE_METERS = 3.0
METERS = 1.11195  # One unit of latitude.
FORBIDDEN = 255
KINDS = {k + s for k in ("motorway", "trunk", "primary", "secondary", "tertiary") for s in ("", "_link")} | {
    "unclassified", "residential", "living_street",
}
# Slip roads are drawn like tertiary ones.
DRAWN = {"motorway": 0, "trunk": 1, "primary": 2, "secondary": 3, "unclassified": 5, "residential": 5, "living_street": 5}
ZONES = {"CZ:urban": 50, "CZ:rural": 90, "CZ:motorway": 130, "CZ:living_street": 20}

Point = tuple[int, int]


def limit(value: str | None) -> int:
    if value in ZONES:
        return ZONES[value]
    number = re.fullmatch(r"(?:CZ:)?(?:zone:?)?(\d+)", value or "")
    return int(number[1]) if number and 5 <= int(number[1]) <= 150 else 0


def limits(tags: dict[str, str]) -> tuple[int, int]:
    both = next((n for key in ("maxspeed", "maxspeed:type", "source:maxspeed", "zone:maxspeed") if (n := limit(tags.get(key)))), 0)
    if not both and tags["highway"] == "living_street":
        both = 20
    along = limit(tags.get("maxspeed:forward")) or both
    against = limit(tags.get("maxspeed:backward")) or both
    oneway = tags.get("oneway")
    if oneway == "-1":
        return FORBIDDEN, against
    if oneway in ("yes", "true", "1") or tags.get("junction") == "roundabout" or (tags["highway"] == "motorway" and oneway != "no"):
        return along, FORBIDDEN
    return along, against


def simplify(points: list[Point]) -> list[Point]:
    """Douglas-Peucker."""
    keep = {0, len(points) - 1}
    stack = [(0, len(points) - 1)]
    east = METERS * math.cos(math.radians(points[0][0] / 1e5))
    while stack:
        first, last = stack.pop()
        dy, dx = (points[last][0] - points[first][0]) * METERS, (points[last][1] - points[first][1]) * east
        length = math.hypot(dx, dy)
        worst, at = TOLERANCE_METERS, 0
        for i in range(first + 1, last):
            y, x = (points[i][0] - points[first][0]) * METERS, (points[i][1] - points[first][1]) * east
            # Clamped to the segment, or a hairpin would be cut off.
            t = max(0.0, min(1.0, (x * dx + y * dy) / length**2)) if length else 0.0
            off = math.hypot(x - t * dx, y - t * dy)
            if off > worst:
                worst, at = off, i
        if at:
            keep.add(at)
            stack += [(first, at), (at, last)]
    return [points[i] for i in sorted(keep)]


class Roads(osmium.SimpleHandler):
    def __init__(self) -> None:
        super().__init__()
        self.cells: dict[Point, list[bytes]] = defaultdict(list)

    def way(self, way: osmium.osm.Way) -> None:
        if way.tags.get("highway") not in KINDS or way.tags.get("area") == "yes":
            return
        points = [(round(n.location.lat * 1e5), round(n.location.lon * 1e5)) for n in way.nodes if n.location.valid()]
        if len(points) < 2:
            return
        points = simplify(points)
        along, against = limits({t.k: t.v for t in way.tags})
        runs: dict[Point, list[list[int]]] = defaultdict(list)
        for i, (a, b) in enumerate(zip(points, points[1:])):
            for row in range((min(a[0], b[0]) - MARGIN) // CELL_LAT, (max(a[0], b[0]) + MARGIN) // CELL_LAT + 1):
                for column in range((min(a[1], b[1]) - MARGIN) // CELL_LON, (max(a[1], b[1]) + MARGIN) // CELL_LON + 1):
                    parts = runs[row, column]
                    if parts and parts[-1][-1] == i and len(parts[-1]) < 255:
                        parts[-1].append(i + 1)
                    else:
                        parts.append([i, i + 1])
        for (row, column), parts in runs.items():
            for part in parts:
                line = struct.pack(">BBBB", along, against, DRAWN.get(way.tags["highway"], 4), len(part))
                for i in part:
                    line += struct.pack(">hh", points[i][0] - row * CELL_LAT, points[i][1] - column * CELL_LON)
                self.cells[row, column].append(line)


def main() -> None:
    roads = Roads()
    roads.apply_file(sys.argv[1], locations=True)
    cells = roads.cells
    if not cells:
        raise SystemExit("no roads found in the extract")
    south, west = min(r for r, _ in cells), min(c for _, c in cells)
    rows, columns = max(r for r, _ in cells) - south + 1, max(c for _, c in cells) - west + 1
    offsets, body = [], bytearray()
    start = 28 + (rows * columns + 1) * 4
    for row in range(rows):
        for column in range(columns):
            offsets.append(start + len(body))
            body += b"".join(cells.get((south + row, west + column), []))
    offsets.append(start + len(body))
    header = struct.pack(">7i", MAGIC, rows, columns, south * CELL_LAT, west * CELL_LON, CELL_LAT, CELL_LON)
    Path(sys.argv[2]).write_bytes(header + struct.pack(f">{len(offsets)}i", *offsets) + body)
    print(f"{rows} x {columns} cells, {start + len(body):,} bytes")


if __name__ == "__main__":
    main()
