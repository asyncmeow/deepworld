"""Draws the Last Village from above (floors shaded by height, what stands on them in colour) as a PNG.
Usage: village_map.py <shadow region dir> <cx> <cy> <cz> <out.png>"""
import contextlib
import io
import runpy
import struct
import sys
import zlib

out = sys.argv[5]
sys.argv = ["village_check.py", *sys.argv[1:5], "town"]
with contextlib.redirect_stdout(io.StringIO()):
    g = runpy.run_path(__file__.replace("village_map", "village_check"))
at, seen, CX, CY, CZ = g["at"], g["seen"], g["CX"], g["CY"], g["CZ"]
R, SCALE, BASE = 108, 5, CY - 10
COLOURS = [("_bed", (220, 60, 60)), ("_door", (150, 90, 30)), ("bell", (255, 215, 0)), ("wheat", (215, 190, 70)), ("farmland", (110, 75, 40)), ("water", (60, 110, 230)),
           ("lava", (255, 90, 0)), ("_leaves", (50, 130, 50)), ("_log", (100, 70, 40)), ("fence", (170, 130, 80)), ("chest", (240, 150, 40)), ("barrel", (200, 130, 60)),
           ("wool", (200, 80, 160)), ("mycelium", (150, 110, 150)), ("podzol", (120, 80, 40)), ("bookshelf", (120, 60, 160))]
tops = {}
for x, y, z in seen:
    if y > tops.get((x, z), -9999):
        tops[(x, z)] = y
pixels = {}
for x in range(CX - R, CX + R + 1):
    for z in range(CZ - R, CZ + R + 1):
        top = tops.get((x, z))
        near = top if top is not None else next((tops[k] for k in ((x + 1, z), (x - 1, z), (x, z + 1), (x, z - 1)) if k in tops), None)
        if near is None:
            continue
        shade = max(0, min(255, 90 + (near - BASE) * 9))
        colour = (shade, shade, min(255, shade + 12)) if top is not None else (45, 45, 50)
        for y in (near + 1, near, near - 1):
            name = at((x, y, z))[0]
            hit = next((c for k, c in COLOURS if k in name), None)
            if hit:
                colour = hit
                break
        else:
            if top is not None and at((x, top - 1, z))[0] in ("gravel", "cobblestone", "stone_bricks", "packed_mud"):
                colour = tuple(min(255, int(c * 1.12) + (22 if i == 0 else 10 if i == 1 else 0)) for i, c in enumerate(colour))
        pixels[(x, z)] = colour
size = (2 * R + 1) * SCALE
rows = []
for z in range(CZ - R, CZ + R + 1):
    row = b"\0" + b"".join(bytes(pixels.get((x, z), (18, 18, 22))) * SCALE for x in range(CX - R, CX + R + 1))
    rows.append(row * SCALE)
chunk = lambda kind, data: struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))
with open(out, "wb") as f:
    f.write(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", size, size, 8, 2, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(b"".join(rows))) + chunk(b"IEND", b""))
