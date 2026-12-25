package dev.deepworld.worldgen;

import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.List;

/**
 * Where the lattice is: enormous dark voids in the Alien depths, crossed by a sparse 3D grid of blackstone
 * beams ({@link LatticeFeature} hollows them and lays the beams). No floor you can see: the lower part of the void is
 * a deep, dark pool covering most of its width, so a fall ends in water. Each zone has its own grid, centred on the zone; a hole's zone also
 * has an unbroken beam along the line from the hole through its middle, which {@link LatticePassage} comes out
 * onto. Scattered through the depths (never across a scattered shard field), plus one beside every hole, on the
 * side away from its shard field. Shared by worldgen threads; seeded when the shadow's terrain is compiled.
 */
public final class LatticeZones {
	private static final int CELL = 720;
	private static final int TOP = -1300;
	private static final int BAND = 320;
	private static final int BANDS = 2;
	private static final double CHANCE = 0.2;
	public static final int HOLE_DISTANCE = 150;
	public static final int HOLE_DEPTH = -1620;
	private static final int REACH = 120;
	/** The grid: nodes this far apart. */
	public static final int SPACING_XZ = 24;
	public static final int SPACING_Y = 20;
	/** Shares of the grid's edges that have a beam, across and up. */
	private static final double ACROSS = 0.32;
	private static final double UP = 0.2;
	/**
	 * Out to this distance the void is walled in: open space there (a neighbouring cavern) is filled, so the void
	 * is closed, the pool can't drain, and no wall fragments are left floating where a cavern ate through.
	 */
	public static final double SHELL = 1.12;
	/** The pool's surface, as a share of the way from the middle to the bottom: high enough to cover most of the width. */
	private static final double POOL = 0.55;

	/**
	 * A zone: an ellipsoid, deeper below its middle than above. {@code row} is the axis of the unbroken beam
	 * through the middle (a hole's zone), or null.
	 */
	public record Zone(int cx, int cy, int cz, int rx, int up, int down, int rz, Direction.Axis row, long hash) {
		/** How far the walls' noise moves them, as a part of the distance. */
		static final double ROUGH = 0.08;

		/** Normalised distance from the centre, with some wobble: below 1 is inside. */
		public double distance(int x, int y, int z) {
			return this.plain(x, y, z) + ShardZones.wobble(x, y, z) * ROUGH;
		}

		/** The distance without the wobble, which moves it by {@link #ROUGH} at most. */
		double plain(int x, int y, int z) {
			double dx = (x - this.cx) / (double) this.rx;
			double dz = (z - this.cz) / (double) this.rz;
			double dy = (y - this.cy) / (double) (y >= this.cy ? this.up : this.down);
			return Math.sqrt(dx * dx + dy * dy + dz * dz);
		}

		/** The same as {@code distance(x, y, z) < 1.0}, with the noise worked out only near the wall, where it can matter. */
		public boolean inside(int x, int y, int z) {
			double plain = this.plain(x, y, z);
			if (Math.abs(plain - 1.0) > ROUGH + 1.0E-6) {
				return plain < 1.0;
			}
			return plain + ShardZones.wobble(x, y, z) * ROUGH < 1.0;
		}

		/** Including the shell ({@link #SHELL}). */
		public int minY() {
			return this.cy - (int) (this.down * SHELL) - 4;
		}

		public int maxY() {
			return this.cy + (int) (this.up * SHELL) + 4;
		}

		/** Below this the void is water (so falls end in water nearly everywhere but near the walls). */
		public int poolTop() {
			return this.cy - (int) (this.down * POOL);
		}

		boolean intersects(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
			int padX = (int) (this.rx * SHELL) + 12;
			int padZ = (int) (this.rz * SHELL) + 12;
			return maxX >= this.cx - padX && minX <= this.cx + padX && maxZ >= this.cz - padZ && minZ <= this.cz + padZ
				&& maxY >= this.minY() && minY <= this.maxY();
		}

		/** Whether the beam from grid node (i, j, k) one step along the axis is there. */
		public boolean beam(int i, int j, int k, Direction.Axis axis) {
			int mx = this.cx + i * SPACING_XZ + (axis == Direction.Axis.X ? SPACING_XZ / 2 : 0);
			int my = this.cy + j * SPACING_Y + (axis == Direction.Axis.Y ? SPACING_Y / 2 : 0);
			int mz = this.cz + k * SPACING_XZ + (axis == Direction.Axis.Z ? SPACING_XZ / 2 : 0);
			if (my < this.poolTop() || this.distance(mx, my, mz) >= 0.95) {
				return false;
			}
			if (axis == this.row && j == 0 && (axis == Direction.Axis.X ? k == 0 : i == 0)) {
				return true;
			}
			double chance = axis == Direction.Axis.Y ? UP : ACROSS;
			return Hashing.unit(Hashing.hash(this.hash, i * 3 + axis.ordinal(), j, k)) < chance;
		}
	}

	private static volatile long seed;
	private static volatile boolean ready;

	private LatticeZones() {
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
		if (maxY >= HoleLayout.lowest("lattice") - 130 && minY <= HoleLayout.highest("lattice") + 80) {
			for (ChunkPos hole : HoleRegistry.nearWithin(minX, minZ, maxX, maxZ, HOLE_DISTANCE + REACH)) {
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
	 * The lattice on show in a hole's showcase, hanging in its open space, or null if there's no room. Built without the
	 * shell or the pool ({@link LatticeFeature}): there's no cave round it to wall off.
	 */
	public static Zone forShowcase(ChunkPos hole) {
		return SHOWCASE_ZONES.computeIfAbsent(hole.pack() ^ seed, key -> {
			int[] at = Showcase.of(hole).spot(Showcase.LATTICE, 40, 40, 0.42);
			return java.util.Optional.ofNullable(at == null ? null
				: new Zone(at[0], at[1], at[2], 56, 40, 40, 56, null, Hashing.hash(seed, hole.x(), 0x5C01, hole.z())));
		}).orElse(null);
	}

	/** Scattered zones (not holes', which come and go) touching the given block box. */
	public static List<Zone> scatteredNear(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
		List<Zone> result = new ArrayList<>(0);
		if (!ready || maxY < TOP - BAND * BANDS - REACH || minY > TOP + REACH) {
			return result;
		}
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
		return result;
	}

	/** The zone at a point (inside it), or null. */
	public static Zone at(int x, int y, int z) {
		for (Zone zone : near(x, y, z, x, y, z)) {
			if (zone.inside(x, y, z)) {
				return zone;
			}
		}
		return null;
	}

	private static Zone scattered(int cellX, int cellZ, int band) {
		long hash = Hashing.hash(seed, cellX, band + 0x1A00, cellZ);
		if (unit(hash, 0) >= CHANCE) {
			return null;
		}
		int rx = 75 + (int) (unit(hash, 1) * 35);
		int rz = 75 + (int) (unit(hash, 2) * 35);
		int up = 45 + (int) (unit(hash, 3) * 20);
		int down = 80 + (int) (unit(hash, 4) * 25);
		int cx = cellX * CELL + REACH + (int) (unit(hash, 5) * (CELL - 2 * REACH));
		int cz = cellZ * CELL + REACH + (int) (unit(hash, 6) * (CELL - 2 * REACH));
		int cy = TOP - band * BAND - up - (int) (unit(hash, 7) * Math.max(0, BAND - up - down));
		Zone zone = new Zone(cx, cy, cz, rx, up, down, rz, null, hash);
		// Never across a scattered shard field (both hollow out their zone).
		if (!ShardZones.scatteredNear(cx - rx, zone.minY(), cz - rz, cx + rx, zone.maxY(), cz + rz).isEmpty()) {
			return null;
		}
		return zone;
	}

	/** The side of the hole its zone (and passage) is on: away from its shard field. */
	public static Direction holeSide(ChunkPos hole) {
		return ShardZones.holeSide(hole).getOpposite();
	}

	/** The depth of a hole's lattice ({@link HoleLayout}). */
	public static int depth(ChunkPos hole) {
		return HoleLayout.depth(hole, "lattice", HOLE_DEPTH);
	}

	public static Zone forHole(ChunkPos hole) {
		long hash = Hashing.hash(seed, hole.x(), 0x1A71, hole.z());
		Direction side = holeSide(hole);
		int r = 80 + (int) (unit(hash, 1) * 15);
		return new Zone(hole.getMiddleBlockX() + side.getStepX() * HOLE_DISTANCE, depth(hole), hole.getMiddleBlockZ() + side.getStepZ() * HOLE_DISTANCE,
			r, 50 + (int) (unit(hash, 2) * 10), 90, r, side.getAxis(), hash);
	}

	private static double unit(long hash, int index) {
		return Hashing.unit(Hashing.hash(hash, index, 0x9E37, 0));
	}
}
