"""Checks a cave village (GalleryVillage), or the Last Village (axis "town"), in a saved shadow dimension: draws slices of it, and walks from the bell to see
that every door, bed, workstation and the ends of the gallery can be reached.
Usage: village_check.py <region dir> <cx> <cy> <cz> <axis x|z (the way the gallery runs)|town> [map]"""
import collections
import sys
import anvil

region_dir, CX, CY, CZ, AXIS = sys.argv[1], int(sys.argv[2]), int(sys.argv[3]), int(sys.argv[4]), sys.argv[5]
RX, RZ = (108, 108) if AXIS == "town" else (52, 38) if AXIS == "x" else (38, 52)
Y0, Y1 = (CY - 20, CY + 36) if AXIS == "town" else (CY - 14, CY + 26)
blocks = {}
regions = {}


def load_chunk(cx, cz):
    key = (cx >> 5, cz >> 5)
    if key not in regions:
        regions[key] = anvil.Region.from_file(f"{region_dir}/r.{key[0]}.{key[1]}.mca")
    data = regions[key].chunk_data(cx & 31, cz & 31)
    if data is None:
        return
    for sec in data["sections"]:
        sy = sec["Y"].value
        if sy * 16 + 15 < Y0 or sy * 16 > Y1 or "block_states" not in sec:
            continue
        bs = sec["block_states"]
        palette = []
        for p in bs["palette"]:
            if hasattr(p, "keys"):
                keys = p.keys()
                props = p["properties"] if "properties" in keys else None
                ident = p["id"].value if "id" in keys else p.tags[0].value
                palette.append((ident.split(":")[1], {t.name: t.value for t in props.tags} if props is not None else {}))
            else:
                palette.append((p.value.split(":")[1], {}))
        bits = max(4, (len(palette) - 1).bit_length())
        per, mask = 64 // bits, (1 << bits) - 1
        longs = bs["data"].value if "data" in bs else None
        for i in range(4096):
            b = palette[(longs[i // per] & 0xFFFFFFFFFFFFFFFF) >> ((i % per) * bits) & mask if longs else 0]
            blocks[(cx * 16 + (i & 15), sy * 16 + (i >> 8), cz * 16 + ((i >> 4) & 15))] = b


for a in range((CX - RX) >> 4, ((CX + RX) >> 4) + 1):
    for b in range((CZ - RZ) >> 4, ((CZ + RZ) >> 4) + 1):
        load_chunk(a, b)

STONE = ("stone", {})


def at(p):
    return blocks.get(p, STONE)


THIN = ("chain", "vines", "lichen", "torch", "sapling", "wheat", "sculk_vein", "door", "gate", "carpet", "grass", "mushroom", "dripleaf")


def through(p):
    n = at(p)[0]
    return n in ("air", "cave_air", "lantern", "soul_lantern") or not n.endswith("_block") and "stairs" not in n and any(t in n for t in THIN)


def stand(p):
    under = at((p[0], p[1] - 1, p[2]))[0]
    return through(p) and through((p[0], p[1] + 1, p[2])) and not through((p[0], p[1] - 1, p[2])) \
        and under not in ("water", "lava") and "fence" not in under and "wall" not in under


bells = [p for p, b in blocks.items() if b[0] == "bell"]
print("bells:", bells)
bell = min(bells, key=lambda p: abs(p[0] - CX) + abs(p[2] - CZ))
start = next((bell[0] + dx, bell[1] - 1 + dy, bell[2] + dz) for dy in (0, -1, 1) for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1))
             if stand((bell[0] + dx, bell[1] - 1 + dy, bell[2] + dz)))
seen = {start}
queue = collections.deque([start])
while queue:
    x, y, z = queue.popleft()
    for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1)):
        for dy in (0, 1, -1, -2):
            p = (x + dx, y + dy, z + dz)
            if p in seen or p not in blocks or not stand(p):
                continue
            if dy > 0 and not through((x, y + 2, z)) or dy < 0 and not all(through((p[0], y + k, p[2])) for k in range(dy, 2)):
                continue
            seen.add(p)
            queue.append(p)


def reached(p, up=(0, -1, 1)):
    return any((p[0] + dx, p[1] + dy, p[2] + dz) in seen for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1), (0, 0)) for dy in up)


counts = collections.Counter(b[0] for b in blocks.values())
print("reachable standing spots:", len(seen))
for label, names in {
    "doors": ("_door",), "beds": ("_bed",), "work": ("lectern", "smithing_table", "blast_furnace", "stonecutter", "brewing_stand", "cartography_table", "composter", "fletching_table"),
    "chests": ("chest", "barrel"), "gates": ("_fence_gate",), "saplings": ("_sapling",), "anvils": ("anvil",)}.items():
    found = [p for p, b in blocks.items() if any(b[0].endswith(n) for n in names) and b[1].get("half", "lower") != "upper" and b[1].get("part", "head") != "foot"]
    bad = [p for p in found if not reached(p)]
    print(f"{label}: {len(found)}, not reachable: {len(bad)}", bad[:6])
if AXIS != "town":
    for sign in (-1, 1):
        end = [p for p in seen if (sign * ((p[0] - CX) if AXIS == "x" else (p[2] - CZ))) >= 36]
        print("end", sign, "reached" if end else "NOT reached")
else:
    # Everyone's home within 48 blocks of a bell, and a wall between the village and any fluid it didn't bring.
    beds = [p for p, b in blocks.items() if b[0].endswith("_bed") and b[1].get("part") == "head"]
    far = [p for p in beds if min(sum((p[i] - q[i]) ** 2 for i in range(3)) for q in bells) > 48 ** 2]
    print("beds:", len(beds), "more than 48 from every bell:", len(far), far[:5])
    inside = lambda p: abs(p[0] - CX) <= 106 and abs(p[2] - CZ) <= 106 and p[1] >= CY - 19
    wet = [k for k, v in blocks.items() if v[0] == "farmland"][::9] + bells
    fluids = [p for p, b in blocks.items() if inside(p) and (b[0] == "lava" or b[0] == "water" and not any(
        abs(p[0] - q[0]) < 6 and abs(p[2] - q[2]) < 6 for q in wet))]
    out = [p for p in seen if max(abs(p[0] - CX), abs(p[2] - CZ)) >= 96]
    print("passage toward the hole:", "reached" if out else "NOT reached", out[:1])
    print("stray fluids:", len(fluids), fluids[:6])
    half = [p for p, b in blocks.items() if b[0].endswith("_door") and b[1].get("half") == "lower" and not at((p[0], p[1] + 1, p[2]))[0].endswith("_door")]
    print("half doors:", half)
hang = [p for p, b in blocks.items() if b[0] == "lantern" and b[1].get("hanging") == "true" and through((p[0], p[1] + 1, p[2])) and "chain" not in at((p[0], p[1] + 1, p[2]))[0]]
standing = [p for p, b in blocks.items() if b[0] == "lantern" and b[1].get("hanging") != "true" and through((p[0], p[1] - 1, p[2]))]
print("lanterns hanging from nothing:", hang[:6], "standing on nothing:", standing[:6])
leaves = [p for p, b in blocks.items() if b[0].endswith("_leaves")]
print("leaves over 6 from a log:", sum(1 for p in leaves if at(p)[1].get("distance", "7") == "7"), "of", len(leaves))
print({k: v for k, v in counts.items() if any(t in k for t in ("log", "sapling", "wheat", "lamp", "lava", "water", "chest", "barrel", "lantern", "glass_pane"))})

KEYS = [("door", "D"), ("bed", "b"), ("lantern", "*"), ("log", "L"), ("leaves", "%"), ("sapling", "s"), ("fence", "+"), ("glass_pane", "="), ("planks", "P"), ("stairs", "/"),
        ("slab", "_"), ("water", "~"), ("lava", "!"), ("wheat", "w"), ("chest", "C"), ("barrel", "C"), ("bell", "B"), ("lectern", "W"), ("table", "W"), ("furnace", "W"),
        ("cutter", "W"), ("stand", "W"), ("composter", "W"), ("bookshelf", "k"), ("lamp", "*"), ("bricks", "S"), ("cobbled", "S"), ("chain", "|"), ("vines", "'")]


def glyph(p):
    n = at(p)[0]
    if n in ("air", "cave_air"):
        return " "
    return next((g for k, g in KEYS if k in n), ".")


if len(sys.argv) > 6:
    floor = bell[1] - 2
    for up in map(int, sys.argv[6].split(",")):
        print(f"--- slice {up} above the plaza floor (y {floor + up})")
        if AXIS == "x":
            for z in range(CZ - RZ, CZ + RZ + 1):
                print("".join(glyph((x, floor + up, z)) for x in range(CX - RX, CX + RX + 1)))
        else:
            for x in range(CX - RX, CX + RX + 1):
                print("".join(glyph((x, floor + up, z)) for z in range(CZ - RZ, CZ + RZ + 1)))
