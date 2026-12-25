"""Is the generated terrain the same in two saved worlds? For checking that a clean-up of worldgen code changed nothing.
Usage: same_world.py <region dir a> <region dir b> [examples=10]. Same seed and same holes in both; use the shadow's region dirs.
Compares the blocks and biomes of every section of the chunks finished in both (the game repacks a section when saving, so equal
blocks are equal bytes). Two runs of the same code can differ a little (features of neighbouring chunks run in any order):
compare two runs of the old code first. Needs anvil-parser2."""
import collections, hashlib, io, os, sys
from concurrent.futures import ProcessPoolExecutor
import anvil


def hashes(path):
    """Per finished chunk, per section: hashes of its blocks and its biomes."""
    region = anvil.Region.from_file(path)
    result = {}
    for cx in range(32):
        for cz in range(32):
            data = region.chunk_data(cx, cz)
            status = "status" if data is not None and "status" in data else "Status"
            if data is None or status not in data or not str(data[status].value).endswith("full"):
                continue
            found = {}
            for s in data["sections"]:
                part = []
                for key in ("block_states", "biomes"):
                    out = io.BytesIO()
                    if key in s:
                        s[key]._render_buffer(out)
                    part.append(hashlib.md5(out.getvalue()).digest())
                found[s["Y"].value] = part
            result[cx, cz] = found
    return result


def main():
    a, b = sys.argv[1:3]
    examples = int(sys.argv[3]) if len(sys.argv) > 3 else 10
    names = sorted(n for n in set(os.listdir(a)) & set(os.listdir(b)) if n.endswith(".mca")
                   and os.path.getsize(f"{a}/{n}") and os.path.getsize(f"{b}/{n}"))
    chunks = sections = 0
    differ = []
    biomes = 0
    with ProcessPoolExecutor(max_workers=4) as pool:
        for name, one, two in zip(names, pool.map(hashes, [f"{a}/{n}" for n in names]), pool.map(hashes, [f"{b}/{n}" for n in names])):
            rx, rz = map(int, name.split(".")[1:3])
            for at in one.keys() & two.keys():
                chunks += 1
                for y in one[at].keys() & two[at].keys():
                    sections += 1
                    if one[at][y][0] != two[at][y][0]:
                        differ.append((rx * 32 + at[0], y, rz * 32 + at[1]))
                    biomes += one[at][y][1] != two[at][y][1]
    print(f"{chunks} chunks, {sections} sections compared: blocks differ in {len(differ)} ({100 * len(differ) / max(1, sections):.3f}%), biomes in {biomes}")
    by_chunk = collections.Counter((x, z) for x, _, z in differ)
    for (x, z), n in by_chunk.most_common(examples):
        ys = sorted(y * 16 for cx, y, cz in differ if (cx, cz) == (x, z))
        print(f"  chunk {x}, {z}: {n} sections, Y {ys[0]} to {ys[-1] + 15}")


if __name__ == "__main__":
    main()
