package dev.deepworld.worldgen;

import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Big caverns of one kind, placed by shape rather than by biome weight: ellipsoids scattered on a grid of cells in
 * depth bands, plus one beside every hole (out along a side picked from the hole's shard field side, so a hole's
 * caverns don't pile up on one side). A feature hollows and decorates them; the biome source gives them their biome
 * (its {@code cavern_biomes} names them by {@link #name}). The lattice and shard fields predate this and have their
 * own classes. Shared by worldgen threads; seeded when the shadow's terrain is compiled.
 */
public final class CavernZones {
	/** Low-gravity caverns ({@link LowGravityFeature}, {@link LowGravity}). */
	public static final CavernZones LOW_GRAVITY = register(new CavernZones("low_gravity", 0x10C6,
		600, -820, 220, 2, 0.22, 70, 100, 50, 70, 18, 26, 140, -1000, 1));
	/** Stopped time ({@link StoppedTimeFeature}). */
	public static final CavernZones STOPPED_TIME = register(new CavernZones("stopped_time", 0x57A7,
		560, -1260, 300, 2, 0.16, 38, 52, 20, 28, 10, 14, 110, -1480, 3));
	/** Scale fields ({@link ScaleFieldsFeature}, {@link dev.deepworld.world.ScaleField}): the further in, the smaller you get.
	 * Wide (105-135 across the middle) so the shrinking is spread over about 60 blocks. */
	public static final CavernZones SCALE_FIELDS = register(new CavernZones("scale_fields", 0x5CA1,
		720, -1100, 260, 2, 0.18, 105, 135, 38, 50, 14, 20, 205, -1160, 1));

	/**
	 * Skeleton caverns ({@link SkeletonCavernFeature}): one beside every scale field, scattered or a hole's, opening wide
	 * into it with their floors level ({@link #beside}). None where another scattered cavern is in the way.
	 */
	public static final CavernZones SKELETONS = register(new CavernZones(SCALE_FIELDS, "skeleton_cavern", 0x5E1E, 64, 82, 34, 44));

	private static Map<String, CavernZones> byName;

	/** A zone: an ellipsoid, {@code up} above its middle and {@code down} below. */
	public record Zone(int cx, int cy, int cz, int rx, int up, int down, int rz, long hash) {
		/** How far the walls' noise moves them, as a part of the distance. */
		static final double ROUGH = 0.1;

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

		public int minY() {
			return this.cy - this.down - 4;
		}

		public int maxY() {
			return this.cy + this.up + 4;
		}

		boolean intersects(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
			int padX = this.rx + 10;
			int padZ = this.rz + 10;
			return maxX >= this.cx - padX && minX <= this.cx + padX && maxZ >= this.cz - padZ && minZ <= this.cz + padZ
				&& maxY >= this.minY() && minY <= this.maxY();
		}
	}

	public final String name;
	private final int salt;
	private final int cell;
	private final int top;
	private final int band;
	private final int bands;
	private final double chance;
	private final int rxMin;
	private final int rxMax;
	private final int upMin;
	private final int upMax;
	private final int downMin;
	private final int downMax;
	public final int holeDistance;
	public final int holeDepth;
	/** Quarter turns clockwise from the hole's shard field side. */
	private final int holeTurn;
	private final int reach;
	/** The kind each of these is beside, or null for a kind placed on its own. */
	private final CavernZones host;
	private volatile long seed;
	private volatile boolean ready;

	private CavernZones(CavernZones host, String name, int salt, int rxMin, int rxMax, int upMin, int upMax) {
		this.host = host;
		this.name = name;
		this.salt = salt;
		this.cell = host.cell;
		this.top = host.top;
		this.band = host.band;
		this.bands = host.bands;
		this.chance = host.chance;
		this.rxMin = rxMin;
		this.rxMax = rxMax;
		this.upMin = upMin;
		this.upMax = upMax;
		this.downMin = host.downMin;
		this.downMax = host.downMax;
		this.holeDistance = host.holeDistance;
		this.holeDepth = host.holeDepth;
		this.holeTurn = host.holeTurn;
		this.reach = rxMax + 12;
	}

	private CavernZones(String name, int salt, int cell, int top, int band, int bands, double chance, int rxMin, int rxMax,
		int upMin, int upMax, int downMin, int downMax, int holeDistance, int holeDepth, int holeTurn) {
		this.host = null;
		this.name = name;
		this.salt = salt;
		this.cell = cell;
		this.top = top;
		this.band = band;
		this.bands = bands;
		this.chance = chance;
		this.rxMin = rxMin;
		this.rxMax = rxMax;
		this.upMin = upMin;
		this.upMax = upMax;
		this.downMin = downMin;
		this.downMax = downMax;
		this.holeDistance = holeDistance;
		this.holeDepth = holeDepth;
		this.holeTurn = holeTurn;
		this.reach = rxMax + 12;
	}

	private static CavernZones register(CavernZones zones) {
		if (byName == null) {
			byName = new LinkedHashMap<>();
		}
		byName.put(zones.name, zones);
		return zones;
	}

	public static CavernZones byName(String name) {
		return byName.get(name);
	}

	public static Iterable<CavernZones> all() {
		return byName.values();
	}

	static void seedAll(java.util.function.Function<String, Long> seeds) {
		for (CavernZones zones : byName.values()) {
			zones.seed = seeds.apply(zones.name);
			zones.ready = true;
		}
	}

	/** Whether a zone of any kind touches the given block box. */
	public static boolean anyNear(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
		for (CavernZones zones : byName.values()) {
			if (!zones.near(minX, minY, minZ, maxX, maxY, maxZ).isEmpty()) {
				return true;
			}
		}
		return false;
	}

	/** Whether a point is in a zone of any kind, or within {@code pad} blocks of one. */
	public static boolean anyWithin(int x, int y, int z, int pad) {
		for (CavernZones zones : byName.values()) {
			for (Zone zone : zones.near(x - pad, y - pad, z - pad, x + pad, y + pad, z + pad)) {
				double dx = (x - zone.cx) / (double) (zone.rx + pad);
				double dz = (z - zone.cz) / (double) (zone.rz + pad);
				double dy = (y - zone.cy) / (double) ((y >= zone.cy ? zone.up : zone.down) + pad);
				if (dx * dx + dy * dy + dz * dz < 1.1 * 1.1) {
					return true;
				}
			}
		}
		return false;
	}

	/** Zones touching the given block box. */
	public List<Zone> near(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
		List<Zone> result = new ArrayList<>(0);
		if (!this.ready) {
			return result;
		}
		if (this.host != null) {
			int apart = this.host.rxMax + this.rxMax + 10;
			for (Zone other : this.host.near(minX - apart, minY - this.upMax, minZ - apart, maxX + apart, maxY + this.upMax, maxZ + apart)) {
				Zone zone = this.beside(other);
				if (zone != null && zone.intersects(minX, minY, minZ, maxX, maxY, maxZ)) {
					result.add(zone);
				}
			}
			return result;
		}
		if (maxY >= this.top - this.band * this.bands - this.reach && minY <= this.top + this.reach) {
			for (int cellX = Math.floorDiv(minX - this.reach, this.cell); cellX <= Math.floorDiv(maxX + this.reach, this.cell); cellX++) {
				for (int cellZ = Math.floorDiv(minZ - this.reach, this.cell); cellZ <= Math.floorDiv(maxZ + this.reach, this.cell); cellZ++) {
					for (int b = 0; b < this.bands; b++) {
						Zone zone = this.scattered(cellX, cellZ, b);
						if (zone != null && zone.intersects(minX, minY, minZ, maxX, maxY, maxZ)) {
							result.add(zone);
						}
					}
				}
			}
		}
		if (maxY >= HoleLayout.lowest(this.name) - this.downMax - 20 && minY <= HoleLayout.highest(this.name) + this.upMax + MAX_RAISE + 20) {
			for (ChunkPos hole : HoleRegistry.nearWithin(minX, minZ, maxX, maxZ, this.holeDistance + this.reach)) {
				Zone zone = this.forHole(hole);
				if (zone.intersects(minX, minY, minZ, maxX, maxY, maxZ)) {
					result.add(zone);
				}
			}
		}
		if (this == LOW_GRAVITY) {
			if (maxY >= Showcase.MIN_Y && minY <= Showcase.MAX_Y) {
				for (ChunkPos hole : HoleRegistry.nearWithin(minX, minZ, maxX, maxZ, Showcase.REACH)) {
					Zone zone = this.forShowcase(hole);
					if (zone != null && zone.intersects(minX, minY, minZ, maxX, maxY, maxZ)) {
						result.add(zone);
					}
				}
			}
		}
		return result;
	}

	private final java.util.concurrent.ConcurrentHashMap<Long, java.util.Optional<Zone>> showcaseZones = new java.util.concurrent.ConcurrentHashMap<>();

	/** The low-gravity space on show in a hole's showcase, in its open air, or null if there's no room (low gravity only). */
	public Zone forShowcase(ChunkPos hole) {
		return this.showcaseZones.computeIfAbsent(hole.pack() ^ this.seed, key -> {
			int[] at = Showcase.of(hole).spot(Showcase.LOW_GRAVITY, 40, 32, 0.42);
			return java.util.Optional.ofNullable(at == null ? null
				: new Zone(at[0], at[1], at[2], 52, 40, 32, 52, Hashing.hash(this.seed, hole.x(), 0x5C02, hole.z())));
		}).orElse(null);
	}

	/** The zone at a point (inside it), or null. */
	public Zone at(int x, int y, int z) {
		for (Zone zone : this.near(x, y, z, x, y, z)) {
			if (zone.inside(x, y, z)) {
				return zone;
			}
		}
		return null;
	}

	private Zone scattered(int cellX, int cellZ, int b) {
		long hash = Hashing.hash(this.seed, cellX, b + this.salt, cellZ);
		if (unit(hash, 0) >= this.chance) {
			return null;
		}
		int rx = this.rxMin + (int) (unit(hash, 1) * (this.rxMax - this.rxMin));
		int rz = this.rxMin + (int) (unit(hash, 2) * (this.rxMax - this.rxMin));
		int up = this.upMin + (int) (unit(hash, 3) * (this.upMax - this.upMin));
		int down = this.downMin + (int) (unit(hash, 4) * (this.downMax - this.downMin));
		int cx = cellX * this.cell + this.reach + (int) (unit(hash, 5) * Math.max(1, this.cell - 2 * this.reach));
		int cz = cellZ * this.cell + this.reach + (int) (unit(hash, 6) * Math.max(1, this.cell - 2 * this.reach));
		int cy = this.top - b * this.band - up - (int) (unit(hash, 7) * Math.max(0, this.band - up - down));
		// Never across another kind's scattered zones (each hollows its own).
		int x0 = cx - rx - 10;
		int x1 = cx + rx + 10;
		int z0 = cz - rz - 10;
		int z1 = cz + rz + 10;
		// Nor near a showcase's roof (it would break into it and give it away early).
		if (Showcase.overlaps(x0, cy - down - 4 - SHOWCASE_ROCK - 24, z0, x1, cy + up, z1)) {
			return null;
		}
		if (!ShardZones.scatteredNear(x0, cy - down, z0, x1, cy + up, z1).isEmpty()
			|| !LatticeZones.scatteredNear(x0, cy - down, z0, x1, cy + up, z1).isEmpty()) {
			return null;
		}
		for (CavernZones other : byName.values()) {
			if (other != this && other.host == null && other.salt < this.salt && other.scatteredOverlap(x0, cy - down, z0, x1, cy + up, z1)) {
				return null;
			}
		}
		return new Zone(cx, cy, cz, rx, up, down, rz, hash);
	}

	/** Blocks the two caverns' floors overlap by, where one opens into the other. */
	private static final double OPENING = 20.0;
	/** How far across its floor a cavern's wall meets it, as a share of its radius. */
	private static final double FLOOR_EDGE = 0.83;
	private final java.util.concurrent.ConcurrentHashMap<Zone, java.util.Optional<Zone>> besideZones = new java.util.concurrent.ConcurrentHashMap<>();
	private volatile int besideVersion = -1;

	/** This kind's cavern beside one of its host's, or null if something else is there. */
	public Zone beside(Zone other) {
		int version = HoleRegistry.version();
		if (version != this.besideVersion) {
			this.besideZones.clear();
			this.besideVersion = version;
		}
		return this.besideZones.computeIfAbsent(other, key -> java.util.Optional.ofNullable(this.placeBeside(key))).orElse(null);
	}

	private Zone placeBeside(Zone other) {
		long hash = Hashing.hash(this.seed, other.cx, other.cz, this.salt);
		int r = this.rxMin + (int) (unit(hash, 1) * (this.rxMax - this.rxMin));
		int up = this.upMin + (int) (unit(hash, 2) * (this.upMax - this.upMin));
		ChunkPos hole = this.holeOf(other);
		if (hole != null) {
			// Along the hole's side, not beyond it: the way in comes from the hole, and beyond is twice as far to copy.
			Direction side = this.host.holeSide(hole);
			return this.placeBeside(other, unit(hash, 3) < 0.5 ? side.getClockWise() : side.getCounterClockWise(), r, up, hash);
		}
		int first = (int) (unit(hash, 3) * 4.0);
		for (int i = 0; i < 4; i++) {
			Zone zone = this.placeBeside(other, HoleWallTunnel.SIDES[(first + i) % 4], r, up, hash);
			if (this.clear(zone, other)) {
				return zone;
			}
		}
		return null;
	}

	private Zone placeBeside(Zone other, Direction way, int r, int up, long hash) {
		int across = way.getAxis() == Direction.Axis.X ? other.rx : other.rz;
		int apart = (int) Math.round((across + r) * FLOOR_EDGE - OPENING);
		return new Zone(other.cx + way.getStepX() * apart, other.cy, other.cz + way.getStepZ() * apart, r, up, other.down, r, hash);
	}

	/** The hole a host's cavern belongs to, or null if it's a scattered one. */
	private ChunkPos holeOf(Zone other) {
		for (ChunkPos hole : HoleRegistry.nearWithin(other.cx, other.cz, other.cx, other.cz, this.host.holeDistance + 16)) {
			if (this.host.forHole(hole).equals(other)) {
				return hole;
			}
		}
		return null;
	}

	/** Whether a scattered zone has the place to itself, but for the one it's beside. */
	private boolean clear(Zone zone, Zone other) {
		int x0 = zone.cx - zone.rx - 10;
		int x1 = zone.cx + zone.rx + 10;
		int z0 = zone.cz - zone.rz - 10;
		int z1 = zone.cz + zone.rz + 10;
		if (Showcase.overlaps(x0, zone.minY() - SHOWCASE_ROCK - 24, z0, x1, zone.maxY(), z1)
			|| !ShardZones.scatteredNear(x0, zone.minY(), z0, x1, zone.maxY(), z1).isEmpty()
			|| !LatticeZones.scatteredNear(x0, zone.minY(), z0, x1, zone.maxY(), z1).isEmpty()) {
			return false;
		}
		for (CavernZones kind : byName.values()) {
			if (kind.host != null) {
				continue;
			}
			for (Zone found : kind.near(x0, zone.minY(), z0, x1, zone.maxY(), z1)) {
				if (!found.equals(other)) {
					return false;
				}
			}
		}
		return true;
	}

	private boolean scatteredOverlap(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
		if (maxY < this.top - this.band * this.bands - this.reach || minY > this.top + this.reach) {
			return false;
		}
		for (int cellX = Math.floorDiv(minX - this.reach, this.cell); cellX <= Math.floorDiv(maxX + this.reach, this.cell); cellX++) {
			for (int cellZ = Math.floorDiv(minZ - this.reach, this.cell); cellZ <= Math.floorDiv(maxZ + this.reach, this.cell); cellZ++) {
				for (int b = 0; b < this.bands; b++) {
					Zone zone = this.scattered(cellX, cellZ, b);
					if (zone != null && zone.intersects(minX, minY, minZ, maxX, maxY, maxZ)) {
						return true;
					}
				}
			}
		}
		return false;
	}

	/** The depth of a hole's zone of this kind ({@link HoleLayout}), before any raise to clear a showcase. */
	public int depth(ChunkPos hole) {
		return this.host != null ? this.host.depth(hole) : HoleLayout.depth(hole, this.name, this.holeDepth);
	}

	/** The side of the hole its zone (and passage) is on. */
	public Direction holeSide(ChunkPos hole) {
		Direction side = ShardZones.holeSide(hole);
		for (int i = 0; i < this.holeTurn; i++) {
			side = side.getClockWise();
		}
		return side;
	}

	/** How far a hole's zone may be raised to keep it above a showcase's roof. */
	private static final int MAX_RAISE = 200;
	/** Rock kept between a cavern and a showcase's roof (on top of the roof's own roughness allowance). */
	private static final int SHOWCASE_ROCK = 10;
	private final java.util.concurrent.ConcurrentHashMap<Long, Zone> holeZones = new java.util.concurrent.ConcurrentHashMap<>();
	private volatile int holeZonesVersion = -1;

	/**
	 * The zone placed for a hole: {@code holeDistance} out to its side, at {@code holeDepth}, raised if that would
	 * come near the roof of a showcase (it mustn't break into it and give it away early). Only this hole's showcase and
	 * those of holes older than it count: the cavern may be generated already when another hole is registered, and its
	 * passage and biome must still find it where it is.
	 */
	public Zone forHole(ChunkPos hole) {
		if (this.host != null) {
			return this.beside(this.host.forHole(hole));
		}
		int version = HoleRegistry.version();
		if (version != this.holeZonesVersion) {
			this.holeZones.clear();
			this.holeZonesVersion = version;
		}
		return this.holeZones.computeIfAbsent(hole.pack() ^ this.seed, key -> this.clearOfShowcases(hole, this.placeForHole(hole)));
	}

	private Zone clearOfShowcases(ChunkPos hole, Zone zone) {
		int minX = zone.cx - zone.rx - 8;
		int maxX = zone.cx + zone.rx + 8;
		int minZ = zone.cz - zone.rz - 8;
		int maxZ = zone.cz + zone.rz + 8;
		int roof = Integer.MIN_VALUE;
		for (ChunkPos other : HoleRegistry.all()) {
			Showcase showcase = Showcase.of(other);
			if (!showcase.mayReach(minX, minZ, maxX, maxZ)) {
				continue;
			}
			for (int x = minX; x <= maxX; x += 6) {
				for (int z = minZ; z <= maxZ; z += 6) {
					int[] span = showcase.openSpan(x, z);
					if (span != null) {
						roof = Math.max(roof, span[0]);
					}
				}
			}
			if (other.equals(hole)) {
				break;
			}
		}
		int bottom = zone.minY() - SHOWCASE_ROCK;
		if (roof == Integer.MIN_VALUE || bottom > roof) {
			return zone;
		}
		int raise = Math.min(MAX_RAISE, roof - bottom + 1);
		return new Zone(zone.cx, zone.cy + raise, zone.cz, zone.rx, zone.up, zone.down, zone.rz, zone.hash);
	}

	private Zone placeForHole(ChunkPos hole) {
		long hash = Hashing.hash(this.seed, hole.x(), this.salt + 0x71, hole.z());
		Direction side = this.holeSide(hole);
		int r = this.rxMin + (int) (unit(hash, 1) * Math.min(20, this.rxMax - this.rxMin));
		int up = this.upMin + (int) (unit(hash, 2) * (this.upMax - this.upMin));
		int down = this.downMin + (int) (unit(hash, 3) * (this.downMax - this.downMin));
		return new Zone(hole.getMiddleBlockX() + side.getStepX() * this.holeDistance, this.depth(hole),
			hole.getMiddleBlockZ() + side.getStepZ() * this.holeDistance, r, up, down, r, hash);
	}

	static double unit(long hash, int index) {
		return Hashing.unit(Hashing.hash(hash, index, 0x9E37, 0));
	}
}
