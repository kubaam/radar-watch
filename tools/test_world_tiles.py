"""python tools/test_world_tiles.py"""

from world_tiles import split, tile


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
print("OK")
