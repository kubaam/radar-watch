"""Build approach routes along real roads to every known camera, for MissRateTest.

    osmium tags-filter czech-republic-latest.osm.pbf w/highway=motorway,motorway_link,trunk,... -o roads.pbf
    python make_routes.py roads.pbf app/src/test/resources/routes.txt.gz

For each camera position it finds the roads within 40 m and walks up to 1.5 km upstream in every
driving direction, three variants each (straight on, and two with random turns).

Line format: camera lat;lon;main(1/0);lat,lon,speed lat,lon,speed ...
Speeds ending in .5 are guesses for roads without a limit in the map.
`main` marks the road nearest to the camera and its parallel carriageway.
Needs: python3-pyosmium
"""

import gzip
import json
import math
import random
import sys
from collections import defaultdict
from pathlib import Path

import osmium

ASSETS = Path(__file__).parent.parent / "app/src/main/assets"
METERS = 111_195
CELL = 0.002
SNAP = 40.0
UPSTREAM = 1500.0
DOWNSTREAM = 150.0
DEFAULT_SPEED = {
    "motorway": 130, "motorway_link": 60, "trunk": 110, "trunk_link": 60, "primary": 90, "primary_link": 50,
    "secondary": 90, "secondary_link": 50, "tertiary": 90, "tertiary_link": 50, "unclassified": 70,
    "residential": 50, "living_street": 20, "service": 30,
}

Point = tuple[float, float]


def offset(a: Point, b: Point) -> Point:
    return (b[1] - a[1]) * METERS * math.cos(math.radians(a[0])), (b[0] - a[0]) * METERS


def distance(a: Point, b: Point) -> float:
    return math.hypot(*offset(a, b))


def bearing(a: Point, b: Point) -> float:
    return math.degrees(math.atan2(*offset(a, b))) % 360


def turn(a: float, b: float) -> float:
    return abs((a - b + 180) % 360 - 180)


class Roads(osmium.SimpleHandler):
    def __init__(self) -> None:
        super().__init__()
        self.at: dict[int, Point] = {}
        self.forward: dict[int, list[tuple[int, int, bool]]] = defaultdict(list)
        self.back: dict[int, list[tuple[int, int, bool]]] = defaultdict(list)

    def way(self, w: osmium.osm.Way) -> None:
        kind = w.tags.get("highway")
        if w.tags.get("access") in ("private", "no"):
            return
        limit = w.tags.get("maxspeed", "")
        speed = int(limit) if limit.isdigit() and 5 <= int(limit) <= 130 else DEFAULT_SPEED[kind] + 0.5
        oneway = w.tags.get("oneway")
        single = oneway in ("yes", "1", "true") or kind == "motorway" or w.tags.get("junction") == "roundabout"
        nodes = [(n.ref, (n.location.lat, n.location.lon)) for n in w.nodes if n.location.valid()]
        if oneway == "-1":
            nodes.reverse()
            single = True
        minor = kind == "service"
        for (a, pa), (b, pb) in zip(nodes, nodes[1:]):
            self.at[a], self.at[b] = pa, pb
            self.forward[a].append((b, speed, minor))
            self.back[b].append((a, speed, minor))
            if not single:
                self.forward[b].append((a, speed, minor))
                self.back[a].append((b, speed, minor))


def cameras() -> list[Point]:
    osm = json.loads((ASSETS / "osm_cz.json").read_text(encoding="utf-8"))["elements"]
    atlas = json.loads((ASSETS / "mapatlas_cz.geojson").read_text(encoding="utf-8"))["features"]
    points = {(e["lat"], e["lon"]) for e in osm if e["type"] == "node"}
    most = json.loads((ASSETS / "most.geojson").read_text(encoding="utf-8"))["features"]
    points |= {(f["geometry"]["coordinates"][1], f["geometry"]["coordinates"][0]) for f in atlas + most}
    return sorted(points)


def to_segment(p: Point, a: Point, b: Point) -> float:
    px, py = offset(a, p)
    bx, by = offset(a, b)
    length = bx * bx + by * by
    t = 0.0 if length == 0 else max(0.0, min(1.0, (px * bx + py * by) / length))
    return math.hypot(px - t * bx, py - t * by)


def walk(edges: dict, at: dict[int, Point], node: int, heading: float, length: float, rng: random.Random | None,
         backwards: bool) -> list[tuple[int, int]]:
    path: list[tuple[int, int]] = []
    seen = {node}
    while length > 0:
        options = []
        for other, speed, minor in edges[node]:
            if other in seen or at[other] == at[node]:
                continue
            h = bearing(at[other], at[node]) if backwards else bearing(at[node], at[other])
            if turn(h, heading) < 130:
                options.append((minor, turn(h, heading), other, speed, h))
        if not options:
            break
        options.sort()
        _, _, other, speed, heading = options[0] if rng is None or rng.random() < 0.5 else rng.choice(options)
        length -= distance(at[node], at[other])
        path.append((other, speed))
        seen.add(other)
        node = other
    return path


def main() -> None:
    roads = Roads()
    roads.apply_file(sys.argv[1], locations=True)
    grid: dict[tuple[int, int], list[tuple[int, int, int, bool]]] = defaultdict(list)
    for a, targets in roads.forward.items():
        for b, speed, minor in targets:
            pa, pb = roads.at[a], roads.at[b]
            steps = max(1, int(max(abs(pa[0] - pb[0]), abs(pa[1] - pb[1])) / CELL) + 1)
            cells = {
                (int((pa[0] + (pb[0] - pa[0]) * i / steps) / CELL), int((pa[1] + (pb[1] - pa[1]) * i / steps) / CELL))
                for i in range(steps + 1)
            }
            for cell in cells:
                grid[cell].append((a, b, speed, minor))

    lines: list[str] = []
    points = cameras()
    without_road = 0
    for camera in points:
        cy, cx = int(camera[0] / CELL), int(camera[1] / CELL)
        near = {
            (to_segment(camera, roads.at[a], roads.at[b]), minor, a, b, speed)
            for dy in (-1, 0, 1) for dx in (-1, 0, 1) for a, b, speed, minor in grid.get((cy + dy, cx + dx), [])
        }
        found = sorted(n for n in near if n[0] <= SNAP and roads.at[n[2]] != roads.at[n[3]])
        found = [n for n in found if not n[1]] or found
        if not found:
            without_road += 1
            continue
        nearest = bearing(roads.at[found[0][2]], roads.at[found[0][3]])
        headings: list[float] = []
        for _, _, a, b, speed in found:
            heading = bearing(roads.at[a], roads.at[b])
            # One route per driving direction is enough; the next segment of the same road adds nothing.
            if any(turn(heading, h) < 30 for h in headings):
                continue
            headings.append(heading)
            off = turn(heading, nearest)
            is_main = off < 30 or off > 150
            after = walk(roads.forward, roads.at, b, heading, DOWNSTREAM, None, False)
            variants = set()
            for variant in range(3):
                rng = random.Random(f"{camera}{variant}") if variant else None
                before = walk(roads.back, roads.at, a, heading, UPSTREAM, rng, True)
                # An edge's speed belongs to its start, so shift speeds by one while reversing.
                nodes = [n for n, _ in reversed(before)] + [a, b] + [n for n, _ in after]
                speeds = [s for _, s in reversed(before)] + [speed] + [s for _, s in after] + [speed]
                variants.add(" ".join(
                    f"{roads.at[n][0]:.5f},{roads.at[n][1]:.5f},{s}" for n, s in zip(nodes, speeds, strict=True)
                ))
            lines += [f"{camera[0]};{camera[1]};{int(is_main)};{route}" for route in sorted(variants)]
    out = Path(sys.argv[2])
    out.parent.mkdir(parents=True, exist_ok=True)
    with out.open("wb") as raw, gzip.GzipFile(fileobj=raw, mode="wb", mtime=0) as packed:
        packed.write("\n".join(lines).encode())
    print(f"{len(points)} positions, {without_road} without a road within {SNAP:.0f} m, {len(lines)} routes")


if __name__ == "__main__":
    main()
