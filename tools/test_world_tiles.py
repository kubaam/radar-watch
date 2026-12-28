"""python tools/test_world_tiles.py"""

import json
from pathlib import Path

from world_tiles import MIN_SECTION_METERS, meters, sections_of_ways, split, surveyed_sections, tile, without_copies


def node(id_: int, lat: float, lon: float, **tags: str) -> dict:
    return {"type": "node", "id": id_, "lat": lat, "lon": lon, "tags": tags}


assert tile(node(1, 50.1, 14.4)) == (50, 10)
assert tile(node(1, -33.9, -70.6)) == (-35, -75)
assert tile(node(1, 90, 180)) == (85, 175)

camera = node(1, 50.1, 14.99, highway="speed_camera", maxspeed="50", note="long text")
start = node(2, 50.1, 15.01)
relation = {
    "type": "relation", "id": 9, "tags": {"type": "enforcement", "enforcement": "maxspeed"},
    "members": [{"type": "node", "ref": 1, "role": "device"}, {"type": "node", "ref": 2, "role": "from"}, {"type": "way", "ref": 3, "role": ""}],
}
tiles = split([camera], [relation, start])
assert set(tiles) == {(50, 10)}, "the relation belongs where its device is"
elements = {(e["type"], e["id"]): e for e in tiles[50, 10]}
assert set(elements) == {("node", 1), ("relation", 9), ("node", 2)}
assert elements["node", 1]["tags"] == {"highway": "speed_camera", "maxspeed": "50"}
assert len(elements["relation", 9]["members"]) == 2

section = {**relation, "members": [{"type": "node", "ref": 2, "role": "from"}, {"type": "node", "ref": 1, "role": "to"}]}
tiles = split([camera], [section, start])
assert "tags" not in next(e for e in tiles[50, 15] if e["id"] == 1), "the camera must not be counted in two tiles"


def way(id_: int, nodes: list[int], **tags: str) -> dict:
    return {"type": "way", "id": id_, "nodes": nodes, "geometry": [{"lat": 50 + n / 1000, "lon": 14.4} for n in nodes], "tags": tags}


def ends(relation: dict, *ways: dict) -> set[tuple[int, int]]:
    return {(e["members"][0]["ref"], e["members"][1]["ref"]) for e in sections_of_ways([relation], list(ways)) if e["type"] == "relation"}


drawn = {
    "type": "relation", "id": 7, "tags": {"type": "enforcement", "enforcement": "average_speed"},
    "members": [{"type": "way", "ref": 1, "role": "section"}, {"type": "way", "ref": 2, "role": ""}],
}
assert ends(drawn, way(1, [10, 11, 15]), way(2, [20, 15])) == {(10, 20), (20, 10)}, "either way may be measured"
assert ends(drawn, way(1, [10, 15], oneway="yes"), way(2, [15, 20], highway="motorway")) == {(10, 20)}
assert ends(drawn, way(1, [10, 20], oneway="yes"), way(2, [40, 30], oneway="yes")) == {(10, 20), (40, 30)}, "both carriageways"
assert ends(drawn, way(1, [10, 11]), way(2, [11, 12])) == {(10, 12), (12, 10)}
assert ends(drawn, way(1, [10, 11])) == set(), "too short to be a section"
complete = {**drawn, "members": drawn["members"] + [{"type": "node", "ref": 10, "role": "from"}, {"type": "node", "ref": 20, "role": "to"}]}
assert ends(complete, way(1, [10, 20])) == set(), "its ends are known already"

found = sections_of_ways([drawn], [way(1, [10, 15], maxspeed="70"), way(2, [15, 20], maxspeed="70")])
assert len({e["id"] for e in found if e["type"] == "relation"}) == 2
assert {e["tags"]["maxspeed"] for e in found if e["type"] == "relation"} == {"70"}, "the limit of the road"
assert {e["type"] for e in split([], found)[50, 10]} == {"node", "relation"}

# Around 49.8986, 14.6021 the map has an exact relation and an older one that holds only a part of the same road.
exact = {
    "type": "relation", "id": 20044698, "tags": {"type": "enforcement", "enforcement": "average_speed"},
    "members": [{"type": "node", "ref": 1, "role": "from"}, {"type": "node", "ref": 2, "role": "to"}],
}
known = [node(1, 50.0, 14.4), node(2, 50.013, 14.4), exact]
part = sections_of_ways([drawn], [way(1, [9, 11]), way(2, [11, 12])])
left = [e for e in without_copies(part, known) if e["type"] == "relation"]
assert [e["members"][0]["ref"] for e in left] == [12], "only the opposite direction is news"
aside = sections_of_ways([drawn], [way(1, [20, 25])])
assert without_copies(aside, known) == aside, "a section further on stays"

survey = [{"name": "A", "from": [50.1, 14.1], "to": [50.11, 14.1], "limit": 50, "both": True}, {"name": "B", "from": [50.2, 14.1], "to": [50.21, 14.1], "limit": None, "both": False}]
found = split([], surveyed_sections(survey))[50, 10]
relations = [e for e in found if e["type"] == "relation"]
assert [r["tags"].get("maxspeed") for r in relations] == ["50", "50", None]
assert len({e["id"] for e in found if e["type"] == "node"}) == 6
for entry in json.loads((Path(__file__).parent / "sections.json").read_text(encoding="utf-8")):
    start, end = ({"lat": lat, "lon": lon} for lat, lon in (entry["from"], entry["to"]))
    assert MIN_SECTION_METERS <= meters(start, end) < 15_000, entry["name"]
print("OK")
