package dev.deepworld.worldgen;

import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.NoiseBiomeResolver;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.synth.PerlinNoise;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Large side caverns below Y -64, shared by the shadow dimension's density function
 * ({@link CavernDensityFunction}) and its aquifer ({@code AquiferMixin}), so the shape of a
 * cavern and the lake inside it always agree.
 *
 * <p>The deep world is cut into cells of {@link #CELL_XZ} x {@link #CELL_Y} blocks. Each cell
 * may hold one cavern: a noisy ellipsoid with a flatter floor. Radii are capped so caverns in
 * neighbouring cells never overlap. Some caverns are flooded to a fixed level with lava or
 * water, chosen from the deep biome at the cavern; flooded ones get a solid shell below the
 * lake level, so the lake can't leak into caves that pass close by.
 */
public final class CavernField {
	public static final int CELL_XZ = 192;
	public static final int CELL_Y = 128;
	private static final int MARGIN_XZ = 48;
	private static final int MARGIN_Y = 32;
	/** Thickness of the solid shell around a flooded basin, in blocks. */
	private static final double SHELL_BLOCKS = 5.0;
	/** Most the wall noise can move a cavern's surface, as a fraction of its radius. */
	private static final double NOISE_MAX = 0.25;
	/** Around a flooded cavern, out to this normalised distance, aquifers stay dry. */
	public static final double DRY_ZONE = 2.0;
	private static final int TOP_Y = -120;
	private static final int BOTTOM_Y = -1990;

	public record Cavern(
		int cx, int cy, int cz, double rx, double ryUp, double ryDown, double rz,
		BlockState fluid, int lakeLevel, double shell,
		int minX, int maxX, int minY, int maxY, int minZ, int maxZ,
		/** For a cave village: the cave it's in, dug by the village itself (nothing is carved here). Null for an ordinary cavern. */
		CaveGallery gallery
	) {
		public Cavern(int cx, int cy, int cz, double rx, double ryUp, double ryDown, double rz, BlockState fluid, int lakeLevel, double shell,
			int minX, int maxX, int minY, int maxY, int minZ, int maxZ) {
			this(cx, cy, cz, rx, ryUp, ryDown, rz, fluid, lakeLevel, shell, minX, maxX, minY, maxY, minZ, maxZ, null);
		}

		public boolean flooded() {
			return this.fluid != null;
		}
	}

	private static volatile CavernField current;
	/** Biome lookup for the shadow dimension, set when it loads. */
	private static volatile NoiseBiomeResolver biomes;

	private final long seed;
	private final PerlinNoise noise;
	private final ConcurrentHashMap<Long, Optional<Cavern>> cells = new ConcurrentHashMap<>();

	private CavernField(long seed) {
		this.seed = seed;
		this.noise = new PerlinNoise(RandomSource.create(seed ^ 0x5DEECE66DL));
	}

	/** Called when the density function is compiled for a dimension (with a world-seeded random). */
	public static CavernField create(RandomSource random) {
		CavernField field = new CavernField(random.nextLong());
		current = field;
		return field;
	}

	public static CavernField current() {
		return current;
	}

	public static void setBiomeLookup(NoiseBiomeResolver resolver) {
		biomes = resolver;
		CavernField field = current;
		if (field != null) {
			field.cells.clear();
		}
	}

	/** Cavern density: negative inside a cavern, positive elsewhere; combined with min(). */
	public float shape(Cavern cavern, int x, int y, int z) {
		double s = this.distance(cavern, x, y, z);
		return (float) ((s - 1.0) * 0.8);
	}

	/** Normalised distance from the cavern centre: below 1 is inside. */
	public double distance(Cavern cavern, int x, int y, int z) {
		if (cavern.gallery != null) {
			return 10.0;
		}
		double dx = (x - cavern.cx) / cavern.rx;
		double dz = (z - cavern.cz) / cavern.rz;
		double dy = y >= cavern.cy ? (y - cavern.cy) / cavern.ryUp : (y - cavern.cy) / cavern.ryDown;
		double s = Math.sqrt(dx * dx + dy * dy + dz * dz);
		double wobble = Math.clamp(this.noise.get(x / 20.0, y / 14.0, z / 20.0) * 0.6, -NOISE_MAX, NOISE_MAX);
		return s + wobble;
	}

	/** True where a flooded cavern's shell must be solid (around the basin, below the lake). */
	public boolean inShell(Cavern cavern, int x, int y, int z, double distance) {
		return cavern.flooded() && y <= cavern.lakeLevel && distance >= 1.0 && distance < 1.0 + cavern.shell;
	}

	/** True near a flooded cavern, where aquifer pockets would end up touching its lake. */
	public boolean inDryZone(Cavern cavern, int x, int y, int z) {
		if (!cavern.flooded()) {
			return false;
		}
		// Plain ellipsoid distance is enough here; the zone is generous.
		double dx = (x - cavern.cx) / cavern.rx;
		double dz = (z - cavern.cz) / cavern.rz;
		double dy = (y - cavern.cy) / (y >= cavern.cy ? cavern.ryUp : cavern.ryDown);
		return dx * dx + dy * dy + dz * dz < DRY_ZONE * DRY_ZONE;
	}

	/** Lake fluid at an open position, or null. */
	public BlockState lakeFluid(Cavern cavern, int x, int y, int z) {
		if (!cavern.flooded() || y > cavern.lakeLevel) {
			return null;
		}
		return this.distance(cavern, x, y, z) < 1.0 + cavern.shell ? cavern.fluid : null;
	}

	/** Caverns whose bounding box intersects the given block box. */
	public List<Cavern> cavernsIn(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
		return this.cavernsIn(minX, minY, minZ, maxX, maxY, maxZ, true);
	}

	/** As above, but with {@code clearSites} false also the villages that would be left out on a Last Village's site ({@link #onLastVillage}). */
	List<Cavern> cavernsIn(int minX, int minY, int minZ, int maxX, int maxY, int maxZ, boolean clearSites) {
		List<Cavern> result = new ArrayList<>(2);
		if (maxY < BOTTOM_Y - CELL_Y || minY > TOP_Y + CELL_Y) {
			return result;
		}
		int cellMinX = Math.floorDiv(minX, CELL_XZ) - 1;
		int cellMaxX = Math.floorDiv(maxX, CELL_XZ) + 1;
		int cellMinY = Math.floorDiv(minY, CELL_Y) - 1;
		int cellMaxY = Math.floorDiv(maxY, CELL_Y) + 1;
		int cellMinZ = Math.floorDiv(minZ, CELL_XZ) - 1;
		int cellMaxZ = Math.floorDiv(maxZ, CELL_XZ) + 1;
		for (int cx = cellMinX; cx <= cellMaxX; cx++) {
			for (int cy = cellMinY; cy <= cellMaxY; cy++) {
				for (int cz = cellMinZ; cz <= cellMaxZ; cz++) {
					Cavern cavern = this.cell(cx, cy, cz);
					if (cavern != null
						&& cavern.maxX >= minX && cavern.minX <= maxX
						&& cavern.maxY >= minY && cavern.minY <= maxY
						&& cavern.maxZ >= minZ && cavern.minZ <= maxZ
						&& !(clearSites ? this.excluded(cavern, cellKey(cx, cy, cz)) : nearHole(cavern))) {
						result.add(cavern);
					}
				}
			}
		}
		return result;
	}

	/** Exclusions by cell: (hole registry version << 1) | excluded. */
	private final ConcurrentHashMap<Long, Long> exclusions = new ConcurrentHashMap<>();

	private boolean excluded(Cavern cavern, long key) {
		long version = HoleRegistry.version();
		Long cached = this.exclusions.get(key);
		if (cached != null && (cached >> 1) == version) {
			return (cached & 1L) != 0L;
		}
		boolean excluded = nearHole(cavern) || onLastVillage(cavern);
		this.exclusions.put(key, (version << 1) | (excluded ? 1L : 0L));
		return excluded;
	}

	private static long cellKey(int cellX, int cellY, int cellZ) {
		return ((long) cellX & 0x1FFFFFL) | (((long) cellY & 0x3FFL) << 21) | (((long) cellZ & 0x1FFFFFL) << 31);
	}

	/** Rock kept between an ordinary cavern (its lake's shell included) and a special one. */
	private static final int SPECIAL_ROCK = 16;

	/**
	 * Caverns never touch a hole's guard zone, a showcase, a shard field, a lattice or a special cavern (which would cut their
	 * lakes open). Checked at query time, so new holes apply. Mirror caves may hold them: they mirror whatever is there.
	 */
	private static boolean nearHole(Cavern cavern) {
		// near() pads by HoleRegistry.FADE: the cavern stays out of the whole fade zone.
		return !HoleRegistry.near(cavern.minX, cavern.minZ, cavern.maxX, cavern.maxZ).isEmpty()
			|| Showcase.overlaps(cavern.minX, cavern.minY, cavern.minZ, cavern.maxX, cavern.maxY, cavern.maxZ)
			|| Showcase.overlapsTunnel(cavern.minX, cavern.minY, cavern.minZ, cavern.maxX, cavern.maxY, cavern.maxZ)
			|| CavernZones.anyNear(cavern.minX - SPECIAL_ROCK, cavern.minY - SPECIAL_ROCK, cavern.minZ - SPECIAL_ROCK,
				cavern.maxX + SPECIAL_ROCK, cavern.maxY + SPECIAL_ROCK, cavern.maxZ + SPECIAL_ROCK)
			|| !LatticeZones.near(cavern.minX - SPECIAL_ROCK, cavern.minY - SPECIAL_ROCK, cavern.minZ - SPECIAL_ROCK,
				cavern.maxX + SPECIAL_ROCK, cavern.maxY + SPECIAL_ROCK, cavern.maxZ + SPECIAL_ROCK).isEmpty()
			|| !ShardZones.near(cavern.minX - ShardGuardDensityFunction.MARGIN, cavern.minY - ShardGuardDensityFunction.MARGIN,
				cavern.minZ - ShardGuardDensityFunction.MARGIN, cavern.maxX + ShardGuardDensityFunction.MARGIN, cavern.maxY + ShardGuardDensityFunction.MARGIN,
				cavern.maxZ + ShardGuardDensityFunction.MARGIN).isEmpty();
	}

	/**
	 * True for a cave village or sculk city that would reach into the rock round a hole's Last Village, which fills in
	 * everything near its own caves (and whoever lives there). Every hole's site counts: which hole gets it isn't known yet.
	 */
	private static boolean onLastVillage(Cavern cavern) {
		if (!CaveVillageStructure.hasVillage(cavern)) {
			return false;
		}
		for (net.minecraft.world.level.ChunkPos hole : HoleRegistry.all()) {
			Cavern town = LastVillage.cavern(hole);
			if (cavern.maxX >= town.minX && cavern.minX <= town.maxX && cavern.maxZ >= town.minZ && cavern.minZ <= town.maxZ
				&& cavern.maxY >= town.minY && cavern.minY <= town.maxY + SPECIAL_ROCK) {
				return true;
			}
		}
		return false;
	}

	private Cavern cell(int cellX, int cellY, int cellZ) {
		long key = cellKey(cellX, cellY, cellZ);
		return this.cells.computeIfAbsent(key, k -> Optional.ofNullable(this.generate(cellX, cellY, cellZ))).orElse(null);
	}

	/** Share of cells centred in the deep dark that hold a sculk city cavern instead of an ordinary one. */
	private static final double CITY_CHANCE = 0.2;
	/** Caverns at least this wide (x radius) are sculk city caverns; ordinary ones stay under 46. */
	public static final double CITY_RADIUS = 60.0;

	/** True in or near a sculk city cavern, where aquifers stay dry (no fluid pockets in the city). */
	public static boolean inCity(int x, int y, int z) {
		CavernField field = current;
		if (field == null) {
			return false;
		}
		for (Cavern cavern : field.cavernsIn(x, y, z, x, y, z)) {
			if (!isCity(cavern)) {
				continue;
			}
			double dx = (x - cavern.cx) / cavern.rx;
			double dz = (z - cavern.cz) / cavern.rz;
			double dy = (y - cavern.cy) / (y >= cavern.cy ? cavern.ryUp : cavern.ryDown);
			if (dx * dx + dy * dy + dz * dz < 1.5 * 1.5) {
				return true;
			}
		}
		return false;
	}

	/** Caverns at least this wide are towns (the Last Village); placed only by the anchor system. */
	public static final double TOWN_RADIUS = 85.0;

	/** A cavern big enough for a sculk city (a ruined, sculk-covered cave village). */
	public static boolean isCity(Cavern cavern) {
		return cavern.rx() >= CITY_RADIUS && cavern.rx() < TOWN_RADIUS;
	}

	/** A town cavern: a large, lived-in cave village (the Last Village). */
	public static boolean isTown(Cavern cavern) {
		return cavern.rx() >= TOWN_RADIUS;
	}

	private Cavern generate(int cellX, int cellY, int cellZ) {
		int centreY = cellY * CELL_Y + MARGIN_Y;
		RandomSource random = RandomSource.create(mix(this.seed, cellX, cellY, cellZ));
		Cavern city = this.city(cellX, cellY, cellZ);
		if (city != null) {
			return city;
		}
		// Note: with the noise and shell, a cavern's bounds can reach past its cell; neighbours
		// may touch. Shells are applied after all carving, so a lake stays sealed anyway.
		int cy = centreY + random.nextInt(CELL_Y - 2 * MARGIN_Y);
		if (cy > TOP_Y || cy < BOTTOM_Y) {
			return null;
		}
		double depth = DeepFluids.depthProgress(cy);
		if (random.nextDouble() > 0.35 + 0.4 * depth) {
			return null;
		}
		int cx = cellX * CELL_XZ + MARGIN_XZ + random.nextInt(CELL_XZ - 2 * MARGIN_XZ);
		int cz = cellZ * CELL_XZ + MARGIN_XZ + random.nextInt(CELL_XZ - 2 * MARGIN_XZ);
		// Max 46 sideways and 24 + 16 vertically, so neighbouring cells' caverns can't touch.
		double rx = 22 + random.nextDouble() * 14 + depth * 10;
		double rz = 22 + random.nextDouble() * 14 + depth * 10;
		double ryUp = 12 + random.nextDouble() * 8 + depth * 4;
		double ryDown = 8 + random.nextDouble() * 5 + depth * 3;

		BlockState fluid = this.chooseFluid(random, cx, cy, cz);
		if (fluid != null && fluid.is(Blocks.LAVA) && burnsAround(cx, cy, cz, (int) Math.max(rx, rz) + 8, (int) ryDown + 8)) {
			fluid = null;
		}
		// Some dry ones hold a village instead, in a cave of its own shape; more of them deeper down.
		if (fluid == null && random.nextDouble() < 0.25 + 0.25 * depth && villageBiome(cx, cy - 5, cz)) {
			return new CaveGallery(cx, cy, cz, net.minecraft.core.Direction.from2DDataValue(random.nextInt(4)), random.nextLong()).cavern();
		}
		double lakeDepth = fluid != null && fluid.is(Blocks.LAVA) && random.nextInt(3) == 0 ? 0.1 : 0.4;
		int lakeLevel = (int) Math.floor(cy - ryDown * lakeDepth);
		double shell = SHELL_BLOCKS / Math.min(Math.min(rx, rz), ryDown);
		// Bounds must hold everything: the cavern, its shell, and the noise on both.
		double reach = 1.0 + shell + NOISE_MAX + 0.05;
		return new Cavern(
			cx, cy, cz, rx, ryUp, ryDown, rz, fluid, lakeLevel, shell,
			(int) Math.floor(cx - rx * reach), (int) Math.ceil(cx + rx * reach),
			(int) Math.floor(cy - ryDown * reach), (int) Math.ceil(cy + ryUp * reach),
			(int) Math.floor(cz - rz * reach), (int) Math.ceil(cz + rz * reach)
		);
	}

	/**
	 * A sculk city cavern: in cells whose middle is in the deep dark, sometimes. Centred in the
	 * cell and sized so that, with its wall noise, it stays inside the cell. Always dry.
	 */
	private Cavern city(int cellX, int cellY, int cellZ) {
		int midX = cellX * CELL_XZ + CELL_XZ / 2;
		int midY = cellY * CELL_Y + CELL_Y / 2;
		int midZ = cellZ * CELL_XZ + CELL_XZ / 2;
		if (midY > TOP_Y - 40 || midY < BOTTOM_Y + 40 || !"deep_dark".equals(this.biomeAt(midX, midY, midZ))) {
			return null;
		}
		RandomSource random = RandomSource.create(mix(this.seed ^ 0xC17C17C17L, cellX, cellY, cellZ));
		if (random.nextDouble() >= CITY_CHANCE) {
			return null;
		}
		int cx = midX + random.nextInt(9) - 4;
		int cy = midY + random.nextInt(9) - 4;
		int cz = midZ + random.nextInt(9) - 4;
		double rx = 64 + random.nextDouble() * 8;
		double rz = 64 + random.nextDouble() * 8;
		double ryUp = 30 + random.nextDouble() * 6;
		double ryDown = 12 + random.nextDouble() * 2;
		double reach = 1.0 + NOISE_MAX + 0.05;
		return new Cavern(
			cx, cy, cz, rx, ryUp, ryDown, rz, null, Integer.MIN_VALUE, 0.0,
			(int) Math.floor(cx - rx * reach), (int) Math.ceil(cx + rx * reach),
			(int) Math.floor(cy - ryDown * reach), (int) Math.ceil(cy + ryUp * reach),
			(int) Math.floor(cz - rz * reach), (int) Math.ceil(cz + rz * reach)
		);
	}

	private static final net.minecraft.tags.TagKey<Biome> VILLAGE_BIOMES =
		net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.BIOME, dev.deepworld.DeepWorld.id("has_cave_village"));

	/** Whether the cave village structure may start there; elsewhere the cavern stays an ordinary one. */
	private static boolean villageBiome(int x, int y, int z) {
		NoiseBiomeResolver resolver = biomes;
		return resolver == null || resolver.getNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock(y), QuartPos.fromBlock(z)).is(VILLAGE_BIOMES);
	}

	private String biomeAt(int x, int y, int z) {
		NoiseBiomeResolver resolver = biomes;
		if (resolver == null) {
			return "deep_caves";
		}
		Holder<Biome> holder = resolver.getNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock(y), QuartPos.fromBlock(z));
		return holder.unwrapKey().map(key -> key.identifier().getPath()).orElse("deep_caves");
	}

	/** Deep biomes full of things that burn (roots, vines, moss, azaleas): no lava in or right beside them. */
	private static final java.util.Set<String> BURNS = java.util.Set.of("root_seam", "overgrowth", "lush_caves", "scale_fields");

	/** The same, looking all over a disc {@code across} wide, a level at a time (biomes come in patches smaller than a cavern). */
	private static boolean burnsAround(int x, int y, int z, int across, int up) {
		for (int ring = 0; ring <= 3; ring++) {
			for (int turn = 0; turn < Math.max(1, ring * 5); turn++) {
				double angle = Math.PI * 2.0 * turn / (ring * 5);
				if (burnsNear(x + (int) (Math.cos(angle) * across * ring / 3), y, z + (int) (Math.sin(angle) * across * ring / 3), 8, up)) {
					return true;
				}
			}
		}
		return false;
	}

	/** Whether a biome that burns is at this point, or {@code across} to a side or {@code up} above or below it. */
	public static boolean burnsNear(int x, int y, int z, int across, int up) {
		NoiseBiomeResolver resolver = biomes;
		if (resolver == null) {
			return false;
		}
		int[][] points = {{0, 0, 0}, {across, 0, 0}, {-across, 0, 0}, {0, 0, across}, {0, 0, -across}, {0, up, 0}, {0, -up, 0},
			{across, 0, across}, {across, 0, -across}, {-across, 0, across}, {-across, 0, -across}, {0, up / 2, 0}, {0, -up / 2, 0}};
		for (int[] at : points) {
			Holder<Biome> holder = resolver.getNoiseBiome(QuartPos.fromBlock(x + at[0]), QuartPos.fromBlock(y + at[1]), QuartPos.fromBlock(z + at[2]));
			if (holder.unwrapKey().map(key -> BURNS.contains(key.identifier().getPath())).orElse(false)) {
				return true;
			}
		}
		return false;
	}

	/** Flooding by biome at the cavern; deeper is a little more likely to be lava. */
	private BlockState chooseFluid(RandomSource random, int x, int y, int z) {
		String biome = "deep_caves";
		NoiseBiomeResolver resolver = biomes;
		if (resolver != null) {
			Holder<Biome> holder = resolver.getNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock(y), QuartPos.fromBlock(z));
			biome = holder.unwrapKey().map(key -> key.identifier().getPath()).orElse(biome);
		}
		double lava;
		double water;
		switch (biome) {
			case "nether_seep" -> { lava = 0.75; water = 0.0; }
			case "scorched_band" -> { lava = 0.5; water = 0.0; }
			case "rust_caves" -> { lava = 0.05; water = 0.5; }
			case "fossil_beds" -> { lava = 0.1; water = 0.1; }
			case "quiet_strata" -> { lava = 0.0; water = 0.2; }
			case "glass_strata" -> { lava = 0.0; water = 0.1; }
			default -> { lava = 0.15 + 0.15 * DeepFluids.depthProgress(y); water = 0.15; }
		}
		double roll = random.nextDouble();
		if (roll < lava) {
			return Blocks.LAVA.defaultBlockState();
		}
		if (roll < lava + water) {
			return Blocks.WATER.defaultBlockState();
		}
		return null;
	}

	private static long mix(long seed, int x, int y, int z) {
		return Hashing.hash(seed, x, y, z);
	}
}
