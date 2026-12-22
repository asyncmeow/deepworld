"""Generates the resource pack's textures (no image libraries needed)."""
import math, struct, zlib
from pathlib import Path

OUT = Path(__file__).resolve().parents[1] / "src/main/resources/deepworld_pack/assets/deepworld/textures/item"


def png(path, width, height, pixels):
    raw = b"".join(b"\x00" + bytes(pixels[y * width * 4:(y + 1) * width * 4]) for y in range(height))
    def chunk(kind, data):
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)
    data = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0))
    data += chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b"")
    path.write_bytes(data)


def beacon_beam():
    """16x16 frames, 32 of them, of bright streaks scrolling upward. White, so the model tint colours it."""
    size, frames = 16, 32
    pixels = []
    for frame in range(frames):
        for y in range(size):
            for x in range(size):
                t = (y + frame * size / frames) / size
                streak = 0.5 + 0.5 * math.sin(2 * math.pi * (t * 2 + x * 0.37)) * math.sin(2 * math.pi * (t + x * 0.11))
                edge = 1.0 - abs(x - 7.5) / 8.0
                value = int(200 + 55 * streak)
                alpha = int(255 * min(1.0, 0.25 + 0.55 * edge + 0.2 * streak))
                pixels += [value, value, value, alpha]
    png(OUT / "beacon_beam.png", size, size * frames, pixels)
    (OUT / "beacon_beam.png.mcmeta").write_text('{"animation": {"frametime": 2, "interpolate": true}}\n')



BLOCKS = OUT.parent / "block"
import random as _random


class Canvas:
    """A 16x16 RGBA image."""

    def __init__(self, size=16, fill=(0, 0, 0, 0)):
        self.size = size
        self.px = [list(fill) for _ in range(size * size)]

    def set(self, x, y, rgba):
        if 0 <= x < self.size and 0 <= y < self.size:
            self.px[y * self.size + x] = list(rgba)

    def get(self, x, y):
        return self.px[y * self.size + x]

    def save(self, path):
        path.parent.mkdir(parents=True, exist_ok=True)
        png(path, self.size, self.size, [c for p in self.px for c in p])


def stone(seed, base=(58, 58, 64), spread=14, streaks=True):
    """Dark layered rock, deepslate-like but drawn from scratch: rows of slightly different shades and speckles."""
    rng = _random.Random(seed)
    c = Canvas()
    row_shade = [rng.randint(-spread // 2, spread // 2) for _ in range(16)]
    for y in range(16):
        for x in range(16):
            v = rng.randint(-spread // 2, spread // 2) + (row_shade[y] if streaks else 0)
            if rng.random() < 0.08:
                v -= 14
            c.set(x, y, (base[0] + v, base[1] + v, base[2] + v + 2, 255))
    return c


CYAN = [(196, 248, 255, 255), (130, 226, 240, 255), (78, 186, 214, 255), (44, 128, 160, 255)]


# Paler and whiter than diamond's teal, so the two ores don't get mixed up.
PALE = [(244, 250, 255, 255), (206, 228, 246, 255), (156, 190, 222, 255)]


def updraft_ore():
    """Only the crystals, on transparent pixels: the model lays them over vanilla's own deepslate
    texture (referenced, not copied), so the ore matches the rock round it in any pack."""
    c = Canvas()
    shadow = (24, 30, 38, 255)
    # Small clusters like vanilla ore spots: a shaded outline, a light core.
    clusters = [(3, 3, [(0, 0), (1, 0), (0, 1), (1, 1), (2, 1)]),
                (10, 2, [(0, 0), (1, 0), (1, 1), (2, 1)]),
                (6, 8, [(0, 0), (1, 0), (2, 0), (1, 1), (1, -1)]),
                (12, 10, [(0, 0), (0, 1), (1, 1)]),
                (2, 12, [(0, 0), (1, 0), (1, 1), (2, 1), (1, 2)])]
    for x0, y0, cells in clusters:
        filled = {(x0 + dx, y0 + dy) for dx, dy in cells}
        for x, y in filled:
            for nx, ny in ((x + 1, y), (x - 1, y), (x, y + 1), (x, y - 1)):
                if (nx, ny) not in filled and 0 <= nx < 16 and 0 <= ny < 16 and c.get(nx, ny)[3] == 0:
                    c.set(nx, ny, shadow)
        for i, (x, y) in enumerate(sorted(filled, key=lambda p: (p[1], p[0]))):
            c.set(x, y, PALE[0] if i == 0 else PALE[1] if i % 2 else PALE[2])
    c.save(BLOCKS / "updraft_ore_overlay.png")
    old = BLOCKS / "updraft_ore.png"
    if old.exists():
        old.unlink()


def nether_coal_ore():
    """Black specks on transparent pixels, laid over vanilla's own netherrack by the model (as updraft_ore)."""
    c = Canvas()
    edge, dark, light = (40, 16, 18, 255), (22, 20, 24, 255), (62, 58, 66, 255)
    clusters = [(2, 2, [(0, 0), (1, 0), (2, 0), (0, 1), (1, 1), (1, 2)]),
                (10, 3, [(0, 0), (1, 0), (0, 1), (1, 1), (2, 1), (2, 2)]),
                (5, 8, [(0, 0), (1, 0), (2, 0), (3, 0), (1, 1), (2, 1), (1, -1)]),
                (12, 10, [(0, 0), (1, 0), (0, 1), (1, 1), (0, 2)]),
                (2, 12, [(0, 0), (1, 0), (2, 0), (1, 1), (2, 1)])]
    for x0, y0, cells in clusters:
        filled = {(x0 + dx, y0 + dy) for dx, dy in cells}
        for x, y in filled:
            for nx, ny in ((x + 1, y), (x, y + 1)):
                if (nx, ny) not in filled and c.get(nx % 16, ny % 16)[3] == 0:
                    c.set(nx, ny, edge)
        for i, (x, y) in enumerate(sorted(filled, key=lambda p: (p[1], p[0]))):
            c.set(x, y, light if i in (0, 3) else dark)
    c.save(BLOCKS / "nether_coal_ore_overlay.png")


def updraft_drill():
    """Held like a pickaxe: a wooden grip, a copper body with a pale window of updraft, and a stepped diamond bit up and right."""
    c = Canvas()
    outline = (38, 30, 34, 255)
    grip, grip_dark = (134, 96, 54, 255), (92, 64, 36, 255)
    copper, copper_light, copper_dark = (192, 107, 79, 255), (231, 142, 110, 255), (140, 73, 52, 255)
    diamond, diamond_light, diamond_dark = (74, 226, 211, 255), (184, 252, 244, 255), (30, 138, 130, 255)
    for i in range(4):
        c.set(1 + i, 14 - i, grip)
        c.set(2 + i, 14 - i, grip_dark)
    for x, y in [(x, y) for x in range(4, 11) for y in range(5, 12) if 11 <= x + (15 - y) <= 17 and abs(x - (15 - y)) <= 3]:
        side = x - (15 - y)
        c.set(x, y, copper_light if side < -1 else copper_dark if side > 1 else copper)
    for x, y, p in ((7, 8, 0), (8, 7, 1), (6, 9, 1), (7, 7, 2), (8, 8, 2)):
        c.set(x, y, PALE[p])
    for x in range(16):
        for y in range(16):
            along, across = x + (15 - y), x - (15 - y)
            if 18 <= along <= 27 and abs(across) <= (3 if along < 20 else 2 if along < 23 else 1):
                # Bands across the bit, like a drill's thread.
                c.set(x, y, diamond_dark if along % 4 == 0 else diamond_light if across < 0 else diamond)
    solid = {(x, y) for x in range(16) for y in range(16) if c.get(x, y)[3]}
    for x, y in solid:
        for nx, ny in ((x + 1, y), (x - 1, y), (x, y + 1), (x, y - 1)):
            if (nx, ny) not in solid:
                c.set(nx, ny, outline)
    c.save(OUT / "updraft_drill.png")


def updraft_cushion():
    rng = _random.Random(7)
    for face in ("top", "side"):
        c = Canvas()
        for y in range(16):
            for x in range(16):
                v = rng.randint(-6, 6)
                base = (214 + v, 236 + v, 242 + v, 255)
                # Quilted squares.
                if x % 8 in (0, 7) or y % 8 in (0, 7):
                    base = (176 + v, 208 + v, 220 + v, 255)
                c.set(x, y, base)
        if face == "top":
            # A swirl of wind in the middle.
            for i in range(120):
                a = i * 0.11
                r = 0.6 + i * 0.045
                c.set(int(round(7.5 + math.cos(a) * r)), int(round(7.5 + math.sin(a) * r)), CYAN[1] if i < 40 else CYAN[2])
        else:
            for x in range(16):
                y = int(round(8 + 2.5 * math.sin(x * 0.8)))
                c.set(x, y, CYAN[2])
        c.save(BLOCKS / f"updraft_cushion_{face}.png")


def updraft_column():
    # Side: polished dark stone with a glowing channel up the middle.
    c = stone(21, base=(46, 46, 54), spread=6, streaks=False)
    for y in range(16):
        for x in range(16):
            if x in (0, 15) or y in (0, 15):
                c.set(x, y, (30, 30, 36, 255))
        for x, shade in ((6, 2), (7, 0), (8, 0), (9, 2)):
            pulse = (y % 4 == 0)
            c.set(x, y, CYAN[max(0, shade - (1 if pulse else 0))])
    c.save(BLOCKS / "updraft_column_side.png")
    top = stone(22, base=(46, 46, 54), spread=6, streaks=False)
    for y in range(16):
        for x in range(16):
            d = math.hypot(x - 7.5, y - 7.5)
            if x in (0, 15) or y in (0, 15):
                top.set(x, y, (30, 30, 36, 255))
            elif d < 2.2:
                top.set(x, y, CYAN[0])
            elif d < 3.3:
                top.set(x, y, CYAN[1])
            elif d < 4.2:
                top.set(x, y, CYAN[3])
    top.save(BLOCKS / "updraft_column_top.png")


def line(c, x0, y0, x1, y1, rgba):
    steps = max(abs(x1 - x0), abs(y1 - y0), 1)
    for i in range(steps + 1):
        c.set(round(x0 + (x1 - x0) * i / steps), round(y0 + (y1 - y0) * i / steps), rgba)


def updraft_shard():
    c = Canvas()
    # A tall crystal leaning right, light on the left edge.
    outline = (30, 86, 112, 255)
    for y in range(2, 15):
        half = 2 if 4 < y < 12 else 1
        centre = 8 + (y - 8) // -4
        for x in range(centre - half, centre + half + 1):
            c.set(x, y, CYAN[1] if x < centre else CYAN[2])
        c.set(centre - half - 1, y, outline)
        c.set(centre + half + 1, y, outline)
    c.set(9, 1, outline)
    c.set(7, 15, outline)
    line(c, 7, 4, 7, 11, CYAN[0])
    # A wisp beside it.
    for x, y in ((3, 6), (2, 7), (3, 9), (12, 4), (13, 5), (13, 11)):
        c.set(x, y, (220, 250, 255, 180))
    c.save(OUT / "updraft_shard.png")


def updraft_glider():
    c = Canvas()
    frame = (84, 70, 58, 255)
    for side in (-1, 1):
        for i in range(7):
            x = 7.5 + side * (1 + i)
            top = 3 + i // 2
            bottom = 13 - i
            for y in range(top, bottom + 1):
                shade = CYAN[1] if (y - top) < 2 else CYAN[2] if (y - top) < 5 else CYAN[3]
                c.set(int(x), y, shade)
            c.set(int(x), top - 1, frame)
    line(c, 7, 2, 7, 13, frame)
    line(c, 8, 2, 8, 13, frame)
    c.save(OUT / "updraft_glider.png")


def grappling_hook():
    c = Canvas()
    metal = [(220, 220, 226, 255), (160, 160, 170, 255), (96, 96, 106, 255)]
    # Rope from the bottom left up to the hook.
    for i in range(9):
        c.set(1 + i, 14 - i, (150, 120, 80, 255) if i % 2 else CYAN[2])
    # The shank and three prongs.
    line(c, 9, 6, 12, 3, metal[1])
    line(c, 10, 6, 13, 3, metal[2])
    line(c, 12, 3, 14, 4, metal[0])
    line(c, 14, 4, 14, 7, metal[1])
    line(c, 12, 3, 9, 1, metal[0])
    line(c, 9, 1, 7, 2, metal[1])
    line(c, 12, 3, 13, 0, metal[0])
    c.set(9, 6, CYAN[1])
    c.save(OUT / "grappling_hook.png")


def _value_noise(rng, cells):
    """A tileable 16x16 field of smooth value noise, cells x cells grid, values 0..1."""
    grid = [[rng.random() for _ in range(cells)] for _ in range(cells)]
    out = [[0.0] * 16 for _ in range(16)]
    for y in range(16):
        for x in range(16):
            gx, gy = x * cells / 16.0, y * cells / 16.0
            x0, y0 = int(gx), int(gy)
            fx, fy = gx - x0, gy - y0
            fx, fy = fx * fx * (3 - 2 * fx), fy * fy * (3 - 2 * fy)
            a = grid[y0 % cells][x0 % cells]
            b = grid[y0 % cells][(x0 + 1) % cells]
            c = grid[(y0 + 1) % cells][x0 % cells]
            d = grid[(y0 + 1) % cells][(x0 + 1) % cells]
            out[y][x] = (a + (b - a) * fx) * (1 - fy) + (c + (d - c) * fx) * fy
    return out


# Vanilla's default water colour (its textures are grey, tinted this by the biome); ours are drawn already tinted.
WATER = (63, 118, 228)


CLIENT_JAR = Path.home() / ".gradle/caches/fabric-loom/26.4/minecraft-client.jar"


def _read_png(data):
    """Decodes a palette or RGBA PNG (8 bits or fewer per sample) into rows of RGBA tuples. Enough for vanilla's
    water textures, without image libraries."""
    import struct, zlib
    pos, idat, palette, alpha = 8, b"", [], []
    while pos < len(data):
        length, kind = struct.unpack(">I4s", data[pos:pos + 8])
        body = data[pos + 8:pos + 8 + length]
        if kind == b"IHDR":
            width, height, depth, ctype = struct.unpack(">IIBB", body[:10])
        elif kind == b"PLTE":
            palette = [tuple(body[k:k + 3]) for k in range(0, len(body), 3)]
        elif kind == b"tRNS":
            alpha = list(body)
        elif kind == b"IDAT":
            idat += body
        pos += 12 + length
    channels = {3: 1, 0: 1, 4: 2, 2: 3, 6: 4}[ctype]
    bits = depth * channels
    stride = (width * bits + 7) // 8
    bpp = max(1, bits // 8)
    raw = zlib.decompress(idat)
    rows, prev = [], bytearray(stride)
    for y in range(height):
        f = raw[y * (stride + 1)]
        line = bytearray(raw[y * (stride + 1) + 1:(y + 1) * (stride + 1)])
        for k in range(stride):
            a = line[k - bpp] if k >= bpp else 0
            b = prev[k]
            c = prev[k - bpp] if k >= bpp else 0
            if f == 1:
                line[k] = (line[k] + a) & 255
            elif f == 2:
                line[k] = (line[k] + b) & 255
            elif f == 3:
                line[k] = (line[k] + (a + b) // 2) & 255
            elif f == 4:
                pa, pb, pc = abs(b - c), abs(a - c), abs(a + b - 2 * c)
                line[k] = (line[k] + (a if pa <= pb and pa <= pc else b if pb <= pc else c)) & 255
        prev = line
        row = []
        for x in range(width):
            if ctype == 3:
                bit = x * depth
                index = (line[bit // 8] >> (8 - depth - bit % 8)) & ((1 << depth) - 1)
                rgb = palette[index]
                row.append((*rgb, alpha[index] if index < len(alpha) else 255))
            else:
                px = line[x * channels:(x + 1) * channels]
                row.append({1: (px[0],) * 3 + (255,), 2: (px[0],) * 3 + (px[1],), 3: (*px, 255), 4: tuple(px)}[channels])
        rows.append(row)
    return rows


# Vanilla's default water colour (its water textures are grey, tinted this by the biome).
WATER = (63, 118, 228)


def particle(name, source, tint=(1.0, 1.0, 1.0)):
    """One of vanilla's particle sprites (8x8), from the client jar, as an item texture, tinted as the game tints it.
    For the spray hanging still round the frozen falls."""
    import zipfile
    with zipfile.ZipFile(CLIENT_JAR) as jar:
        rows = _read_png(jar.read(f"assets/minecraft/textures/particle/{source}.png"))
    c = Canvas(len(rows))
    for y, row in enumerate(rows):
        for x, (r, g, b, a) in enumerate(row):
            if a:
                c.set(x, y, (int(r * tint[0]), int(g * tint[1]), int(b * tint[2]), a))
    c.save(OUT / f"{name}.png")


def frozen_water(name, source, size):
    """Water stopped mid-moment: the first frame of vanilla's own water texture, read from the client jar on this
    machine (the owner's decision: servers bundling Mojang's textures in their packs is common), tinted with
    vanilla's default water colour. (The game shades the faces itself, as it does real water's: measured against
    real water in the same spot, the falls matched without any shading baked in.) The
    flowing texture is 32 across and vanilla draws a 16-pixel corner of it on each block, so that's what's kept."""
    import zipfile
    with zipfile.ZipFile(CLIENT_JAR) as jar:
        rows = _read_png(jar.read(f"assets/minecraft/textures/block/{source}.png"))
    c = Canvas()
    for y in range(16):
        for x in range(16):
            r, g, b, a = rows[y][x]
            c.set(x, y, (r * WATER[0] // 255, g * WATER[1] // 255, b * WATER[2] // 255, a))
    c.save(BLOCKS / f"{name}.png")


if __name__ == "__main__":
    OUT.mkdir(parents=True, exist_ok=True)
    beacon_beam()
    updraft_ore()
    nether_coal_ore()
    updraft_drill()
    updraft_cushion()
    updraft_column()
    updraft_shard()
    updraft_glider()
    grappling_hook()
    if CLIENT_JAR.exists():
        frozen_water("frozen_water", "water_still", 16)
        frozen_water("frozen_waterfall", "water_flow", 32)
        for i in range(4):
            particle(f"frozen_splash_{i}", f"splash_{i}")
        # Vanilla tints the grey drop sprite (0.2, 0.3, 1.0) for water.
        particle("frozen_drop", "drip_fall", (0.2, 0.3, 1.0))
    else:
        print("no client jar at", CLIENT_JAR, "- frozen water textures not made (run a build first)")
    print("wrote", OUT, BLOCKS)
