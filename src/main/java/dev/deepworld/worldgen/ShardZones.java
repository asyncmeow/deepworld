package dev.deepworld.worldgen;

import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.List;

/**
 * Where the shard fields are: huge hollow caverns in the Alien depths ({@link ShardFieldFeature} hollows them
 * out) with pieces of surface biomes stuck in them: boxes of desert, snowy taiga, ocean held in by glass and
 * so on, floating in the open or half buried in the walls. Shards sit on a 3D grid of cells, one in some
 * cells; the biome source gives each shard (and the air just above it) its own biome, so its own fog.
 * Scattered through the depths, plus one zone beside every hole, joined to it by {@link ShardPassage}.
 * Shared by worldgen threads; seeded when the shadow's terrain is compiled.
 */
public final class ShardZones {
	/** The kinds of shard, in the order of the biome source's {@code shard_biomes}. */
	public enum Kind {
		DESERT, SNOWY_TAIGA, OCEAN, BADLANDS, MUSHROOM_FIELDS, CHERRY_GROVE;

		public static final Kind[] ALL = values();
	}

	private static final int CELL = 700;
	private static final int TOP = -1250;
	private static final int BAND = 220;
	private static final int BANDS = 3;
	private static final double CHANCE = 0.22;
	/** A hole's zone: this far out from the hole's middle, at about this depth. */
	public static final int HOLE_DISTANCE = 165;
	public static final int HOLE_DEPTH = -1340;
	private static final int REACH = 130;
	/** Shards: one grid cell this size, a shard in this share of the cells inside a zone. */
	private static final int SHARD_CELL = 32;
	private static final double SHARD_CHANCE = 0.55;
	/** The air above a shard that's still its biome (for its fog). */
	public static final int SHARD_AIR = 8;

	/** A zone: an ellipsoid, flatter below than above. */
	public record Zone(int cx, int cy, int cz, int rx, int up, int down, int rz) {
		/** How far the walls' noise moves them, as a part of the distance. */
		static final double ROUGH = 0.12;

		/** Normalised distance from the centre, with some wobble: below 1 is inside. */
		public double distance(int x, int y, int z) {
			return this.plain(x, y, z) + wobble(x, y, z) * ROUGH;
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
			return plain + wobble(x, y, z) * ROUGH < 1.0;
		}

		public int minY() {
			return this.cy - this.down - 4;
		}

		public int maxY() {
			return this.cy + this.up + 4;
		}

		boolean intersects(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
			int padX = this.rx + 8;
			int padZ = this.rz + 8;
			return maxX >= this.cx - padX && minX <= this.cx + padX && maxZ >= this.cz - padZ && minZ <= this.cz + padZ
				&& maxY >= this.minY() && minY <= this.maxY();
		}
	}

	/** A shard: a box of ground ({@code x0..x1, y0..y1, z0..z1}, inclusive) of one kind. */
	public record Shard(int x0, int y0, int z0, int x1, int y1, int z1, Kind kind, long hash) {
		public boolean contains(int x, int y, int z) {
			return x >= this.x0 && x <= this.x1 && y >= this.y0 && y <= this.y1 && z >= this.z0 && z <= this.z1;
		}

		/** Inside the shard's biome: the box, a little round it, and the air above it. */
		public boolean inBiome(int x, int y, int z) {
			return x >= this.x0 - 2 && x <= this.x1 + 2 && y >= this.y0 && y <= this.y1 + SHARD_AIR && z >= this.z0 - 2 && z <= this.z1 + 2;
		}
	}

	private static volatile long seed;
	private static volatile boolean ready;

	private ShardZones() {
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
		if (maxY >= HoleLayout.lowest("shard") - 80 && minY <= HoleLayout.highest("shard") + 80) {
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

	/** The shard field on show in a hole's showcase, floating in its open space (no walls), or null if there's no room. */
	public static Zone forShowcase(ChunkPos hole) {
		return SHOWCASE_ZONES.computeIfAbsent(hole.pack() ^ seed, key -> {
			int[] at = Showcase.of(hole).spot(Showcase.SHARD_FIELD, 32, 36, 0.42);
			return java.util.Optional.ofNullable(at == null ? null : new Zone(at[0], at[1], at[2], 72, 32, 36, 60));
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

	/** What's at a point for the biome source: a shard's kind, {@link #FIELD} inside a zone but not a shard, or null. */
	public static final int FIELD = -1;
	public static final int NONE = -2;

	public static int biomeAt(int x, int y, int z) {
		List<Zone> zones = near(x - 20, y - 20, z - 20, x + 20, y + 20, z + 20);
		if (zones.isEmpty()) {
			return NONE;
		}
		for (Shard shard : shardsIn(zones, x - 1, y - SHARD_AIR - 1, z - 1, x + 1, y + 1, z + 1)) {
			if (shard.inBiome(x, y, z)) {
				return shard.kind().ordinal();
			}
		}
		for (Zone zone : zones) {
			if (zone.inside(x, y, z)) {
				return FIELD;
			}
		}
		return NONE;
	}

	/** Shards (of the given zones) whose boxes, with room above for trees, touch the block box. */
	public static List<Shard> shardsIn(List<Zone> zones, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
		List<Shard> result = new ArrayList<>(0);
		// A shard lies within its own cell; the box is widened by what the test below allows.
		for (int cx = Math.floorDiv(minX - 3, SHARD_CELL); cx <= Math.floorDiv(maxX + 3, SHARD_CELL); cx++) {
			for (int cy = Math.floorDiv(minY - 16, SHARD_CELL); cy <= Math.floorDiv(maxY, SHARD_CELL); cy++) {
				for (int cz = Math.floorDiv(minZ - 3, SHARD_CELL); cz <= Math.floorDiv(maxZ + 3, SHARD_CELL); cz++) {
					Shard shard = shard(zones, cx, cy, cz);
					if (shard != null && shard.x1 + 3 >= minX && shard.x0 - 3 <= maxX && shard.z1 + 3 >= minZ && shard.z0 - 3 <= maxZ
						&& shard.y1 + 16 >= minY && shard.y0 <= maxY) {
						result.add(shard);
					}
				}
			}
		}
		return result;
	}

	private static Shard shard(List<Zone> zones, int cellX, int cellY, int cellZ) {
		long hash = Hashing.hash(seed ^ 0x5A4D, cellX, cellY, cellZ);
		if (unit(hash, 0) >= SHARD_CHANCE) {
			return null;
		}
		int sx = 9 + (int) (unit(hash, 1) * 15);
		int sz = 9 + (int) (unit(hash, 2) * 15);
		int sy = 5 + (int) (unit(hash, 3) * 8);
		int x0 = cellX * SHARD_CELL + (int) (unit(hash, 4) * (SHARD_CELL - sx));
		int y0 = cellY * SHARD_CELL + (int) (unit(hash, 5) * (SHARD_CELL - sy - 10));
		int z0 = cellZ * SHARD_CELL + (int) (unit(hash, 6) * (SHARD_CELL - sz));
		// Only inside a zone (its middle), some poking out of the walls.
		for (Zone zone : zones) {
			if (zone.distance(x0 + sx / 2, y0 + sy / 2, z0 + sz / 2) < 1.02) {
				Kind kind = Kind.ALL[(int) (unit(hash, 7) * Kind.ALL.length)];
				return new Shard(x0, y0, z0, x0 + sx - 1, y0 + sy - 1, z0 + sz - 1, kind, hash);
			}
		}
		return null;
	}

	private static Zone scattered(int cellX, int cellZ, int band) {
		long hash = Hashing.hash(seed, cellX, band + 0x5A00, cellZ);
		if (unit(hash, 0) >= CHANCE) {
			return null;
		}
		int rx = 68 + (int) (unit(hash, 1) * 52);
		int rz = 68 + (int) (unit(hash, 2) * 52);
		int up = 38 + (int) (unit(hash, 3) * 22);
		int down = 18 + (int) (unit(hash, 4) * 10);
		int cx = cellX * CELL + REACH + (int) (unit(hash, 5) * (CELL - 2 * REACH));
		int cz = cellZ * CELL + REACH + (int) (unit(hash, 6) * (CELL - 2 * REACH));
		int cy = TOP - band * BAND - up - (int) (unit(hash, 7) * (BAND - up - down));
		return new Zone(cx, cy, cz, rx, up, down, rz);
	}

	/** The side of the hole its zone (and passage) is on: by chance, but near an older hole one that keeps its caverns off that shaft. */
	public static Direction holeSide(ChunkPos hole) {
		long key = hole.pack() ^ seed;
		Direction known = HOLE_SIDES.get(key);
		if (known != null) {
			return known;
		}
		long hash = Hashing.hash(seed, hole.x(), 0x5A72, hole.z());
		Direction side = HoleWallTunnel.SIDES[(int) Math.floorMod(hash >>> 20, 4L)];
		// Those before it only: it mustn't turn round when another is dug.
		List<ChunkPos> older = new ArrayList<>();
		boolean registered = false;
		for (ChunkPos other : HoleRegistry.all()) {
			if (other.equals(hole)) {
				registered = true;
				break;
			}
			if (Math.max(Math.abs(other.x() - hole.x()), Math.abs(other.z() - hole.z())) <= 45) {
				older.add(other);
			}
		}
		if (!older.isEmpty()) {
			Direction best = side;
			int fewest = Integer.MAX_VALUE;
			for (int turn = 0; turn < 4; turn++) {
				int hits = inTheWay(hole, side, older);
				if (hits < fewest) {
					fewest = hits;
					best = side;
				}
				side = side.getClockWise();
			}
			side = best;
		}
		if (registered) {
			HOLE_SIDES.put(key, side);
		}
		return side;
	}

	private static final java.util.concurrent.ConcurrentHashMap<Long, Direction> HOLE_SIDES = new java.util.concurrent.ConcurrentHashMap<>();

	/** Where a hole's caverns are from its middle, with its shard field on this side (all the others are placed from that): x, z, radius. */
	private static int[][] places(Direction side) {
		Direction scale = side.getClockWise();
		return new int[][]{
			{side.getStepX() * HOLE_DISTANCE, side.getStepZ() * HOLE_DISTANCE, 110},
			{-side.getStepX() * LatticeZones.HOLE_DISTANCE, -side.getStepZ() * LatticeZones.HOLE_DISTANCE, 95},
			{scale.getStepX() * 140, scale.getStepZ() * 140, 100},
			{-scale.getStepX() * 110, -scale.getStepZ() * 110, 52},
			{scale.getStepX() * 205, scale.getStepZ() * 205, 135},
			// The skeleton cavern, on either side of the scale field.
			{scale.getStepX() * 205 + side.getStepX() * 145, scale.getStepZ() * 205 + side.getStepZ() * 145, 82},
			{scale.getStepX() * 205 - side.getStepX() * 145, scale.getStepZ() * 205 - side.getStepZ() * 145, 82}};
	}

	/** How badly they'd run into an older hole's shaft, or (matters less) its cavern of the same kind, which is about as deep. */
	private static int inTheWay(ChunkPos hole, Direction side, List<ChunkPos> older) {
		int[][] places = places(side);
		int hits = 0;
		for (ChunkPos other : older) {
			for (int[] place : places) {
				double dx = other.getMiddleBlockX() - hole.getMiddleBlockX() - place[0];
				double dz = other.getMiddleBlockZ() - hole.getMiddleBlockZ() - place[1];
				if (Math.hypot(dx, dz) < place[2] + 40) {
					hits += 100;
				}
			}
			int[][] theirs = places(holeSide(other));
			for (int i = 0; i < places.length; i++) {
				double dx = other.getMiddleBlockX() + theirs[i][0] - hole.getMiddleBlockX() - places[i][0];
				double dz = other.getMiddleBlockZ() + theirs[i][1] - hole.getMiddleBlockZ() - places[i][1];
				if (Math.hypot(dx, dz) < places[i][2] + theirs[i][2] + 16) {
					hits++;
				}
			}
		}
		return hits;
	}

	/** The depth of a hole's shard field ({@link HoleLayout}). */
	public static int depth(ChunkPos hole) {
		return HoleLayout.depth(hole, "shard", HOLE_DEPTH);
	}

	public static Zone forHole(ChunkPos hole) {
		long hash = Hashing.hash(seed, hole.x(), 0x5A71, hole.z());
		Direction side = holeSide(hole);
		int r = 85 + (int) (unit(hash, 1) * 25);
		return new Zone(hole.getMiddleBlockX() + side.getStepX() * HOLE_DISTANCE, depth(hole),
			hole.getMiddleBlockZ() + side.getStepZ() * HOLE_DISTANCE, r, 52 + (int) (unit(hash, 2) * 12), 24, r);
	}

	/** Smooth 3D value noise in -1..1 (cells of 12 blocks), for the zones' walls. */
	static double wobble(int x, int y, int z) {
		int gx = Math.floorDiv(x, 12);
		int gy = Math.floorDiv(y, 12);
		int gz = Math.floorDiv(z, 12);
		double fx = smooth((x - gx * 12) / 12.0);
		double fy = smooth((y - gy * 12) / 12.0);
		double fz = smooth((z - gz * 12) / 12.0);
		double result = 0.0;
		for (int i = 0; i < 8; i++) {
			int ox = i & 1;
			int oy = (i >> 1) & 1;
			int oz = (i >> 2) & 1;
			double weight = (ox == 1 ? fx : 1 - fx) * (oy == 1 ? fy : 1 - fy) * (oz == 1 ? fz : 1 - fz);
			result += weight * (Hashing.unit(Hashing.hash(seed ^ 0x3B0B, gx + ox, gy + oy, gz + oz)) * 2.0 - 1.0);
		}
		return result;
	}

	private static double smooth(double t) {
		return t * t * (3.0 - 2.0 * t);
	}

	private static double unit(long hash, int index) {
		return Hashing.unit(Hashing.hash(hash, index, 0x9E37, 0));
	}
}
