#!/usr/bin/env python3
"""
Builds the bundled offline road graph (app/src/main/assets/road_graph/taguig.rcg, which now holds Taguig and Pateros) from OpenStreetMap.

Usage:
  1. Download each city's drivable roads inside its administrative border (Overpass API), one
     file per city so every road knows which city it is in. admin_level 6 is a city or
     municipality in the Philippines and keeps out same-named barangays and the like. For Taguig:

       [out:json][timeout:180];
       area["name"="Taguig"]["boundary"="administrative"]["admin_level"="6"]->.city;
       way["highway"~"^(motorway|motorway_link|trunk|trunk_link|primary|primary_link|secondary|secondary_link|tertiary|tertiary_link|unclassified|residential|living_street|service)$"]["access"!~"^(no|private)$"]["service"!~"^(parking_aisle|driveway|drive-through)$"](area.city);
       out geom;

     e.g. curl -A "your-app/1.0" --data-urlencode data@query.txt https://overpass-api.de/api/interpreter -o roads_taguig.json
     and the same with "Pateros" for roads_pateros.json.

     A road that crosses the border is returned whole, so it pokes a little past the line; one
     returned for two cities counts for the first one listed in step 2. If a result is empty,
     check the relation's admin_level on openstreetmap.org and adjust.

  2. python3 tools/build_road_graph.py app/src/main/assets/road_graph/taguig.rcg \
         Taguig=roads_taguig.json Pateros=roads_pateros.json

Every OSM vertex becomes a graph node, one-way rules become directed edges, and only the largest
strongly connected component is kept, so any node can reach any other (no dead-end islands to snap
onto). The output format is documented on RoadGraphIO in RoadGraph.kt.
Data (c) OpenStreetMap contributors, ODbL.
"""
import json
import os
import struct
import sys

# Must match RoadClass in RoadGraph.kt
CLASS = {
    "motorway": 0, "trunk": 1, "primary": 2, "secondary": 3, "tertiary": 4,
    "unclassified": 5, "residential": 6, "living_street": 7, "service": 9,
}
LINK = 8
E6 = 1_000_000


def road_class(tags):
    hw = tags.get("highway", "")
    if hw.endswith("_link"):
        return LINK
    return CLASS.get(hw)


def street_name(tags):
    """The street's name, else its route number (e.g. "C-5"), else empty."""
    return (tags.get("name") or tags.get("ref") or "").strip()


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


def report_dropped(n, edges, coords, comp, keep_comp):
    """Lists the road pieces left out for not being part of the main network, so gaps can be fixed in OSM."""
    parent = list(range(n))

    def find(x):
        while parent[x] != x:
            parent[x] = parent[parent[x]]
            x = parent[x]
        return x

    for (a, b) in edges:
        if comp[a] != keep_comp and comp[b] != keep_comp:
            parent[find(a)] = find(b)
    groups = {}
    for v in range(n):
        if comp[v] != keep_comp:
            groups.setdefault(find(v), []).append(v)
    ranked = sorted(groups.values(), key=len, reverse=True)
    print("left out: %d nodes in %d separate pieces; largest:" % (sum(len(g) for g in ranked), len(ranked)))
    for g in ranked[:5]:
        lat = sum(coords[v][0] for v in g) / len(g) / E6
        lon = sum(coords[v][1] for v in g) / len(g) / E6
        print("  %d nodes near %.5f, %.5f" % (len(g), lat, lon))


def main(dst, sources):
    """[sources]: (city name, Overpass JSON file) pairs, most important city first."""
    elements = []
    cities = [""]                    # city index 0 means "unknown"
    for city, src in sources:
        with open(src) as f:
            for el in json.load(f)["elements"]:
                el["_city"] = len(cities)
                elements.append(el)
        cities.append(city)

    index = {}                       # OSM node id -> graph index
    coords = []                      # (lat_e6, lon_e6)
    edges = {}                       # (from, to) -> (class, street name, city) (fastest class kept)

    def node(osm_id, pt):
        i = index.get(osm_id)
        if i is None:
            i = index[osm_id] = len(coords)
            coords.append((round(pt["lat"] * E6), round(pt["lon"] * E6)))
        return i

    def add(a, b, cls, name, city):
        # Keep the fastest class if two ways share a segment (the first city on a tie); ignore zero-length self loops
        if a != b and cls < edges.get((a, b), (99, "", 0))[0]:
            edges[(a, b)] = (cls, name, city)

    for el in elements:
        if el.get("type") != "way" or "geometry" not in el or "nodes" not in el:
            continue
        tags = el.get("tags", {})
        cls = road_class(tags)
        if cls is None:
            continue
        way_dir = direction(tags, cls)
        name = street_name(tags)
        city = el["_city"]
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
                add(a, b, cls, name, city)
            if way_dir in ("both", "backward"):
                add(b, a, cls, name, city)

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

    report_dropped(n, edges, coords, comp, keep_comp)

    remap = {}
    for v in range(n):
        if comp[v] == keep_comp:
            remap[v] = len(remap)
    new_coords = [None] * len(remap)
    for v, nv in remap.items():
        new_coords[nv] = coords[v]
    new_out = [[] for _ in range(len(remap))]
    names = [""]                      # name index 0 means "no name"
    name_index = {"": 0}
    for (a, b), (cls, name, city) in edges.items():
        if a in remap and b in remap:
            if name not in name_index:
                name_index[name] = len(names)
                names.append(name)
            new_out[remap[a]].append((remap[b], cls, name_index[name], city))
    assert len(names) <= 65535, "more street names than the format allows"

    m = sum(len(x) for x in new_out)
    assert all(len(x) <= 255 for x in new_out), "a node has more than 255 outgoing edges"
    with open(dst, "wb") as f:
        f.write(b"RCG3")
        f.write(struct.pack(">ii", len(new_coords), m))
        f.write(struct.pack(">%di" % len(new_coords), *[c[0] for c in new_coords]))
        f.write(struct.pack(">%di" % len(new_coords), *[c[1] for c in new_coords]))
        f.write(bytes(len(x) for x in new_out))
        for lst in new_out:
            for (to, cls, name, city) in lst:
                f.write(struct.pack(">iBHB", to, cls, name, city))
        for table in (names, cities):
            f.write(struct.pack(">i", len(table)))
            for text in table[1:]:
                raw = text.encode("utf-8")
                f.write(struct.pack(">H", len(raw)) + raw)
    print("ways read: %d | nodes %d -> kept %d (largest connected part) | edges %d | %s: %.1f KB" % (
        sum(1 for e in elements if e.get("type") == "way"), n, len(new_coords), m, dst,
        os.path.getsize(dst) / 1024))
    print("street names: %d" % (len(names) - 1))


if __name__ == "__main__":
    pairs = [a.split("=", 1) for a in sys.argv[2:]]
    if len(sys.argv) < 3 or any(len(p) != 2 for p in pairs):
        sys.exit(__doc__)
    main(sys.argv[1], [(city, path) for city, path in pairs])
