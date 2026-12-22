package dev.deepworld.worldgen;

/** Position hashing for worldgen decisions. Each coordinate is mixed in turn, so mirrored or
 * swapped coordinates don't collide (XOR-ing coordinate products did: (-1,-1) == (1,1)). */
public final class Hashing {
	private Hashing() {
	}

	public static long hash(long seed, int x, int y, int z) {
		long value = finish(seed + 0x9E3779B97F4A7C15L);
		value = finish(value ^ (x + 0x632BE59BD9B4E019L));
		value = finish(value ^ (y + 0x2545F4914F6CDD1DL));
		value = finish(value ^ (z + 0x5851F42D4C957F2DL));
		return value;
	}

	/** Uniform double in [0, 1). */
	public static double unit(long hash) {
		return (hash >>> 11) * 0x1.0p-53;
	}

	private static long finish(long value) {
		value = (value ^ value >>> 30) * 0xBF58476D1CE4E5B9L;
		value = (value ^ value >>> 27) * 0x94D049BB133111EBL;
		return value ^ value >>> 31;
	}
}
