"""Split the speed cameras of the whole world (OpenStreetMap, ODbL) into 5 degree tiles for the app.

    python world_tiles.py <output folder>

Every tile exists, also an empty one, so that a missing file always means a broken source.
"""

import json
import math
import sys
import urllib.parse
import urllib.request
from collections import defaultdict
from pathlib import Path

DEGREES = 5
OVERPASS = "https://overpass-api.de/api/interpreter"
CAMERAS = '[out:json][timeout:180];node["highway"="speed_camera"];out body qt;'
RELATIONS = (
    '[out:json][timeout:180];relation["type"="enforcement"]["enforcement"~"^(maxspeed|average_speed|traffic_signals)$"];'
    "out body qt;node(r);out skel qt;"
)
KEPT_TAGS = {"highway", "enforcement", "type", "maxspeed", "direction", "camera:direction"}
# The world had 80 000 and 34 800 in December 2026. Much less means a broken answer.
MIN_CAMERAS, MIN_RELATIONS = 64_000, 27_000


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


def main() -> None:
    target = Path(sys.argv[1])
    target.mkdir(parents=True, exist_ok=True)
    cameras, related = download(CAMERAS), download(RELATIONS)
    relations = sum(e["type"] == "relation" for e in related)
    print(f"{len(cameras)} cameras, {relations} relations")
    if len(cameras) < MIN_CAMERAS or relations < MIN_RELATIONS:
        sys.exit("Suspiciously few, keeping the old data")
    tiles = split(cameras, related)
    for lat in range(-90, 90, DEGREES):
        for lon in range(-180, 180, DEGREES):
            text = json.dumps({"elements": tiles.get((lat, lon), [])}, ensure_ascii=False, separators=(",", ":"))
            (target / f"{lat}_{lon}.json").write_text(text, encoding="utf-8")


if __name__ == "__main__":
    main()
