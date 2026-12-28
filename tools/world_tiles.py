"""Split the speed cameras of the whole world (OpenStreetMap, ODbL) into 5 degree tiles for the app.

    python world_tiles.py <output folder>

Every tile exists, also an empty one, so that a missing file always means a broken source.
"""

import json
import math
import sys
import urllib.parse
import urllib.request
from collections import Counter, defaultdict
from pathlib import Path

DEGREES = 5
OVERPASS = "https://overpass-api.de/api/interpreter"
CAMERAS = '[out:json][timeout:180];node["highway"="speed_camera"];out body qt;'
RELATIONS = (
    '[out:json][timeout:180];relation["type"="enforcement"]["enforcement"~"^(maxspeed|average_speed|traffic_signals)$"];'
    "out body qt;node(r);out skel qt;"
)
# Some sections are drawn only as the measured road, without their start and end.
WAYS = '[out:json][timeout:180];relation["type"="enforcement"]["enforcement"="average_speed"];way(r);out geom qt;'
KEPT_TAGS = {"highway", "enforcement", "type", "maxspeed", "direction", "camera:direction"}
# The world had 80 000 and 34 800 in December 2026. Much less means a broken answer.
MIN_CAMERAS, MIN_RELATIONS = 64_000, 27_000
MIN_SECTION_METERS = 200
# A made-up section this close to an exact one in the same direction is the same one; the app has the same detour.
COPY_DEGREES, COPY_METERS = 40, 150
# Far above the ids of OpenStreetMap.
MADE_UP_ID = 10**12


def download(query: str) -> list[dict]:
    body = urllib.parse.urlencode({"data": query}).encode()
    request = urllib.request.Request(OVERPASS, body, {"User-Agent": "radar-watch-data/1.0"})
    with urllib.request.urlopen(request, timeout=240) as answer:
        root = json.load(answer)
    if "error" in root.get("remark", ""):
        raise RuntimeError(root["remark"])
    return root["elements"]


def tile(node: dict) -> tuple[int, int]:
    lat = min(math.floor(node["lat"] / DEGREES) * DEGREES, 90 - DEGREES)
    lon = min(math.floor(node["lon"] / DEGREES) * DEGREES, 180 - DEGREES)
    return lat, lon


def slim(element: dict) -> dict:
    kept = {k: element[k] for k in ("type", "id", "lat", "lon") if k in element}
    tags = {k: v for k, v in element.get("tags", {}).items() if k in KEPT_TAGS}
    if tags:
        kept["tags"] = tags
    if "members" in element:
        kept["members"] = [m for m in element["members"] if m["type"] == "node"]
    return kept


def split(cameras: list[dict], related: list[dict]) -> dict[tuple[int, int], list[dict]]:
    """A relation goes with all its nodes to every tile that holds one of its devices, or its start when it has none."""
    nodes = {e["id"]: e for e in related if e["type"] == "node"} | {e["id"]: e for e in cameras}
    tiles: dict[tuple[int, int], dict[tuple[str, int], dict]] = defaultdict(dict)
    for camera in cameras:
        tiles[tile(camera)]["node", camera["id"]] = slim(camera)
    for relation in (e for e in related if e["type"] == "relation"):
        members = [m for m in relation.get("members", []) if m["type"] == "node" and m["ref"] in nodes]
        roles = defaultdict(list)
        for member in members:
            roles[member["role"]].append(nodes[member["ref"]])
        if not roles["from"]:
            continue  # The app cannot tell which way it measures and uses the bare camera.
        for key in {tile(node) for node in roles["device"] or roles["from"][:1]}:
            tiles[key]["relation", relation["id"]] = slim(relation)
            for member in members:
                node = nodes[member["ref"]]
                # A camera of the neighbouring tile comes only as a place, or the app would count it twice.
                tiles[key].setdefault(("node", node["id"]), slim(node if tile(node) == key else {**node, "tags": {}}))
    return {key: list(elements.values()) for key, elements in tiles.items()}


def meters(a: dict, b: dict) -> float:
    east = math.radians(b["lon"] - a["lon"]) * math.cos(math.radians(a["lat"]))
    return math.hypot(math.radians(b["lat"] - a["lat"]), east) * 6_371_000


def course(a: dict, b: dict) -> float:
    east = (b["lon"] - a["lon"]) * math.cos(math.radians(a["lat"]))
    return math.degrees(math.atan2(east, b["lat"] - a["lat"]))


def is_one_way(way: dict) -> bool:
    tags = way.get("tags", {})
    return tags.get("oneway") == "yes" or (tags.get("highway") == "motorway" and "oneway" not in tags)


def chains(ways: list[dict]) -> list[list[dict]]:
    """Ways that touch at their ends belong to one stretch of road."""
    found: list[list[dict]] = []
    for way in ways:
        ends = {way["nodes"][0], way["nodes"][-1]}
        touching = [c for c in found if any(ends & {w["nodes"][0], w["nodes"][-1]} for w in c)]
        found = [c for c in found if c not in touching] + [[way, *(w for c in touching for w in c)]]
    return found


def sections_of_ways(relations: list[dict], ways: list[dict]) -> list[dict]:
    """Relations with `from` and `to`, and those nodes, for average-speed relations that hold only ways."""
    by_id = {way["id"]: way for way in ways}
    made: list[dict] = []
    for relation in relations:
        members = relation.get("members", [])
        if relation["tags"].get("enforcement") != "average_speed" or {"from", "to"} <= {m["role"] for m in members}:
            continue
        ids = dict.fromkeys(m["ref"] for m in members if m["type"] == "way" and m["ref"] in by_id)
        pairs = []
        for chain in chains([by_id[i] for i in ids]):
            touches = Counter(end for way in chain for end in (way["nodes"][0], way["nodes"][-1]))
            ends = [node for node, count in touches.items() if count == 1]
            if len(ends) != 2:
                continue  # A junction or a circle: nobody can say where it starts.
            places = {n: {"type": "node", "id": n, **g} for way in chain for n, g in zip(way["nodes"], way["geometry"]) if n in ends}
            limits = {way.get("tags", {}).get("maxspeed") for way in chain}
            tags = {"maxspeed": limits.pop()} if len(limits) == 1 and None not in limits else {}
            directions = [ends, ends[::-1]]
            if all(map(is_one_way, chain)):
                directions = [d for d in directions if d[0] in {way["nodes"][0] for way in chain} and d[1] in {way["nodes"][-1] for way in chain}]
            if meters(places[ends[0]], places[ends[1]]) >= MIN_SECTION_METERS:
                pairs += [(start, end, places, tags) for start, end in directions]
        for number, (start, end, places, tags) in enumerate(pairs, 1):
            made += [places[start], places[end], {
                "type": "relation", "id": number * MADE_UP_ID + relation["id"], "tags": tags | relation["tags"],
                "members": [{"type": "node", "ref": start, "role": "from"}, {"type": "node", "ref": end, "role": "to"}],
            }]
    return made


def without_copies(drawn: list[dict], related: list[dict]) -> list[dict]:
    """Leaves out made-up sections along one that OpenStreetMap holds exactly: the app would announce both."""
    nodes = {e["id"]: e for e in [*related, *drawn] if e["type"] == "node"}

    def ends(relation: dict) -> tuple[dict, dict] | None:
        first = {m["role"]: nodes.get(m["ref"]) for m in reversed(relation.get("members", []))}
        return (first["from"], first["to"]) if first.get("from") and first.get("to") else None

    exact = [ends(e) for e in related if e["type"] == "relation" and e["tags"].get("enforcement") == "average_speed"]

    def is_copy(start: dict, end: dict) -> bool:
        return any(
            abs((course(start, end) - course(*known) + 180) % 360 - 180) <= COPY_DEGREES
            and all(meters(known[0], place) + meters(place, known[1]) - meters(*known) < COPY_METERS for place in (start, end))
            for known in exact if known
        )

    return [e for e in drawn if e["type"] == "node" or not is_copy(*ends(e))]


def surveyed_sections(entries: list[dict]) -> list[dict]:
    """Sections from surveys that the authorities have published and OpenStreetMap does not hold yet."""
    made: list[dict] = []
    for entry in entries:
        for start, end in [(entry["from"], entry["to"])] + ([(entry["to"], entry["from"])] if entry["both"] else []):
            first = 100 * MADE_UP_ID + len(made)
            made += [{"type": "node", "id": first + i, "lat": lat, "lon": lon} for i, (lat, lon) in enumerate((start, end))]
            made.append({
                "type": "relation", "id": first,
                "tags": {"type": "enforcement", "enforcement": "average_speed"} | ({"maxspeed": str(entry["limit"])} if entry["limit"] else {}),
                "members": [{"type": "node", "ref": first, "role": "from"}, {"type": "node", "ref": first + 1, "role": "to"}],
            })
    return made


def main() -> None:
    target = Path(sys.argv[1])
    target.mkdir(parents=True, exist_ok=True)
    cameras, related = download(CAMERAS), download(RELATIONS)
    relations = sum(e["type"] == "relation" for e in related)
    print(f"{len(cameras)} cameras, {relations} relations")
    if len(cameras) < MIN_CAMERAS or relations < MIN_RELATIONS:
        sys.exit("Suspiciously few, keeping the old data")
    drawn = without_copies(sections_of_ways([e for e in related if e["type"] == "relation"], download(WAYS)), related)
    print(f"{sum(e['type'] == 'relation' for e in drawn)} sections known only as a road")
    surveyed = surveyed_sections(json.loads((Path(__file__).parent / "sections.json").read_text(encoding="utf-8")))
    tiles = split(cameras, related + drawn + surveyed)
    for lat in range(-90, 90, DEGREES):
        for lon in range(-180, 180, DEGREES):
            text = json.dumps({"elements": tiles.get((lat, lon), [])}, ensure_ascii=False, separators=(",", ":"))
            (target / f"{lat}_{lon}.json").write_text(text, encoding="utf-8")


if __name__ == "__main__":
    main()
