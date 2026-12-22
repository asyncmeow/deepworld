"""Checks the Last Village in a saved shadow dimension. Usage: town-check.py <region dir> <cx> <cz> <radius>"""
import math
import sys
import anvil

region_dir, CX, CZ, R = sys.argv[1], int(sys.argv[2]), int(sys.argv[3]), int(sys.argv[4])
Y0, Y1 = -2032, -1900

regions = {}
blocks = {}  # (x,y,z) -> (name, props)


def region(rx, rz):
    if (rx, rz) not in regions:
        try:
            regions[(rx, rz)] = anvil.Region.from_file(f"{region_dir}/r.{rx}.{rz}.mca")
        except FileNotFoundError:
            regions[(rx, rz)] = None
    return regions[(rx, rz)]


def load_chunk(cx, cz):
    reg = region(cx >> 5, cz >> 5)
    if reg is None:
        return
    try:
        data = reg.chunk_data(cx & 31, cz & 31)
    except Exception:
        return
    if data is None:
        return
    for sec in data["sections"]:
        sy = sec["Y"].value
        if sy * 16 + 15 < Y0 or sy * 16 > Y1 or "block_states" not in sec:
            continue
        bs = sec["block_states"]
        palette = []
        for p in bs["palette"]:
            if hasattr(p, "keys") and "id" in p.keys():
                props = p["properties"] if "properties" in p.keys() else None
                palette.append((p["id"].value.replace("minecraft:", "").replace("deepworld:", ""),
                                {t.name: t.value for t in props.tags} if props is not None else {}))
            elif hasattr(p, "keys"):
                palette.append((p.tags[0].value.replace("minecraft:", "").replace("deepworld:", ""), {}))
            else:
                palette.append((p.value.replace("minecraft:", "").replace("deepworld:", ""), {}))
        if "data" not in bs:
            for i in range(4096):
                pass
            if palette[0][0] != "air":
                for i in range(4096):
                    blocks[(cx * 16 + (i & 15), sy * 16 + (i >> 8), cz * 16 + ((i >> 4) & 15))] = palette[0]
            continue
        bits = max(4, (len(palette) - 1).bit_length())
        per = 64 // bits
        mask = (1 << bits) - 1
        longs = bs["data"].value
        for i in range(4096):
            v = (longs[i // per] & 0xFFFFFFFFFFFFFFFF) >> ((i % per) * bits) & mask
            b = palette[v]
            if b[0] != "air":
                blocks[(cx * 16 + (i & 15), sy * 16 + (i >> 8), cz * 16 + ((i >> 4) & 15))] = b


for cx in range((CX - R) >> 4, ((CX + R) >> 4) + 1):
    for cz in range((CZ - R) >> 4, ((CZ + R) >> 4) + 1):
        load_chunk(cx, cz)

AIR = ("air", {})


def at(x, y, z):
    return blocks.get((x, y, z), AIR)


def name(x, y, z):
    return at(x, y, z)[0]


def solid(n):
    return n not in ("air", "cave_air", "water", "lava", "iron_chain", "lantern", "cave_vines", "cave_vines_plant", "glow_lichen")


counts = {}
for (x, y, z), (n, p) in blocks.items():
    counts[n] = counts.get(n, 0) + 1
print("blocks:", {k: counts.get(k, 0) for k in ["stone_bricks", "cracked_stone_bricks", "iron_chain", "lantern", "scaffolding",
      "bell", "bookshelf", "lectern", "lava", "water", "spruce_door", "dark_oak_door", "mangrove_door", "chest", "barrel"]})
print("lava in area:", counts.get("lava", 0))

# Chains: the top of each chain run should be just under a solid block.
chain_tops = [(x, y, z) for (x, y, z), (n, p) in blocks.items() if n == "iron_chain" and name(x, y + 1, z) != "iron_chain"]
floating = [c for c in chain_tops if not solid(name(c[0], c[1] + 1, c[2]))]
print(f"chain runs: {len(chain_tops)}, floating tops: {len(floating)}", floating[:5])

# Hanging lanterns need something above; standing ones something below.
hang_bad, stand_bad = [], []
for (x, y, z), (n, p) in blocks.items():
    if n != "lantern":
        continue
    if p.get("hanging") == "true":
        if name(x, y + 1, z) == "air":
            hang_bad.append((x, y, z))
    elif name(x, y - 1, z) == "air":
        stand_bad.append((x, y, z))
print(f"lanterns: hanging unsupported {len(hang_bad)} {hang_bad[:5]}, standing unsupported {len(stand_bad)} {stand_bad[:5]}")

# Streets: paving within the town, exposed (air above) or covered.
pave = ("stone_bricks", "cracked_stone_bricks", "mossy_stone_bricks", "polished_andesite")
exposed = covered = 0
for (x, y, z), (n, p) in blocks.items():
    if n in pave and (x - CX) ** 2 + (z - CZ) ** 2 < 95 ** 2:
        above = name(x, y + 1, z)
        if above == "air":
            exposed += 1
        elif solid(above) and above not in pave:
            covered += 1
print(f"paving: exposed {exposed}, under something solid {covered}")

# Doors: both sides of each lower door half should be open (air at the door's feet and head height), with ground under the outside.
dirs = {"north": (0, -1), "south": (0, 1), "east": (1, 0), "west": (-1, 0)}
doors = [(k, v) for k, v in blocks.items() if v[0].endswith("_door") and v[1].get("half") == "lower"]
bad_doors = []
toward_plaza = 0
for (x, y, z), (n, p) in doors:
    fx, fz = dirs[p["facing"]]
    sides = [(x + fx, z + fz), (x - fx, z - fz)]
    ok = all(name(sx, y, sz) not in pave and not solid(name(sx, y, sz)) and not solid(name(sx, y + 1, sz)) for sx, sz in sides)
    # The outside is the side nearer the plaza.
    out = min(sides, key=lambda s: (s[0] - CX) ** 2 + (s[1] - CZ) ** 2)
    if not solid(name(out[0], y - 1, out[1])):
        ok = False
    if not ok:
        bad_doors.append((x, y, z, p["facing"]))
print(f"doors: {len(doors)}, blocked or no ground outside: {len(bad_doors)}", bad_doors[:8])

# Towers: each tower's top scaffolding should touch a walkway plank.
tops = [(x, y, z) for (x, y, z), (n, p) in blocks.items() if n == "scaffolding" and name(x, y + 1, z) != "scaffolding"]
lonely = [t for t in tops if not any(name(t[0] + dx, t[1], t[2] + dz) == "spruce_planks" for dx, dz in dirs.values())]
print(f"tower tops: {len(tops)}, not touching a walkway: {len(lonely)}", lonely[:5])

# Walkway planks: at deck height, with air below (not resting on anything) is fine; count planks floating with no neighbour.
# Floor flatness: highest solid under the open middle at a ring of sample points.
heights = []
for r in range(0, 90, 10):
    for a in range(0, 360, 30):
        x = CX + round(math.cos(math.radians(a)) * r)
        z = CZ + round(math.sin(math.radians(a)) * r)
        for y in range(-1990, -2030, -1):
            if solid(name(x, y, z)) and name(x, y + 1, z) == "air":
                heights.append((r, y))
                break
by_r = {}
for r, y in heights:
    by_r.setdefault(r, []).append(y)
print("floor by radius:", {r: (min(v), max(v)) for r, v in sorted(by_r.items())})

# Lava near the town: inside the sealed zone (horizontal radius 120, up to 48 above the shell), and any touching open air in the cavern.
near = [k for k, v in blocks.items() if v[0] == "lava" and (k[0] - CX) ** 2 + (k[2] - CZ) ** 2 < 120 ** 2 and k[1] <= -1899]
print("lava within radius 120 below -1899:", len(near), sorted(near, key=lambda k: k[1])[:5])
lower = sum(1 for k, v in blocks.items() if v[0].endswith("_door") and v[1].get("half") == "lower" and (k[0] - CX) ** 2 + (k[2] - CZ) ** 2 < 100 ** 2)
upper = sum(1 for k, v in blocks.items() if v[0].endswith("_door") and v[1].get("half") == "upper" and (k[0] - CX) ** 2 + (k[2] - CZ) ** 2 < 100 ** 2)
print("doors in town: lower", lower, "upper", upper)
for k, v in blocks.items():
    if v[0].endswith("_door") and v[1].get("half") == "upper" and (k[0] - CX) ** 2 + (k[2] - CZ) ** 2 < 100 ** 2:
        b = at(k[0], k[1] - 1, k[2])
        if not (b[0].endswith("_door") and b[1].get("half") == "lower"):
            print("orphan upper", k, v, "below:", b, "props of lower?")
