"""List Czech towns and villages for the labels on the map: latitude, longitude, rank and name, the biggest first.

    osmium tags-filter czech-republic-latest.osm.pbf n/place=city,town,village -o places.pbf
    python make_places.py places.pbf app/src/main/assets/places_cz.tsv

Needs: python3-pyosmium
"""

import sys
from pathlib import Path

import osmium

RANKS = {"city": 0, "town": 1, "village": 2}


class Places(osmium.SimpleHandler):
    def __init__(self) -> None:
        super().__init__()
        self.rows: list[tuple[int, int, str, float, float]] = []

    def node(self, node: osmium.osm.Node) -> None:
        rank, name = RANKS.get(node.tags.get("place")), node.tags.get("name")
        if rank is None or not name:
            return
        population = node.tags.get("population", "")
        self.rows.append((rank, -int(population) if population.isdecimal() else 0, name, node.location.lat, node.location.lon))


def main() -> None:
    places = Places()
    places.apply_file(sys.argv[1])
    if not places.rows:
        raise SystemExit("no places found in the extract")
    lines = [f"{lat:.4f}\t{lon:.4f}\t{rank}\t{name}\n" for rank, _, name, lat, lon in sorted(places.rows)]
    Path(sys.argv[2]).write_text("".join(lines), encoding="utf-8", newline="\n")
    print(f"{len(lines)} places")


if __name__ == "__main__":
    main()
