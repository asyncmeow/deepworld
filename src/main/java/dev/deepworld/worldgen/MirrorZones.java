package dev.deepworld.worldgen;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.List;

/**
 * Where the mirror caves are: ellipsoids split down the middle by a vertical plane, terrain on one
 * side being the exact reflection of the other ({@link MirrorDensityFunction}); the biome source marks
 * them {@code mirror_caves}. Scattered through the Strange depths, plus one beside every hole (its plane
 * running out from the hole's middle), joined to the hole by a passage ({@link MirrorPassage}).
 * Shared by worldgen threads; set up when the shadow's terrain is compiled.
 */
public final class MirrorZones {
	/** Scattered zones: one chance per cell of this many blocks across, per depth band. */
	private static final int CELL = 384;
	private static final int BAND = 300;
	private static final int TOP = -350;
	private static final int BANDS = 4;
	private static final double CHANCE = 0.16;
	/** A hole's zone: centre this far out from the hole's middle, at about this depth. */
	public static final int HOLE_DISTANCE = 72;
	public static final int HOLE_DEPTH = -630;
	/** A hole's zone size, picked per hole in these ranges. Along is at most 64, so the zone stops 8 blocks short of
	 * the hole's middle (the hole guard keeps that rock solid anyway) and the passage's footprint covers it. */
	private static final int HOLE_ALONG_MIN = 40;
	private static final int HOLE_ALONG_MAX = 64;
	private static final int HOLE_ACROSS_MIN = 30;
	private static final int HOLE_ACROSS_MAX = 58;
	private static final int HOLE_HEIGHT_MIN = 18;
	private static final int HOLE_HEIGHT_MAX = 34;
	/** The furthest any zone reaches from its centre, for lookups. */
	private static final int REACH = 72;

	/**
	 * A zone. {@code normalX}: the plane is x = planeX (else z = planeZ); the plane is always on a
	 * multiple of 4, so the terrain's 4-block interpolation grid mirrors onto itself. {@code across} is
	 * the half-width across the plane, {@code along} along it, {@code height} up and down. Terrain is
	 * copied from the side {@code sourceSign} points to.
	 */
	public record Zone(int cx, int cy, int cz, boolean normalX, int across, int along, int height, int sourceSign) {
		public int plane() {
			return this.normalX ? this.cx : this.cz;
		}

		/** Normalised distance from the centre: below 1 is inside. */
		public double distance(int x, int y, int z) {
			double a = (this.normalX ? x - this.cx : z - this.cz) / (double) this.across;
			double b = (this.normalX ? z - this.cz : x - this.cx) / (double) this.along;
			double c = (y - this.cy) / (double) this.height;
			return Math.sqrt(a * a + b * b + c * c);
		}

		/** How much of the reflection to use here: 1 in the middle, fading to 0 at the edge. 0 on the source side. */
		public float weight(int x, int y, int z) {
			int offset = (this.normalX ? x : z) - this.plane();
			if (offset * this.sourceSign >= 0) {
				return 0.0F;
			}
			double s = this.distance(x, y, z);
			if (s >= 1.0) {
				return 0.0F;
			}
			if (s <= 0.7) {
				return 1.0F;
			}
			double t = (1.0 - s) / 0.3;
			return (float) (t * t * (3.0 - 2.0 * t));
		}

		public int minX() {
			return this.cx - (this.normalX ? this.across : this.along);
		}

		public int maxX() {
			return this.cx + (this.normalX ? this.across : this.along);
		}

		public int minZ() {
			return this.cz - (this.normalX ? this.along : this.across);
		}

		public int maxZ() {
			return this.cz + (this.normalX ? this.along : this.across);
		}

		public boolean intersects(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
			return maxX >= this.minX() && minX <= this.maxX() && maxZ >= this.minZ() && minZ <= this.maxZ()
				&& maxY >= this.cy - this.height && minY <= this.cy + this.height;
		}
	}

	private static volatile long seed;
	private static volatile boolean ready;

	private MirrorZones() {
	}

	static void setSeed(long worldSeed) {
		seed = worldSeed;
		ready = true;
	}

	/** Zones touching the given block box. */
	public static List<Zone> near(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
		List<Zone> result = new ArrayList<>(0);
		if (!ready) {
			return result;
		}
		// Scattered zones.
		if (maxY >= TOP - BAND * BANDS - REACH && minY <= TOP + REACH) {
			for (int cellX = Math.floorDiv(minX - REACH, CELL); cellX <= Math.floorDiv(maxX + REACH, CELL); cellX++) {
				for (int cellZ = Math.floorDiv(minZ - REACH, CELL); cellZ <= Math.floorDiv(maxZ + REACH, CELL); cellZ++) {
					for (int band = 0; band < BANDS; band++) {
						Zone zone = scattered(cellX, cellZ, band);
						if (zone != null && zone.intersects(minX, minY, minZ, maxX, maxY, maxZ)) {
							result.add(zone);
						}
					}
				}
			}
		}
		// Hole zones.
		if (maxY >= HoleLayout.lowest("mirror") - HOLE_HEIGHT_MAX && minY <= HoleLayout.highest("mirror") + HOLE_HEIGHT_MAX) {
			for (ChunkPos hole : HoleRegistry.nearWithin(minX, minZ, maxX, maxZ, HOLE_DISTANCE + HOLE_ALONG_MAX)) {
				Zone zone = forHole(hole);
				if (zone.intersects(minX, minY, minZ, maxX, maxY, maxZ)) {
					result.add(zone);
				}
			}
		}
		if (maxY >= Showcase.MIN_Y && minY <= Showcase.MAX_Y) {
			for (ChunkPos hole : HoleRegistry.nearWithin(minX, minZ, maxX, maxZ, Showcase.REACH)) {
				Zone zone = forShowcase(hole);
				if (zone != null && zone.intersects(minX, minY, minZ, maxX, maxY, maxZ)) {
					result.add(zone);
				}
			}
		}
		return result;
	}

	private static final java.util.concurrent.ConcurrentHashMap<Long, java.util.Optional<Zone>> SHOWCASE_ZONES = new java.util.concurrent.ConcurrentHashMap<>();

	/**
	 * The mirror zone on show in a hole's showcase: on its floor near the far wall, so the floor and what stands on it
	 * are mirrored (at copy time, {@code MirroredSourceChunk}), or null if there's no room.
	 */
	public static Zone forShowcase(ChunkPos hole) {
		return SHOWCASE_ZONES.computeIfAbsent(hole.pack() ^ seed, key -> {
			int[] at = Showcase.of(hole).spot(Showcase.MIRROR, 36, 36, 0.62);
			if (at == null) {
				return java.util.Optional.empty();
			}
			long hash = Hashing.hash(seed, hole.x(), 0x5C03, hole.z());
			boolean normalX = unit(hash, 0) < 0.5;
			// The plane on a multiple of 4, as for every zone.
			int cx = normalX ? at[0] & ~3 : at[0];
			int cz = normalX ? at[2] : at[2] & ~3;
			return java.util.Optional.of(new Zone(cx, at[1], cz, normalX, 48, 72, 36, unit(hash, 1) < 0.5 ? 1 : -1));
		}).orElse(null);
	}

	/** The zone at a point (inside its ellipsoid), or null. */
	/** Where a zone is mostly mirrored (the reflection fades out past this), and so where the biome says so. */
	public static final double MIRRORED = 0.85;

	/** The zone whose mostly mirrored part holds this point, or null. */
	public static Zone at(int x, int y, int z) {
		for (Zone zone : near(x, y, z, x, y, z)) {
			if (zone.distance(x, y, z) < MIRRORED) {
				return zone;
			}
		}
		return null;
	}

	private static Zone scattered(int cellX, int cellZ, int band) {
		long hash = Hashing.hash(seed, cellX, band, cellZ);
		if (unit(hash, 0) >= CHANCE) {
			return null;
		}
		boolean normalX = unit(hash, 1) < 0.5;
		int across = 36 + (int) (unit(hash, 2) * 20);
		int along = 44 + (int) (unit(hash, 3) * 28);
		int height = 20 + (int) (unit(hash, 4) * 14);
		int margin = REACH;
		int cx = round4(cellX * CELL + margin + (int) (unit(hash, 5) * (CELL - 2 * margin)));
		int cz = round4(cellZ * CELL + margin + (int) (unit(hash, 6) * (CELL - 2 * margin)));
		int cy = TOP - band * BAND - height - (int) (unit(hash, 7) * (BAND - 2 * height));
		return new Zone(cx, cy, cz, normalX, across, along, height, unit(hash, 8) < 0.5 ? 1 : -1);
	}

	/** The side of the hole its zone (and passage) is on. */
	public static Direction holeSide(ChunkPos hole) {
		long hash = Hashing.hash(seed, hole.x(), 0x3172, hole.z());
		return HoleWallTunnel.SIDES[(int) Math.floorMod(hash >>> 20, 4L)];
	}

	/** The depth of a hole's mirror zone ({@link HoleLayout}). */
	public static int depth(ChunkPos hole) {
		return HoleLayout.depth(hole, "mirror", HOLE_DEPTH);
	}

	public static Zone forHole(ChunkPos hole) {
		long hash = Hashing.hash(seed, hole.x(), 0x3171, hole.z());
		Direction side = holeSide(hole);
		// The plane runs out from the hole's middle along the side, so walking out the passage you're on it.
		boolean normalX = side.getAxis() == Direction.Axis.Z;
		BlockPos centre = new BlockPos(hole.getMiddleBlockX() + side.getStepX() * HOLE_DISTANCE, depth(hole),
			hole.getMiddleBlockZ() + side.getStepZ() * HOLE_DISTANCE);
		int across = HOLE_ACROSS_MIN + (int) (unit(hash, 2) * (HOLE_ACROSS_MAX - HOLE_ACROSS_MIN + 1));
		int along = HOLE_ALONG_MIN + (int) (unit(hash, 3) * (HOLE_ALONG_MAX - HOLE_ALONG_MIN + 1));
		int height = HOLE_HEIGHT_MIN + (int) (unit(hash, 4) * (HOLE_HEIGHT_MAX - HOLE_HEIGHT_MIN + 1));
		return new Zone(centre.getX(), centre.getY(), centre.getZ(), normalX, across, along, height, unit(hash, 1) < 0.5 ? 1 : -1);
	}

	private static int round4(int value) {
		return Math.floorDiv(value, 4) * 4;
	}

	private static double unit(long hash, int index) {
		long mixed = Hashing.hash(hash, index, 0x9E37, 0);
		return (mixed >>> 11) * 0x1.0p-53;
	}
}
