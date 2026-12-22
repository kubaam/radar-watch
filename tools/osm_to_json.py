"""Convert an OSM XML extract of speed cameras to Overpass-style JSON (the app's offline seed).

    osmium tags-filter czech-republic-latest.osm.pbf n/highway=speed_camera r/type=enforcement -o cams.osm
    python osm_to_json.py cams.osm app/src/main/assets/osm_cz.json
"""

import json
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

KEPT_TAGS = {"highway", "enforcement", "type", "maxspeed", "direction", "camera:direction"}


def tags(element: ET.Element) -> dict[str, str]:
    return {t.attrib["k"]: t.attrib["v"] for t in element.iter("tag") if t.attrib["k"] in KEPT_TAGS}


def main() -> None:
    root = ET.parse(sys.argv[1]).getroot()
    relations = [
        {
            "type": "relation",
            "id": int(r.attrib["id"]),
            "tags": tags(r),
            "members": [
                {"type": m.attrib["type"], "ref": int(m.attrib["ref"]), "role": m.attrib["role"]}
                for m in r.iter("member")
                if m.attrib["type"] == "node"
            ],
        }
        for r in root.iter("relation")
        if tags(r).get("type") == "enforcement"
    ]
    used = {m["ref"] for r in relations for m in r["members"]}
    nodes = []
    for n in root.iter("node"):
        node_tags = tags(n)
        if node_tags.get("highway") != "speed_camera" and int(n.attrib["id"]) not in used:
            continue
        node = {
            "type": "node",
            "id": int(n.attrib["id"]),
            "lat": round(float(n.attrib["lat"]), 6),
            "lon": round(float(n.attrib["lon"]), 6),
        }
        if node_tags:
            node["tags"] = node_tags
        nodes.append(node)
    if not nodes:
        raise SystemExit("no cameras found in the extract")
    Path(sys.argv[2]).write_text(
        json.dumps({"elements": nodes + relations}, ensure_ascii=False, separators=(",", ":")), encoding="utf-8"
    )
    print(f"{len(nodes)} nodes, {len(relations)} relations")


if __name__ == "__main__":
    main()
