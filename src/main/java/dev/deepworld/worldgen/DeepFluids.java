package dev.deepworld.worldgen;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.Aquifer;

/** Depth-dependent fluid rules for the deep world. */
public final class DeepFluids {
	private static final int DEEP_TOP = -64;
	private static final int DEEP_BOTTOM = -2032;
	private static final int CELL_SIZE = 16;
	private static final long SEED = 0x44EE99AA12345678L;
	private static final double BAND_LAVA_CHANCE = 0.1;
	private static final int BAND_REGION = 48;
	/** World seed, set when the overworld loads (before any generation); mixed into all rolls. */
	private static volatile long worldSeed;
	// Same "no fluid" sentinel vanilla uses, so aquifer level math can't overflow.
	private static final Aquifer.FluidStatus DRY =
		new Aquifer.FluidStatus(DimensionType.WAY_BELOW_MIN_Y, Blocks.AIR.defaultBlockState());

	private DeepFluids() {
	}

	public static void setWorldSeed(long seed) {
		worldSeed = seed;
	}

	public static long worldSeed() {
		return worldSeed;
	}

	/** 0 at Y -64, 1 at the floor, linear. 0 above -64. */
	public static double depthProgress(int y) {
		if (y >= DEEP_TOP) {
			return 0.0;
		}
		return Math.clamp((double) (DEEP_TOP - y) / (DEEP_TOP - DEEP_BOTTOM), 0.0, 1.0);
	}

	public static double strangeness(int y) {
		if (y >= DEEP_TOP) {
			return 0.0;
		}
		double progress = (double) (DEEP_TOP - y) / (DEEP_TOP - DEEP_BOTTOM);
		progress = Math.clamp(progress, 0.0, 1.0);
		return progress * progress;
	}

	private static final Aquifer.FluidStatus BAND_LAVA = new Aquifer.FluidStatus(-54, Blocks.LAVA.defaultBlockState());

	/**
	 * Fluid for caves between the bedrock band and Y -54. Vanilla fills every open block here
	 * with lava; the widened deepslate caves made that a lava lake in nearly every cave, so
	 * only some regions keep a pool. Region borders are warped (no straight lines), and lava
	 * on a border gets a fluid update during generation ({@link #isBandRegionEdge}), so it
	 * spills a little into the next cave and settles instead of standing as a wall.
	 */
	public static Aquifer.FluidStatus bandFluid(int x, int y, int z) {
		return hasBandLava(bandRegion(x, z)) ? BAND_LAVA : DRY;
	}

	/** True if a neighbouring column belongs to a region without lava. */
	public static boolean isBandRegionEdge(int x, int z) {
		return !hasBandLava(bandRegion(x + 1, z)) || !hasBandLava(bandRegion(x - 1, z))
			|| !hasBandLava(bandRegion(x, z + 1)) || !hasBandLava(bandRegion(x, z - 1));
	}

	private static long bandRegion(int x, int z) {
		// Cheap deterministic warp so region borders wave instead of running straight.
		double wx = x + 10.0 * Math.sin(z / 13.0) + 6.0 * Math.sin(z / 5.3 + 1.7);
		double wz = z + 10.0 * Math.sin(x / 11.0 + 0.6) + 6.0 * Math.sin(x / 4.7 + 2.9);
		int rx = Math.floorDiv((int) Math.floor(wx), BAND_REGION);
		int rz = Math.floorDiv((int) Math.floor(wz), BAND_REGION);
		return ((long) rx << 32) ^ (rz & 0xFFFFFFFFL);
	}

	private static boolean hasBandLava(long region) {
		return random((int) (region >> 32), 7777, (int) region) < BAND_LAVA_CHANCE;
	}

	/** Wet/dry regions for the deep world's aquifer pockets. */
	private static final int REGION_XZ = 64;
	private static final int REGION_Y = 48;
	private static final Aquifer.FluidStatus WET =
		new Aquifer.FluidStatus(DimensionType.WAY_BELOW_MIN_Y, Blocks.WATER.defaultBlockState());

	/**
	 * Global fluid below -64. It never returns lava: vanilla places global lava directly,
	 * skipping the aquifer and its barriers, so per-cell lava came out as cube-shaped blocks
	 * cut off at cell and chunk borders. Instead this only says whether a large region is wet
	 * (aquifer pockets there hold water) or dry (pockets are air). The level is "none", so
	 * the aquifer never floods a whole region; pockets come from its partial-flooding noise,
	 * walled off by its barriers. Lava is chosen per pocket in {@link #isLavaAquifer}.
	 */
	/**
	 * Dry and also without lava pockets (ordinary dry regions still get lava pockets, see
	 * {@link #isLavaAquifer}). Compared by identity in AquiferMixin.
	 */
	public static final Aquifer.FluidStatus NO_POCKETS =
		new Aquifer.FluidStatus(DimensionType.WAY_BELOW_MIN_Y, Blocks.AIR.defaultBlockState());

	public static Aquifer.FluidStatus globalFluid(int x, int y, int z) {
		if (CavernLakes.inDryZone(x, y, z)) {
			// No aquifer water or lava pockets around a cavern lake: they'd sit against it
			// or on top of it.
			return NO_POCKETS;
		}
		if (CavernField.inCity(x, y, z)) {
			// None in a sculk city cavern either.
			return NO_POCKETS;
		}
		if (Showcase.nearTunnel(x, y, z, 48)) {
			// Nor around a showcase tunnel: the aquifer's barriers between pockets and open space would plug it.
			return NO_POCKETS;
		}
		if (Showcase.inside(x, y, z)) {
			// No water or lava pockets hanging in the showcase's open space.
			return NO_POCKETS;
		}
		if (CavernZones.anyWithin(x, y, z, 20)) {
			// Nor against a special cavern, which would cut them open.
			return NO_POCKETS;
		}
		double roll = random(Math.floorDiv(x, REGION_XZ), Math.floorDiv(y, REGION_Y), Math.floorDiv(z, REGION_XZ));
		double wetChance = 0.5 - 0.2 * depthProgress(y);
		return roll < wetChance ? WET : DRY;
	}

	/**
	 * Whether an aquifer pocket below -64 is lava. Vanilla uses |lava noise| > 0.3 below
	 * Y -10; here it starts a little stricter at -64 and reaches vanilla's value at the floor.
	 */
	public static boolean isLavaAquifer(int y, double lavaNoise) {
		double threshold = 0.42 - 0.12 * depthProgress(y);
		return Math.abs(lavaNoise) > threshold;
	}

	private static double random(int x, int y, int z) {
		return Hashing.unit(Hashing.hash(SEED ^ worldSeed, x, y, z));
	}
}
