#!/usr/bin/env python3
"""
Builds the bundled offline road graph (app/src/main/assets/road_graph/taguig.rcg, which now holds Taguig and Makati) from OpenStreetMap.

Usage:
  1. Download drivable roads inside the city's administrative border (Overpass API). Taguig and Makati are
     city-level boundary relations; admin_level 6 keeps out same-named barangays and the like:

       [out:json][timeout:180];
       (
         area["name"="Taguig"]["boundary"="administrative"]["admin_level"="6"];
         area["name"="Makati"]["boundary"="administrative"]["admin_level"="6"];
       )->.city;
       way["highway"~"^(motorway|motorway_link|trunk|trunk_link|primary|primary_link|secondary|secondary_link|tertiary|tertiary_link|unclassified|residential|living_street)$"]["access"!~"^(no|private)$"](area.city);
       out geom;

     e.g. curl -A "your-app/1.0" --data-urlencode data@query.txt https://overpass-api.de/api/interpreter -o roads.json

     A road that crosses the border is returned whole, so it pokes a little past the line.
     (To use a rectangle instead, swap the area line for a bounding box on the way line, e.g.
     (14.488,121.031,14.578,121.119).) If the result is empty, check the relation's admin_level
     on openstreetmap.org and adjust.

  2. python3 tools/build_road_graph.py roads.json app/src/main/assets/road_graph/taguig.rcg

Every OSM vertex becomes a graph node, one-way rules become directed edges, and only the largest
strongly connected component is kept, so any node can reach any other (no dead-end islands to snap
onto). The output format is documented on RoadGraphIO in RoadGraph.kt.
Data (c) OpenStreetMap contributors, ODbL.
"""
import json
import struct
import sys

# Must match RoadClass in RoadGraph.kt
CLASS = {
    "motorway": 0, "trunk": 1, "primary": 2, "secondary": 3, "tertiary": 4,
    "unclassified": 5, "residential": 6, "living_street": 7,
}
LINK = 8
E6 = 1_000_000


def road_class(tags):
    hw = tags.get("highway", "")
    if hw.endswith("_link"):
        return LINK
    return CLASS.get(hw)


def direction(tags, cls):
    """'both', 'forward' or 'backward' for a way, from its oneway-related tags."""
    ow = tags.get("oneway", "")
    if ow in ("yes", "true", "1"):
        return "forward"
    if ow == "-1":
        return "backward"
    if ow in ("no", "false", "0"):
        return "both"
    if tags.get("junction") in ("roundabout", "circular"):
        return "forward"
    if tags.get("highway") in ("motorway", "motorway_link"):
        return "forward"
    return "both"


def main(src, dst):
    with open(src) as f:
        elements = json.load(f)["elements"]

    index = {}                       # OSM node id -> graph index
    coords = []                      # (lat_e6, lon_e6)
    edges = {}                       # (from, to) -> class (fastest kept)

    def node(osm_id, pt):
        i = index.get(osm_id)
        if i is None:
            i = index[osm_id] = len(coords)
            coords.append((round(pt["lat"] * E6), round(pt["lon"] * E6)))
        return i

    def add(a, b, cls):
        # Keep the fastest class if two ways share a segment; ignore zero-length self loops
        if a != b and cls < edges.get((a, b), 99):
            edges[(a, b)] = cls

    for el in elements:
        if el.get("type") != "way" or "geometry" not in el or "nodes" not in el:
            continue
        tags = el.get("tags", {})
        cls = road_class(tags)
        if cls is None:
            continue
        way_dir = direction(tags, cls)
        ids = el["nodes"]
        geom = el["geometry"]
        if len(ids) != len(geom):
            continue
        for k in range(len(ids) - 1):
            if geom[k] is None or geom[k + 1] is None:   # vertex outside the query box
                continue
            a = node(ids[k], geom[k])
            b = node(ids[k + 1], geom[k + 1])
            if way_dir in ("both", "forward"):
                add(a, b, cls)
            if way_dir in ("both", "backward"):
                add(b, a, cls)

    n = len(coords)
    out_adj = [[] for _ in range(n)]
    in_adj = [[] for _ in range(n)]
    for (a, b) in edges:
        out_adj[a].append(b)
        in_adj[b].append(a)

    # Largest strongly connected component (Kosaraju, iterative)
    order, seen = [], [False] * n
    for s in range(n):
        if seen[s]:
            continue
        seen[s] = True
        stack = [(s, 0)]
        while stack:
            v, i = stack.pop()
            if i < len(out_adj[v]):
                stack.append((v, i + 1))
                w = out_adj[v][i]
                if not seen[w]:
                    seen[w] = True
                    stack.append((w, 0))
            else:
                order.append(v)
    comp = [-1] * n
    sizes = []
    for s in reversed(order):
        if comp[s] != -1:
            continue
        cid = len(sizes)
        comp[s] = cid
        size, stack = 0, [s]
        while stack:
            v = stack.pop()
            size += 1
            for w in in_adj[v]:
                if comp[w] == -1:
                    comp[w] = cid
                    stack.append(w)
        sizes.append(size)
    keep_comp = max(range(len(sizes)), key=lambda c: sizes[c])

    remap = {}
    for v in range(n):
        if comp[v] == keep_comp:
            remap[v] = len(remap)
    new_coords = [None] * len(remap)
    for v, nv in remap.items():
        new_coords[nv] = coords[v]
    new_out = [[] for _ in range(len(remap))]
    for (a, b), cls in edges.items():
        if a in remap and b in remap:
            new_out[remap[a]].append((remap[b], cls))

    m = sum(len(x) for x in new_out)
    assert all(len(x) <= 255 for x in new_out), "a node has more than 255 outgoing edges"
    with open(dst, "wb") as f:
        f.write(b"RCG1")
        f.write(struct.pack(">ii", len(new_coords), m))
        f.write(struct.pack(">%di" % len(new_coords), *[c[0] for c in new_coords]))
        f.write(struct.pack(">%di" % len(new_coords), *[c[1] for c in new_coords]))
        f.write(bytes(len(x) for x in new_out))
        for lst in new_out:
            for (to, cls) in lst:
                f.write(struct.pack(">iB", to, cls))
    print("ways read: %d | nodes %d -> kept %d (largest connected part) | edges %d | %s: %.1f KB" % (
        sum(1 for e in elements if e.get("type") == "way"), n, len(new_coords), m, dst,
        (4 + 8 + len(new_coords) * 9 + m * 5) / 1024))


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(sys.argv[1], sys.argv[2])
