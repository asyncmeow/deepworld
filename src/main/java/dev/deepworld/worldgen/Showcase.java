package dev.deepworld.worldgen;

import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.synth.PerlinNoise;

import java.util.List;

/**
 * Every hole's showcase: one huge, very tall open space beside the hole near the bottom of the
 * world, about 1,500 blocks across, open from just above the floor up to between -1800 and
 * -1400 (higher in places), so it cuts through many biome regions. Inside are rock pillars
 * from floor to roof and floating shelves; its walls, roof and floor are noisy. The rock in
 * the pillars, shelves and walls is the ordinary deep terrain, caves included.
 *
 * <p>The nearest edge is {@link #GAP} blocks from the hole. A winding, noise-warped tunnel
 * leaves the hole at about -1760 and comes out inside the showcase lower down. The floor
 * ramp and bedrock are applied after this (in {@link CavernDensityFunction}), so the floor is
 * never opened.
 *
 * <p>Shape values are density-like: negative is open. They are combined with min() after
 * the hole guard, except in any hole's guard zone, which the showcase never opens.
 */
public final class Showcase {
	public static final double RADIUS = 750.0;
	/** Hole centre to the showcase's nearest wall. */
	private static final double GAP = 70.0;
	/** Up to this fraction of the radius more, in directions away from the hole. */
	private static final double EDGE_VARIATION = 0.3;
	/** Wall and roof softness, in blocks (open to rock over this distance). */
	private static final double WALL = 24.0;
	/** Roughness of walls, roof and floor, in blocks. */
	private static final double ROUGH = 28.0;
	private static final int BOTTOM = -2022;
	private static final int TOP_LOW = -1800;
	private static final int TOP_HIGH = -1400;
	/** Rolling floor: up to this many blocks of hills. */
	private static final int FLOOR_HILLS = 30;

	private static final int WORM_POINTS = 48;
	private static final int WORM_START_Y = -1760;
	private static final int WORM_END_Y = -1830;
	/** How far into the showcase the tunnel ends. */
	private static final double WORM_INSIDE = 60.0;

	/** Lowest and highest Y the shape (with its tunnel) can open. */
	public static final int MIN_Y = BOTTOM - 4;
	public static final int MAX_Y = TOP_HIGH + (int) (WALL + ROUGH) + 8;
	/** Furthest any part reaches from its hole, horizontally. */
	public static final int REACH = (int) (GAP + 2.0 * RADIUS * (1.0 + EDGE_VARIATION) + WALL + ROUGH + 16);

	private final double holeX;
	private final double holeZ;
	private final double cx;
	private final double cz;
	/** Angle from the centre toward the hole. */
	private final double holeAngle;
	private final double[] wormX = new double[WORM_POINTS + 1];
	private final double[] wormY = new double[WORM_POINTS + 1];
	private final double[] wormZ = new double[WORM_POINTS + 1];
	private final double[] wormR = new double[WORM_POINTS + 1];
	private final double wormMinX;
	private final double wormMaxX;
	private final double wormMinZ;
	private final double wormMaxZ;

	private static volatile Noises noises;

	private record Noises(long seed, PerlinNoise edge, PerlinNoise top, PerlinNoise floor, PerlinNoise rough,
		PerlinNoise pillars, PerlinNoise pillarShape, PerlinNoise shelves, PerlinNoise worm) {
		static Noises create(long seed) {
			RandomSource random = RandomSource.create(seed ^ 0x5CA1AB1E0DDBA11L);
			return new Noises(seed, new PerlinNoise(random.fork()), new PerlinNoise(random.fork()), new PerlinNoise(random.fork()),
				new PerlinNoise(random.fork()), new PerlinNoise(random.fork()), new PerlinNoise(random.fork()),
				new PerlinNoise(random.fork()), new PerlinNoise(random.fork()));
		}
	}

	private static Noises noises() {
		long seed = DeepFluids.worldSeed();
		Noises current = noises;
		if (current == null || current.seed() != seed) {
			current = Noises.create(seed);
			noises = current;
		}
		return current;
	}

	private Showcase(ChunkPos hole, long seed) {
		long hash = Hashing.hash(seed ^ 0x51A7E5C0DE5L, hole.x(), 0, hole.z());
		double angle = Hashing.unit(hash) * Math.PI * 2.0;
		double dirX = Math.cos(angle);
		double dirZ = Math.sin(angle);
		this.holeX = hole.getMiddleBlockX() + 0.5;
		this.holeZ = hole.getMiddleBlockZ() + 0.5;
		this.cx = this.holeX + dirX * (RADIUS + GAP);
		this.cz = this.holeZ + dirZ * (RADIUS + GAP);
		this.holeAngle = Math.atan2(this.holeZ - this.cz, this.holeX - this.cx);

		// The tunnel: from just inside the hole's footprint to inside the showcase, bending
		// side to side and up and down along the way.
		double startX = this.holeX + dirX * 7.0;
		double startZ = this.holeZ + dirZ * 7.0;
		double endX = this.holeX + dirX * (GAP + WORM_INSIDE);
		double endZ = this.holeZ + dirZ * (GAP + WORM_INSIDE);
		double sideX = -dirZ;
		double sideZ = dirX;
		double swing = 14.0 + Hashing.unit(Hashing.hash(hash, 1, 0, 0)) * 14.0;
		double waves = 1.0 + Math.floor(Hashing.unit(Hashing.hash(hash, 2, 0, 0)) * 2.0);
		double phase = Hashing.unit(Hashing.hash(hash, 3, 0, 0)) * Math.PI * 2.0;
		double minX = Double.MAX_VALUE;
		double maxX = -Double.MAX_VALUE;
		double minZ = Double.MAX_VALUE;
		double maxZ = -Double.MAX_VALUE;
		for (int i = 0; i <= WORM_POINTS; i++) {
			double t = (double) i / WORM_POINTS;
			double envelope = Math.sin(Math.PI * t);
			double lateral = envelope * swing * Math.sin(Math.PI * waves * t + phase);
			double vertical = envelope * 8.0 * Math.sin(Math.PI * 3.0 * t + phase * 0.7);
			this.wormX[i] = startX + (endX - startX) * t + sideX * lateral;
			this.wormZ[i] = startZ + (endZ - startZ) * t + sideZ * lateral;
			this.wormY[i] = WORM_START_Y + (WORM_END_Y - WORM_START_Y) * t + vertical;
			this.wormR[i] = 8.5 + 1.5 * Math.sin(Math.PI * 5.0 * t + phase) + 1.5 * t;
			minX = Math.min(minX, this.wormX[i]);
			maxX = Math.max(maxX, this.wormX[i]);
			minZ = Math.min(minZ, this.wormZ[i]);
			maxZ = Math.max(maxZ, this.wormZ[i]);
		}
		this.wormMinX = minX - 12;
		this.wormMaxX = maxX + 12;
		this.wormMinZ = minZ - 12;
		this.wormMaxZ = maxZ + 12;
	}

	private static final java.util.concurrent.ConcurrentHashMap<Long, Showcase> CACHE = new java.util.concurrent.ConcurrentHashMap<>();
	private static volatile long cacheSeed;

	public static Showcase of(ChunkPos hole) {
		long seed = DeepFluids.worldSeed();
		if (seed != cacheSeed) {
			CACHE.clear();
			cacheSeed = seed;
		}
		return CACHE.computeIfAbsent(hole.pack(), key -> new Showcase(hole, seed));
	}

	/** Showcases of holes that could reach the given block rectangle. */
	public static List<Showcase> near(int minX, int minZ, int maxX, int maxZ) {
		List<Showcase> all = all();
		List<Showcase> result = null;
		for (Showcase showcase : all) {
			if (showcase.mayReach(minX, minZ, maxX, maxZ)) {
				if (result == null) {
					result = new java.util.ArrayList<>(2);
				}
				result.add(showcase);
			}
		}
		return result == null ? List.of() : result;
	}

	/** Every registered hole's showcase, rebuilt when the hole registry or seed changes (this is on worldgen's hot path). */
	private record AllShowcases(int version, long seed, List<Showcase> showcases) {
	}

	private static volatile AllShowcases all;

	private static List<Showcase> all() {
		int version = HoleRegistry.version();
		long seed = DeepFluids.worldSeed();
		AllShowcases current = all;
		if (current == null || current.version() != version || current.seed() != seed) {
			List<Showcase> showcases = new java.util.ArrayList<>();
			for (ChunkPos hole : HoleRegistry.all()) {
				showcases.add(of(hole));
			}
			current = new AllShowcases(version, seed, List.copyOf(showcases));
			all = current;
		}
		return current.showcases();
	}

	/** Points along the tunnel's centreline, from the hole to the showcase. */
	public List<net.minecraft.core.BlockPos> tunnelCentre() {
		List<net.minecraft.core.BlockPos> points = new java.util.ArrayList<>();
		for (int i = 0; i <= WORM_POINTS; i++) {
			points.add(net.minecraft.core.BlockPos.containing(this.wormX[i], this.wormY[i], this.wormZ[i]));
		}
		return points;
	}

	public double centreX() {
		return this.cx;
	}

	public double centreZ() {
		return this.cz;
	}

	/** Bounding check for a block rectangle. */
	public boolean mayReach(int minX, int minZ, int maxX, int maxZ) {
		double reach = RADIUS * (1.0 + EDGE_VARIATION) + WALL + ROUGH;
		boolean main = maxX >= this.cx - reach && minX <= this.cx + reach && maxZ >= this.cz - reach && minZ <= this.cz + reach;
		return main || this.wormMayReach(minX, minZ, maxX, maxZ);
	}

	private boolean wormMayReach(int minX, int minZ, int maxX, int maxZ) {
		return maxX >= this.wormMinX && minX <= this.wormMaxX && maxZ >= this.wormMinZ && minZ <= this.wormMaxZ;
	}

	/** The wall's distance from the centre in the direction of (x, z). */
	private double radiusAt(double angle) {
		Noises n = noises();
		// Zero variation toward the hole, so the nearest wall is GAP away from it.
		double away = (1.0 - Math.cos(angle - this.holeAngle)) * 0.5;
		double wobble = n.edge().get(Math.cos(angle) * 2.5 + this.cx * 1e-3, Math.sin(angle) * 2.5, this.cz * 1e-3);
		return RADIUS * (1.0 + EDGE_VARIATION * away * (0.5 + 0.5 * Math.clamp(wobble * 1.5, -1.0, 1.0)));
	}

	/** Per-column part of the shape, so volume sampling only computes it once per column. */
	public final class Column {
		final double horizontal;
		final double top;
		final double bottom;
		final double pillar;
		/** 0 at the tunnel's exit, rising to 1 at 60 blocks out: no pillars or shelves right at the exit. */
		final double pillarScale;
		final int x;
		final int z;

		Column(int x, int z) {
			Noises n = noises();
			this.x = x;
			this.z = z;
			double dx = x - Showcase.this.cx;
			double dz = z - Showcase.this.cz;
			double distance = Math.sqrt(dx * dx + dz * dz);
			// Blocks inside the wall (negative) or outside it (positive), before 3D roughness.
			this.horizontal = distance - Showcase.this.radiusAt(Math.atan2(dz, dx));
			double tall = 0.5 + 0.5 * Math.clamp(n.top().get(x / 700.0, 0.0, z / 700.0) * 1.6, -1.0, 1.0);
			this.top = TOP_LOW + (TOP_HIGH - TOP_LOW) * Math.pow(tall, 1.6);
			this.bottom = BOTTOM + FLOOR_HILLS * Math.max(0.0, n.floor().get(x / 240.0, 0.0, z / 240.0) * 1.5);
			this.pillar = n.pillars().get(x / 120.0, 0.0, z / 120.0);
			double exitDistance = Math.hypot(x - Showcase.this.wormX[WORM_POINTS], z - Showcase.this.wormZ[WORM_POINTS]);
			this.pillarScale = Math.clamp((exitDistance - 25.0) / 35.0, 0.0, 1.0);
		}

		private Showcase showcase() {
			return Showcase.this;
		}

		/** True if nothing in this column can be open in the main space. */
		boolean outside() {
			return this.horizontal > WALL + ROUGH;
		}

		/** Density-like value of the main space (negative is open). */
		float value(int y) {
			if (this.outside() || y < this.bottom - ROUGH || y > this.top + WALL + ROUGH) {
				return 1.0F;
			}
			Noises n = noises();
			double rough = n.rough().get(this.x / 48.0, y / 40.0, this.z / 48.0) * ROUGH;
			double side = (this.horizontal + rough) / WALL;
			double roof = (y - this.top + rough) / WALL;
			double floor = (this.bottom - y + rough * 0.5) / (WALL * 0.5);
			double edge = Math.max(side, Math.max(roof, floor));
			// Pillars: floor-to-roof columns, narrowing and swelling with height.
			double pillar = this.pillar + 0.3 * n.pillarShape().get(this.x / 40.0, y / 60.0, this.z / 40.0);
			double shelf = n.shelves().get(this.x / 180.0, y / 24.0, this.z / 180.0);
			double solid = Math.max((pillar - 0.42) * 6.0, (shelf - 0.5) * 6.0) * this.pillarScale;
			double value = Math.max(edge, -1.0 + Math.max(0.0, solid) * 2.0);
			return (float) (Math.clamp(value, -1.0, 1.0) * 0.8);
		}
	}

	/** The last column each thread asked {@link #inside} about: worldgen asks for every open block of one in turn. */
	private static final ThreadLocal<Column[]> LAST_COLUMN = ThreadLocal.withInitial(() -> new Column[1]);

	private Column lastColumn(int x, int z) {
		Column[] last = LAST_COLUMN.get();
		if (last[0] == null || last[0].x != x || last[0].z != z || last[0].showcase() != this) {
			last[0] = this.column(x, z);
		}
		return last[0];
	}

	public Column column(int x, int z) {
		return new Column(x, z);
	}

	/** True within {@code margin} blocks of any showcase's tunnel (for keeping geodes, rooms and springs out of it). */
	public static boolean nearTunnel(int x, int y, int z, int margin) {
		if (y > WORM_START_Y + 24 + margin || y < WORM_END_Y - 24 - margin) {
			return false;
		}
		for (Showcase showcase : near(x - margin, z - margin, x + margin, z + margin)) {
			if (showcase.tunnelDistance(x, y, z) < margin) {
				return true;
			}
		}
		return false;
	}

	/** {lowest, highest} Y a showcase tunnel can occupy in this box, or null if none passes through it. */
	public static int[] tunnelSpanY(int minX, int minZ, int maxX, int maxZ) {
		for (Showcase showcase : near(minX, minZ, maxX, maxZ)) {
			if (maxX >= showcase.wormMinX && minX <= showcase.wormMaxX && maxZ >= showcase.wormMinZ && minZ <= showcase.wormMaxZ) {
				return new int[]{WORM_END_Y - 24, WORM_START_Y + 24};
			}
		}
		return null;
	}

	/** Deep biomes on show in the showcase (each a zone of its own system, placed here as well as elsewhere). */
	public static final int SHARD_FIELD = 0;
	public static final int LATTICE = 1;
	public static final int LOW_GRAVITY = 2;
	public static final int MIRROR = 3;
	private final int[][] spots = new int[4][];
	private final boolean[] spotsDone = new boolean[4];

	/**
	 * Where this showcase holds a zone of the given kind ({@link #SHARD_FIELD}..{@link #MIRROR}), {x, y, z}, or null if
	 * there's no room: spread across the far half of the floor from the hole (the part you look out over from the
	 * tunnel), {@code out} of the radius from the middle. A mirror zone sits on the floor so the floor and what's on it
	 * are mirrored (at copy time); the others hang in the open with {@code down} blocks below them clear and room above.
	 */
	public synchronized int[] spot(int kind, int up, int down, double out) {
		if (this.spotsDone[kind]) {
			return this.spots[kind];
		}
		this.spotsDone[kind] = true;
		double angle = this.holeAngle + Math.PI + (kind - 1.5) * 0.75;
		int x = (int) Math.round(this.cx + Math.cos(angle) * RADIUS * out);
		int z = (int) Math.round(this.cz + Math.sin(angle) * RADIUS * out);
		Column column = this.column(x, z);
		String[] names = {"shard field", "lattice", "low gravity", "mirror"};
		int y = column.outside() ? Integer.MIN_VALUE : kind == MIRROR ? (int) column.bottom + down / 3 : (int) column.bottom + down + 30;
		if (column.outside() || y + up + 20 > column.top) {
			dev.deepworld.DeepWorld.LOGGER.info("Deep World: no room for the showcase's {} at {} {} (floor {}, roof {})", names[kind], x, z,
				(int) column.bottom, (int) column.top);
			return null;
		}
		this.spots[kind] = new int[]{x, y, z};
		dev.deepworld.DeepWorld.LOGGER.info("Deep World: showcase {} at [{}, {}, {}] (floor {}, roof {})", names[kind], x, y, z,
			(int) column.bottom, (int) column.top);
		return this.spots[kind];
	}

	/** Districts: discs this far from the middle (a fraction of the radius), this wide, from floor to roof. */
	private static final double DISTRICT_RING = 0.6;
	private static final double DISTRICT_RADIUS = 95.0;
	/** Angles of the districts from the direction of the hole (the near half; the zones' spots are on the far half). */
	private static final double[] DISTRICT_ANGLES = {-1.5, -0.75, 0.0, 0.75, 1.5};

	/**
	 * Which of {@code count} districts (up to five) of any showcase holds (x, y, z), or -1: the single-colour biomes
	 * get one each, so every hole has them near. Discs across the near half of the floor, from wall to roof.
	 */
	public static int districtAt(int x, int y, int z, int count) {
		if (y < MIN_Y || y > MAX_Y) {
			return -1;
		}
		for (Showcase showcase : near(x, z, x, z)) {
			for (int i = 0; i < Math.min(count, DISTRICT_ANGLES.length); i++) {
				double angle = showcase.holeAngle + DISTRICT_ANGLES[i];
				double dx = x - (showcase.cx + Math.cos(angle) * RADIUS * DISTRICT_RING);
				double dz = z - (showcase.cz + Math.sin(angle) * RADIUS * DISTRICT_RING);
				if (dx * dx + dz * dz < DISTRICT_RADIUS * DISTRICT_RADIUS) {
					return i;
				}
			}
		}
		return -1;
	}

	/** A few blocks above the shape's floor at (x, z) (pillars and shelves aside), for {@code goto}. */
	public int floorAt(int x, int z) {
		return (int) Math.ceil(this.column(x, z).bottom + ROUGH * 0.5) + 2;
	}

	/** {x, z} of a district's middle, for {@code goto}. */
	public int[] districtCentre(int index) {
		double angle = this.holeAngle + DISTRICT_ANGLES[index];
		return new int[]{(int) Math.round(this.cx + Math.cos(angle) * RADIUS * DISTRICT_RING), (int) Math.round(this.cz + Math.sin(angle) * RADIUS * DISTRICT_RING)};
	}

	/** True if a zone centred here is one of a showcase's (in its open space): built without walls round it. */
	public static boolean holdsZone(int x, int y, int z) {
		return inside(x, y, z);
	}

	/** The tunnel's box, {minX, minZ, maxX, maxZ} (for copying it ahead, {@link PreCopy}). */
	public int[] tunnelBox() {
		return new int[]{(int) Math.floor(this.wormMinX), (int) Math.floor(this.wormMinZ), (int) Math.ceil(this.wormMaxX), (int) Math.ceil(this.wormMaxZ)};
	}

	/** True in the core of any showcase tunnel (at least a block in from its wall). */
	public static boolean inTunnel(int x, int y, int z) {
		for (Showcase showcase : near(x, z, x, z)) {
			if (showcase.tunnelDistance(x, y, z) < -1.0) {
				return true;
			}
		}
		return false;
	}

	/** Distance from (x, y, z) to the tunnel's wall (negative inside it). */
	private double tunnelDistance(int x, int y, int z) {
		if (x < this.wormMinX - 40 || x > this.wormMaxX + 40 || z < this.wormMinZ - 40 || z > this.wormMaxZ + 40) {
			return Double.MAX_VALUE;
		}
		double best = Double.MAX_VALUE;
		for (int i = 0; i < WORM_POINTS; i++) {
			double ax = this.wormX[i];
			double ay = this.wormY[i];
			double az = this.wormZ[i];
			double bx = this.wormX[i + 1] - ax;
			double by = this.wormY[i + 1] - ay;
			double bz = this.wormZ[i + 1] - az;
			double lengthSq = bx * bx + by * by + bz * bz;
			double t = Math.clamp(((x - ax) * bx + (y - ay) * by + (z - az) * bz) / lengthSq, 0.0, 1.0);
			double px = ax + bx * t - x;
			double py = ay + by * t - y;
			double pz = az + bz * t - z;
			double radius = this.wormR[i] + (this.wormR[i + 1] - this.wormR[i]) * t;
			best = Math.min(best, Math.sqrt(px * px + py * py + pz * pz) - radius);
		}
		return best;
	}

	/** Density-like value of the tunnel from the hole (negative is open). */
	public float worm(int x, int y, int z) {
		if (x < this.wormMinX || x > this.wormMaxX || z < this.wormMinZ || z > this.wormMaxZ
			|| y > WORM_START_Y + 24 || y < WORM_END_Y - 24) {
			return 1.0F;
		}
		double best = Double.MAX_VALUE;
		for (int i = 0; i < WORM_POINTS; i++) {
			double ax = this.wormX[i];
			double ay = this.wormY[i];
			double az = this.wormZ[i];
			double bx = this.wormX[i + 1] - ax;
			double by = this.wormY[i + 1] - ay;
			double bz = this.wormZ[i + 1] - az;
			double lengthSq = bx * bx + by * by + bz * bz;
			double t = Math.clamp(((x - ax) * bx + (y - ay) * by + (z - az) * bz) / lengthSq, 0.0, 1.0);
			double px = ax + bx * t - x;
			double py = ay + by * t - y;
			double pz = az + bz * t - z;
			double radius = this.wormR[i] + (this.wormR[i + 1] - this.wormR[i]) * t;
			// Flatter floor: distances below the centreline count for more.
			if (py > 0) {
				py *= 1.4;
			}
			double distance = (Math.sqrt(px * px + py * py + pz * pz) - radius) / radius;
			best = Math.min(best, distance);
		}
		if (best > 1.5) {
			return 1.0F;
		}
		double wobble = noises().worm().get(x / 9.0, y / 7.0, z / 9.0) * 0.25;
		return (float) (Math.clamp(best + wobble, -1.0, 1.0) * 0.8);
	}

	/**
	 * {top, bottom} Y of where this showcase's main space can be open in the column at (x, z)
	 * (with room for wall and roof roughness), or null if the column is outside it.
	 */
	public int[] openSpan(int x, int z) {
		double dx = x - this.cx;
		double dz = z - this.cz;
		if (dx * dx + dz * dz > Math.pow(RADIUS * (1.0 + EDGE_VARIATION) + WALL + ROUGH, 2)) {
			return null;
		}
		Column column = this.column(x, z);
		if (column.outside()) {
			return null;
		}
		return new int[]{(int) Math.ceil(column.top + WALL + ROUGH), (int) Math.floor(column.bottom - ROUGH)};
	}

	/** True if (x, y, z) is inside any showcase's main space (for dry aquifers and the fill). */
	public static boolean inside(int x, int y, int z) {
		if (y < MIN_Y || y > MAX_Y) {
			return false;
		}
		for (Showcase showcase : near(x, z, x, z)) {
			double dx = x - showcase.cx;
			double dz = z - showcase.cz;
			if (dx * dx + dz * dz > Math.pow(RADIUS * (1.0 + EDGE_VARIATION) + 16.0, 2)) {
				continue;
			}
			Column column = showcase.lastColumn(x, z);
			// Generous: a little past the wall counts, so pockets right at it stay dry too.
			if (!column.outside() && column.horizontal < 16.0 && y > column.bottom - 16 && y < column.top + 32) {
				return true;
			}
		}
		return false;
	}

	/** True if a box comes within 16 blocks of any showcase tunnel's bounds (for keeping caverns, and their lake shells, off it). */
	public static boolean overlapsTunnel(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
		if (maxY < WORM_END_Y - 40 || minY > WORM_START_Y + 40) {
			return false;
		}
		for (Showcase showcase : near(minX, minZ, maxX, maxZ)) {
			if (maxX >= showcase.wormMinX - 16 && minX <= showcase.wormMaxX + 16
				&& maxZ >= showcase.wormMinZ - 16 && minZ <= showcase.wormMaxZ + 16) {
				return true;
			}
		}
		return false;
	}

	/** True if a box might overlap any showcase's main space (for keeping caverns out). */
	public static boolean overlaps(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
		if (maxY < MIN_Y || minY > MAX_Y) {
			return false;
		}
		for (Showcase showcase : near(minX, minZ, maxX, maxZ)) {
			double nx = Math.clamp(showcase.cx, minX, maxX);
			double nz = Math.clamp(showcase.cz, minZ, maxZ);
			double distance = Math.hypot(nx - showcase.cx, nz - showcase.cz);
			if (distance < RADIUS * (1.0 + EDGE_VARIATION) + WALL + ROUGH && minY < TOP_HIGH + WALL + ROUGH) {
				// Close check with the real wall in the box's direction.
				double angle = Math.atan2((minZ + maxZ) * 0.5 - showcase.cz, (minX + maxX) * 0.5 - showcase.cx);
				if (distance < showcase.radiusAt(angle) + WALL + ROUGH + 16) {
					return true;
				}
			}
		}
		return false;
	}
}
