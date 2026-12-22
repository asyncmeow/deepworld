"""Draws a flat slice of a saved world as a PNG, for looking at caves and structures without a client.
Usage: slice.py <region dir> <out.png> x|y|z <at> <from a> <to a> <from b> <to b> [scale=4]
  y: a map looking down from that height, a = x, b = z (DEPTH=60 in the environment: how far down it looks). x or z: a cut, a = the other horizontal axis, b = y.
In a map, open blocks show the floor below them (darker the further down, to 12 blocks or DEPTH). Needs anvil-parser2."""
import functools, io, os, struct, sys, zlib
import anvil

region, out, axis, at, a0, a1, b0, b1 = sys.argv[1], sys.argv[2], sys.argv[3], *map(int, sys.argv[4:9])
scale = int(sys.argv[9]) if len(sys.argv) > 9 else 4
COLOURS = [("updraft_column", (90, 230, 255)), ("copper_bulb", (255, 190, 70)), ("chain", (190, 190, 210)), ("ladder", (210, 160, 90)), ("bone_block", (240, 235, 205)),
           ("rail", (200, 90, 60)), ("chest", (255, 150, 30)), ("barrel", (220, 120, 40)), ("spawner", (255, 0, 255)), ("cobweb", (225, 225, 225)), ("lantern", (255, 230, 120)),
           ("froglight", (255, 220, 120)), ("shroomlight", (255, 170, 70)), ("dark_oak_log", (95, 60, 30)), ("dark_oak", (125, 85, 45)), ("deepslate_brick", (100, 105, 130)),
           ("deepslate_tile", (75, 80, 110)), ("polished_deepslate", (120, 120, 140)), ("cobbled_deepslate", (105, 105, 105)), ("lava", (255, 90, 0)), ("water", (60, 110, 230)),
           ("moss", (90, 140, 50)), ("mud", (140, 100, 80)), ("dripstone", (150, 110, 90)), ("calcite", (215, 215, 210)), ("coarse_dirt", (115, 80, 55)), ("leaves", (50, 130, 50)),
           ("_log", (110, 80, 50)), ("_ore", (120, 170, 170)), ("tuff", (92, 96, 88)), ("bedrock", (20, 20, 20)), ("nether", (110, 40, 40)), ("sand", (215, 205, 160)), ("glass", (160, 210, 230)),
           ("wool", (200, 80, 160)), ("concrete", (170, 90, 150)), ("terracotta", (170, 100, 70)), ("stone", (125, 125, 125)), ("deepslate", (62, 62, 68))]
DEPTH = int(os.environ.get("DEPTH", 12))
OPEN = {"air", "cave_air", "void_air"}


@functools.lru_cache(None)
def regions(rx, rz):
    path = f"{region}/r.{rx}.{rz}.mca"
    return anvil.Region.from_file(path) if os.path.exists(path) else None


@functools.lru_cache(4096)
def sections(cx, cz):
    r = regions(cx >> 5, cz >> 5)
    data = r.chunk_data(cx, cz) if r else None
    return {} if data is None else {s["Y"].value: s for s in data["sections"]}


@functools.lru_cache(None)
def section(cx, sy, cz):
    s = sections(cx, cz).get(sy)
    if s is not None:
        if "block_states" in s:
            states = s["block_states"]
            names = []
            for entry in states["palette"]:
                # {id, properties}, or a bare string (wrapped in a compound with an empty key when the list mixes both).
                if not isinstance(getattr(entry, "value", None), str):
                    entry = next(t for t in entry.tags if t.name in ("id", ""))
                name = entry.value
                names.append(name.split(":")[-1])
            if "data" not in states:
                return names, None, 0
            bits = max(4, (len(names) - 1).bit_length())
            return names, [v & (2 ** 64 - 1) for v in states["data"].value], bits
    return None


def block(x, y, z):
    s = section(x >> 4, y >> 4, z >> 4)
    if s is None:
        return None
    names, data, bits = s
    if data is None:
        return names[0]
    i = (y & 15) << 8 | (z & 15) << 4 | (x & 15)
    per = 64 // bits
    return names[data[i // per] >> (i % per) * bits & (1 << bits) - 1]


def colour(name):
    return next((c for k, c in COLOURS if k in name), (150, 120, 150))


def pixel(a, b):
    x, y, z = (a, at, b) if axis == "y" else (at, b, a) if axis == "x" else (a, b, at)
    name = block(x, y, z)
    if name is None:
        return (60, 0, 60)
    if name not in OPEN:
        return colour(name)
    if axis != "y":
        return (8, 8, 14)
    for down in range(1, DEPTH + 1):
        name = block(x, y - down, z)
        if name is not None and name not in OPEN:
            return tuple(int(c * (0.75 - down * 0.6 / DEPTH)) for c in colour(name))
    return (0, 0, 0)


rows = []
for b in range(b0, b1 + 1) if axis == "y" else range(b1, b0 - 1, -1):
    rows.append((b"\0" + b"".join(bytes(pixel(a, b)) * scale for a in range(a0, a1 + 1))) * scale)
chunk = lambda kind, data: struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))
with open(out, "wb") as f:
    f.write(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", (a1 - a0 + 1) * scale, len(rows) * scale, 8, 2, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(b"".join(rows))) + chunk(b"IEND", b""))
