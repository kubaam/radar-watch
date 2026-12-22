"""Drive a connected phone past a real camera using Android's test location provider.

    python simulate_drive.py <OSM relation id> [km/h] [--adb path]

The route runs straight along the relation's from->to line, 1200 m before and 500 m after it.
The real GPS is restored at the end, also after Ctrl+C.
"""

import argparse
import json
import math
import subprocess
from pathlib import Path

METERS_PER_DEGREE = 111_195
SEED = Path(__file__).parent.parent / "app/src/main/assets/osm_cz.json"
CLEANUP = (
    "cmd location providers remove-test-provider gps; "
    "appops set com.android.shell android:mock_location default"
)


def route(relation_id: int, kph: float) -> list[tuple[float, float]]:
    elements = json.loads(SEED.read_text(encoding="utf-8"))["elements"]
    nodes = {e["id"]: e for e in elements if e["type"] == "node"}
    relation = next(e for e in elements if e["type"] == "relation" and e["id"] == relation_id)
    roles = {m["role"]: nodes[m["ref"]] for m in relation["members"] if m["ref"] in nodes}
    start, end = roles["from"], roles.get("to") or roles["device"]
    east = METERS_PER_DEGREE * math.cos(math.radians(start["lat"]))
    dx, dy = (end["lon"] - start["lon"]) * east, (end["lat"] - start["lat"]) * METERS_PER_DEGREE
    length = math.hypot(dx, dy)
    print(f"{relation['tags']}, {length:.0f} m long")
    step = kph / 3.6
    points = []
    position = -1200.0
    while position < length + 500:
        points.append(
            (start["lat"] + dy / length * position / METERS_PER_DEGREE, start["lon"] + dx / length * position / east)
        )
        position += step
    return points


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("relation", type=int)
    parser.add_argument("kph", type=float, nargs="?", default=50)
    parser.add_argument("--adb", default="adb")
    args = parser.parse_args()

    points = route(args.relation, args.kph)
    print(f"{len(points)} s at {args.kph:.0f} km/h")
    script = ["appops set com.android.shell android:mock_location allow", "cmd location providers add-test-provider gps",
              "cmd location providers set-test-provider-enabled gps true", "next=$(date +%s%3N)"]
    for lat, lon in points:
        # Pace by the clock, because the command itself takes a noticeable part of a second.
        script.append(
            f"cmd location providers set-test-provider-location gps --location {lat:.6f},{lon:.6f} --accuracy 5; "
            "next=$((next + 1000)); left=$((next - $(date +%s%3N))); [ $left -gt 0 ] && usleep $((left * 1000))"
        )
    try:
        subprocess.run([args.adb, "shell"], input="\n".join(script) + "\n", text=True, check=True, timeout=len(points) * 3 + 60)
    finally:
        subprocess.run([args.adb, "shell", CLEANUP], check=True, timeout=30)


if __name__ == "__main__":
    main()
