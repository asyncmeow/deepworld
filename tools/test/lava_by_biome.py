"""Counts lava in a saved shadow dimension by the biome it's in, and how many of those blocks touch air.
Usage: lava_by_biome.py <region dir> [minX minY minZ maxX maxY maxZ]"""
import collections
import glob
import sys
import anvil

box = tuple(map(int, sys.argv[2:8])) if len(sys.argv) > 7 else None
total, volume, clumps, where = collections.Counter(), collections.Counter(), collections.Counter(), {}


def names(palette):
    out = []
    for p in palette:
        if hasattr(p, "keys"):
            out.append((p["id"] if "id" in p.keys() else p.tags[0]).value)
        else:
            out.append(p.value)
    return out


def unpack(tag, count, low):
    if "data" not in tag:
        return None
    bits = max(low, (len(tag["palette"]) - 1).bit_length())
    per, mask, longs = 64 // bits, (1 << bits) - 1, tag["data"].value
    return [(longs[i // per] & 0xFFFFFFFFFFFFFFFF) >> ((i % per) * bits) & mask for i in range(count)]


for file in glob.glob(sys.argv[1] + "/r.*.mca"):
    region = anvil.Region.from_file(file)
    rx, rz = map(int, file.split("/")[-1].split(".")[1:3])
    for i in range(1024):
        cx, cz = rx * 32 + i % 32, rz * 32 + i // 32
        if box and (cx * 16 > box[3] or cx * 16 + 15 < box[0] or cz * 16 > box[5] or cz * 16 + 15 < box[2]):
            continue
        try:
            data = region.chunk_data(i % 32, i // 32)
        except Exception:
            continue
        if data is None or not data["status"].value.endswith("full"):
            continue
        for sec in data["sections"]:
            y0 = sec["Y"].value * 16
            if "biomes" not in sec or "block_states" not in sec or box and (y0 > box[4] or y0 + 15 < box[1]):
                continue
            biomes, blocks = names(sec["biomes"]["palette"]), names(sec["block_states"]["palette"])
            which = unpack(sec["biomes"], 64, 1)
            for b in (which or [0] * 64):
                volume[biomes[b]] += 64
            lava = {k for k, n in enumerate(blocks) if n.endswith("lava")}
            if not lava:
                continue
            for k, v in enumerate(unpack(sec["block_states"], 4096, 4) or [0] * 4096):
                if v in lava:
                    x, y, z = k & 15, k >> 8, (k >> 4) & 15
                    name = biomes[which[(y >> 2) * 16 + (z >> 2) * 4 + (x >> 2)] if which else 0]
                    total[name] += 1
                    clumps[(name, (cx * 16 + x) // 32 * 32, (y0 + y) // 16 * 16, (cz * 16 + z) // 32 * 32)] += 1
                    where.setdefault(name, (cx * 16 + x, y0 + y, cz * 16 + z))
for name, count in volume.most_common():
    print(f"{name}: {total[name]} lava in {count} blocks", where.get(name, ""))
burns = ("root_seam", "overgrowth", "lush_caves", "scale_fields")
print("in biomes that burn, by 32x16x32 box:", [(k[0].split(":")[1], k[1:], n) for k, n in clumps.most_common() if k[0].split(":")[1] in burns][:12])
