"""Are the shadow's entities all in the overworld? Compares saved entity files (after /save-all flush or a shutdown).
Usage: entity_copy_check.py <world dir> <x> <y> <z> [radius=80] [height=60]. Needs the nbt package (comes with anvil-parser2).
Only display entities are compared: mobs wander, die and despawn."""
import collections, glob, gzip, io, os, re, struct, sys, zlib
from nbt import nbt

world, x, y, z = sys.argv[1], *map(int, sys.argv[2:5])
radius = int(sys.argv[5]) if len(sys.argv) > 5 else 80
height = int(sys.argv[6]) if len(sys.argv) > 6 else 60


def entities(dimension):
    found = {}
    for path in glob.glob(f'{world}/dimensions/{dimension}/entities/r.*.mca'):
        rx, rz = map(int, re.match(r'r\.(-?\d+)\.(-?\d+)\.mca', os.path.basename(path)).groups())
        if not (rx * 512 - radius <= x < rx * 512 + 512 + radius and rz * 512 - radius <= z < rz * 512 + 512 + radius):
            continue
        data = open(path, 'rb').read()
        for i in range(min(1024, len(data) // 4)):
            offset = int.from_bytes(data[i * 4:i * 4 + 3], 'big') * 4096
            if not offset:
                continue
            length, kind = struct.unpack('>IB', data[offset:offset + 5])
            raw = data[offset + 5:offset + 4 + length]
            raw = zlib.decompress(raw) if kind == 2 else gzip.decompress(raw) if kind == 1 else raw
            for entity in nbt.NBTFile(buffer=io.BytesIO(raw))['Entities']:
                pos = [float(v.value) for v in entity['Pos']]
                if 'display' in entity['id'].value and abs(pos[0] - x) <= radius and abs(pos[2] - z) <= radius and abs(pos[1] - y) <= height:
                    found[tuple(entity['UUID'].value)] = tuple(int(v // 16) for v in pos)
    return found


shadow, overworld = entities('deepworld/shadow'), entities('minecraft/overworld')
missing = collections.Counter(at for uuid, at in shadow.items() if uuid not in overworld)
total = collections.Counter(shadow.values())
print(f'{len(shadow)} displays in the shadow, {sum(missing.values())} of them not in the overworld')
for at, count in sorted(missing.items()):
    print(f'  section {at}: {count} of {total[at]} missing')
