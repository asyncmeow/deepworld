package dev.deepworld.worldgen;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterList;
import net.minecraft.world.level.biome.NoiseBiomeResolver;

import java.util.List;
import java.util.stream.Stream;

/**
 * Vanilla multi-noise above the deep threshold, depth-banded deep biomes below.
 * This avoids trying to express deep biome depth through multi-noise's ±2
 * parameter range, which vanilla already uses at the bottom of the world.
 */
public final class DeepBiomeSource extends BiomeSource {
	public static final MapCodec<DeepBiomeSource> CODEC = RecordCodecBuilder.mapCodec(
		i -> i.group(
			MultiNoiseBiomeSourceParameterList.CODEC.fieldOf("vanilla").forGetter(DeepBiomeSource::vanillaPreset),
			DeepBiomeEntry.CODEC.listOf().fieldOf("deep_biomes").forGetter(DeepBiomeSource::deepBiomes),
			Codec.INT.optionalFieldOf("deep_top", -64).forGetter(DeepBiomeSource::deepTop),
			TopBand.CODEC.optionalFieldOf("top_band").forGetter(DeepBiomeSource::topBand),
			HolePocket.CODEC.listOf().optionalFieldOf("hole_pockets", List.of()).forGetter(DeepBiomeSource::holePockets),
			Biome.CODEC.optionalFieldOf("mirror_biome").forGetter(DeepBiomeSource::mirrorBiome),
			Biome.CODEC.optionalFieldOf("shard_field_biome").forGetter(DeepBiomeSource::shardFieldBiome),
			Biome.CODEC.listOf().optionalFieldOf("shard_biomes", List.of()).forGetter(DeepBiomeSource::shardBiomes),
			Biome.CODEC.optionalFieldOf("lattice_biome").forGetter(DeepBiomeSource::latticeBiome),
			CavernBiome.CODEC.listOf().optionalFieldOf("cavern_biomes", List.of()).forGetter(DeepBiomeSource::cavernBiomes),
			Biome.CODEC.listOf().optionalFieldOf("showcase_biomes", List.of()).forGetter(DeepBiomeSource::showcaseBiomes)
		).apply(i, DeepBiomeSource::new)
	);

	/**
	 * A biome guaranteed at every hole: a flattened ellipsoid ({@code radius} across, {@code height}
	 * up and down) centred on the hole's column, at a depth between {@code min_y} and {@code max_y}
	 * picked per hole. The hole is dug straight through it, so nobody misses the biome. Holes come
	 * from {@link HoleRegistry}, so this only applies to chunks generated after the hole is known.
	 */
	public record HolePocket(Holder<Biome> biome, int minY, int maxY, int radius, int height, String layout) {
		public static final Codec<HolePocket> CODEC = RecordCodecBuilder.create(
			i -> i.group(
				Biome.CODEC.fieldOf("biome").forGetter(HolePocket::biome),
				Codec.INT.fieldOf("min_y").forGetter(HolePocket::minY),
				Codec.INT.fieldOf("max_y").forGetter(HolePocket::maxY),
				Codec.INT.optionalFieldOf("radius", 48).forGetter(HolePocket::radius),
				Codec.INT.optionalFieldOf("height", 24).forGetter(HolePocket::height),
				Codec.STRING.optionalFieldOf("layout", "").forGetter(HolePocket::layout)
			).apply(i, HolePocket::new)
		);

		/** Its key in the {@link HoleLayout}: the biome's name, unless it says otherwise (a biome's second pocket). */
		public String key() {
			return !this.layout.isEmpty() ? this.layout : this.biome.unwrapKey().map(key -> key.identifier().getPath()).orElse("");
		}
	}

	/**
	 * A biome that fills the top of the deep range, from the top down to {@code bottom}
	 * (moved up or down by up to {@code warp} blocks by climate noise), whatever the regions say.
	 */
	/** A {@link CavernZones} kind (by name) and the biome of its caverns. */
	public record CavernBiome(String zones, Holder<Biome> biome) {
		public static final Codec<CavernBiome> CODEC = RecordCodecBuilder.create(
			i -> i.group(
				Codec.STRING.fieldOf("zones").forGetter(CavernBiome::zones),
				Biome.CODEC.fieldOf("biome").forGetter(CavernBiome::biome)
			).apply(i, CavernBiome::new)
		);
	}

	public record TopBand(Holder<Biome> biome, int bottom, int warp) {
		public static final Codec<TopBand> CODEC = RecordCodecBuilder.create(
			i -> i.group(
				Biome.CODEC.fieldOf("biome").forGetter(TopBand::biome),
				Codec.INT.fieldOf("bottom").forGetter(TopBand::bottom),
				Codec.INT.optionalFieldOf("warp", 0).forGetter(TopBand::warp)
			).apply(i, TopBand::new)
		);
	}

	private final Holder<MultiNoiseBiomeSourceParameterList> vanillaPreset;
	private final MultiNoiseBiomeSource vanilla;
	private final List<DeepBiomeEntry> deepBiomes;
	private final int deepTop;
	private final java.util.Optional<TopBand> topBand;
	private final List<HolePocket> holePockets;
	/** The biome of shard field zones ({@link ShardZones}) and of each kind of shard in them (in {@link ShardZones.Kind} order). */
	private final java.util.Optional<Holder<Biome>> shardFieldBiome;
	private final List<Holder<Biome>> shardBiomes;
	/** The biome of the lattice ({@link LatticeZones}). */
	private final java.util.Optional<Holder<Biome>> latticeBiome;
	/** Caverns placed by {@link CavernZones}, and their zones in the same order. */
	private final List<CavernBiome> cavernBiomes;
	private final List<CavernZones> cavernZones;
	/** The biome of mirror zones ({@link MirrorZones}). */
	private final java.util.Optional<Holder<Biome>> mirrorBiome;
	private final int pocketReach;
	private final int pocketMinY;
	private final int pocketMaxY;

	public DeepBiomeSource(Holder<MultiNoiseBiomeSourceParameterList> vanillaPreset, List<DeepBiomeEntry> deepBiomes) {
		this(vanillaPreset, deepBiomes, -64, java.util.Optional.empty(), List.of(), java.util.Optional.empty(), java.util.Optional.empty(), List.of(), java.util.Optional.empty(), List.of(), List.of());
	}

	public DeepBiomeSource(Holder<MultiNoiseBiomeSourceParameterList> vanillaPreset, List<DeepBiomeEntry> deepBiomes, int deepTop,
		java.util.Optional<TopBand> topBand, List<HolePocket> holePockets, java.util.Optional<Holder<Biome>> mirrorBiome,
		java.util.Optional<Holder<Biome>> shardFieldBiome, List<Holder<Biome>> shardBiomes, java.util.Optional<Holder<Biome>> latticeBiome,
		List<CavernBiome> cavernBiomes, List<Holder<Biome>> showcaseBiomes) {
		this.showcaseBiomes = List.copyOf(showcaseBiomes);
		this.cavernBiomes = List.copyOf(cavernBiomes);
		this.cavernZones = cavernBiomes.stream().map(c -> {
			CavernZones zones = CavernZones.byName(c.zones());
			if (zones == null) {
				throw new IllegalArgumentException("Unknown cavern zones " + c.zones());
			}
			return zones;
		}).toList();
		this.latticeBiome = latticeBiome;
		this.mirrorBiome = mirrorBiome;
		this.shardFieldBiome = shardFieldBiome;
		this.shardBiomes = List.copyOf(shardBiomes);
		this.holePockets = List.copyOf(holePockets);
		this.pocketReach = holePockets.stream().mapToInt(HolePocket::radius).max().orElse(0) + 16;
		// Depths a pocket can reach (with the 25% wobble), so most biome lookups skip the hole search.
		this.pocketMinY = holePockets.stream().mapToInt(p -> p.minY() - (int) Math.ceil(p.height() * 1.25)).min().orElse(0);
		this.pocketMaxY = holePockets.stream().mapToInt(p -> p.maxY() + (int) Math.ceil(p.height() * 1.25)).max().orElse(0);
		this.vanillaPreset = vanillaPreset;
		this.vanilla = MultiNoiseBiomeSource.createFromPreset(vanillaPreset);
		this.deepBiomes = List.copyOf(deepBiomes);
		this.deepTop = deepTop;
		this.topBand = topBand;
	}

	public java.util.Optional<Holder<Biome>> mirrorBiome() {
		return this.mirrorBiome;
	}

	public java.util.Optional<Holder<Biome>> shardFieldBiome() {
		return this.shardFieldBiome;
	}

	public List<Holder<Biome>> shardBiomes() {
		return this.shardBiomes;
	}

	public java.util.Optional<Holder<Biome>> latticeBiome() {
		return this.latticeBiome;
	}

	/** Biomes given districts of every showcase ({@link Showcase#districtAt}), so each hole has them nearby. */
	private final List<Holder<Biome>> showcaseBiomes;

	public List<Holder<Biome>> showcaseBiomes() {
		return this.showcaseBiomes;
	}

	public List<CavernBiome> cavernBiomes() {
		return this.cavernBiomes;
	}

	public List<HolePocket> holePockets() {
		return this.holePockets;
	}

	public java.util.Optional<TopBand> topBand() {
		return this.topBand;
	}

	public Holder<MultiNoiseBiomeSourceParameterList> vanillaPreset() {
		return this.vanillaPreset;
	}

	public List<DeepBiomeEntry> deepBiomes() {
		return this.deepBiomes;
	}

	public int deepTop() {
		return this.deepTop;
	}

	@Override
	protected Stream<Holder<Biome>> collectPossibleBiomes() {
		return Stream.<Stream<Holder<Biome>>>of(
			this.vanilla.possibleBiomes().stream(),
			this.deepBiomes.stream().map(DeepBiomeEntry::biome),
			this.topBand.stream().map(TopBand::biome),
			this.holePockets.stream().map(HolePocket::biome),
			this.mirrorBiome.stream(),
			this.shardFieldBiome.stream(),
			this.shardBiomes.stream(),
			this.latticeBiome.stream(),
			this.cavernBiomes.stream().map(CavernBiome::biome)
		).flatMap(stream -> stream);
	}

	/** Region size. Regions are jittered cells, so actual pockets vary around these sizes. */
	private static final int CELL_XZ = 112;
	private static final int CELL_Y = 56;
	/** How far the cell lookup is warped by climate noise, so region borders aren't straight. */
	private static final double WARP_XZ = 40.0;
	private static final double WARP_Y = 16.0;

	@Override
	public NoiseBiomeResolver createResolver(Climate.Sampler sampler) {
		NoiseBiomeResolver vanillaResolver = this.vanilla.createResolver(sampler);
		// The resolver gets no seed, but the seeded climate noise differs per world.
		long seed = mix(
			Float.floatToIntBits(sampler.temperature().sampleValue(0, 0, 0)),
			Float.floatToIntBits(sampler.humidity().sampleValue(0, 0, 0)),
			Float.floatToIntBits(sampler.weirdness().sampleValue(0, 0, 0))
		);
		return (quartX, quartY, quartZ) -> {
			int y = QuartPos.toBlock(quartY);
			if (y >= this.deepTop) {
				return vanillaResolver.getNoiseBiome(quartX, quartY, quartZ);
			}
			if (this.topBand.isPresent()) {
				TopBand band = this.topBand.get();
				int bx = QuartPos.toBlock(quartX) + 2;
				int bz = QuartPos.toBlock(quartZ) + 2;
				double wobble = sampler.weirdness().sampleValue(bx, 0, bz);
				if (y >= band.bottom() + Math.clamp(wobble, -1.0, 1.0) * band.warp()) {
					return band.biome();
				}
			}
			Holder<Biome> pocket = this.pocketAt(sampler, seed, QuartPos.toBlock(quartX) + 2, y + 2, QuartPos.toBlock(quartZ) + 2);
			if (pocket != null) {
				return pocket;
			}
			if (this.mirrorBiome.isPresent() && MirrorZones.at(QuartPos.toBlock(quartX) + 2, y + 2, QuartPos.toBlock(quartZ) + 2) != null) {
				return this.mirrorBiome.get();
			}
			if (this.shardFieldBiome.isPresent()) {
				int bx = QuartPos.toBlock(quartX) + 2;
				int bz = QuartPos.toBlock(quartZ) + 2;
				int shard = ShardZones.biomeAt(bx, y + 2, bz);
				if (shard >= 0 && shard < this.shardBiomes.size()) {
					return this.shardBiomes.get(shard);
				}
				if (shard == ShardZones.FIELD) {
					return this.shardFieldBiome.get();
				}
			}
			if (this.latticeBiome.isPresent() && LatticeZones.at(QuartPos.toBlock(quartX) + 2, y + 2, QuartPos.toBlock(quartZ) + 2) != null) {
				return this.latticeBiome.get();
			}
			for (int i = 0; i < this.cavernZones.size(); i++) {
				if (this.cavernZones.get(i).at(QuartPos.toBlock(quartX) + 2, y + 2, QuartPos.toBlock(quartZ) + 2) != null) {
					return this.cavernBiomes.get(i).biome();
				}
			}
			if (!this.showcaseBiomes.isEmpty()) {
				int district = Showcase.districtAt(QuartPos.toBlock(quartX) + 2, y + 2, QuartPos.toBlock(quartZ) + 2, this.showcaseBiomes.size());
				if (district >= 0) {
					return this.showcaseBiomes.get(district);
				}
			}
			Holder<Biome> deep = this.deepBiomeAt(sampler, seed, QuartPos.toBlock(quartX) + 2, y + 2, QuartPos.toBlock(quartZ) + 2);
			return deep != null ? deep : vanillaResolver.getNoiseBiome(quartX, quartY, quartZ);
		};
	}

	private static final int NOWHERE = 1 << 20;

	/**
	 * The depth of a hole's pocket centre: picked per hole (not per world), so anchored structures
	 * that belong in the pocket (the root cave) can work it out too.
	 */
	public static int pocketCentreY(net.minecraft.world.level.ChunkPos hole, int index, HolePocket pocket) {
		// The hole's layout places most pockets (so the order down a hole changes from world to world).
		String key = pocket.key();
		if (HoleLayout.has(key)) {
			// Far out of the world for a pocket this hole doesn't have.
			return HoleLayout.depth(hole, key, NOWHERE);
		}
		long hash = mix(hole.x(), hole.z(), 0x51ED + index) ^ HoleLayout.seed();
		return pocket.minY() + (int) Math.round(((hash >>> 11) * 0x1.0p-53) * (pocket.maxY() - pocket.minY()));
	}

	/** The hole pocket containing this point, if any (edges wobbled by climate noise). */
	private Holder<Biome> pocketAt(Climate.Sampler sampler, long seed, int x, int y, int z) {
		if (this.holePockets.isEmpty() || y < this.pocketMinY || y > this.pocketMaxY) {
			return null;
		}
		List<net.minecraft.world.level.ChunkPos> holes = HoleRegistry.nearWithin(x, z, x, z, this.pocketReach);
		if (holes.isEmpty()) {
			return null;
		}
		double wobble = 1.0 + 0.25 * Math.clamp(sampler.weirdness().sampleValue(x, y, z), -1.0, 1.0);
		for (net.minecraft.world.level.ChunkPos hole : holes) {
			for (int i = 0; i < this.holePockets.size(); i++) {
				HolePocket pocket = this.holePockets.get(i);
				double centreY = pocketCentreY(hole, i, pocket);
				double dx = (x - hole.getMiddleBlockX()) / (double) pocket.radius();
				double dz = (z - hole.getMiddleBlockZ()) / (double) pocket.radius();
				double dy = (y - centreY) / pocket.height();
				if (dx * dx + dz * dz + dy * dy <= wobble * wobble) {
					return pocket.biome();
				}
			}
		}
		return null;
	}

	/**
	 * Nearest jittered cell centre (with vertical distances scaled so cells are flattened
	 * ellipsoids), then a weighted pick for that cell using the weights at its centre's depth.
	 */
	private Holder<Biome> deepBiomeAt(Climate.Sampler sampler, long seed, int x, int y, int z) {
		double temperature = sampler.temperature().sampleValue(x, 0, z);
		double humidity = sampler.humidity().sampleValue(x, 0, z);
		double px = x + temperature * WARP_XZ;
		double pz = z + humidity * WARP_XZ;
		double py = y + (temperature - humidity) * WARP_Y;
		int cellX = Math.floorDiv((int) Math.floor(px), CELL_XZ);
		int cellY = Math.floorDiv((int) Math.floor(py), CELL_Y);
		int cellZ = Math.floorDiv((int) Math.floor(pz), CELL_XZ);
		double verticalScale = (double) CELL_XZ / CELL_Y;

		double best = Double.MAX_VALUE;
		long bestHash = 0L;
		double bestCentreY = y;
		int bestX = cellX;
		int bestY = cellY;
		int bestZ = cellZ;
		for (int dx = -1; dx <= 1; dx++) {
			for (int dy = -1; dy <= 1; dy++) {
				for (int dz = -1; dz <= 1; dz++) {
					int cx = cellX + dx;
					int cy = cellY + dy;
					int cz = cellZ + dz;
					long hash = mix(cx, cy, cz) ^ seed;
					double centreX = (cx + jitter(hash, 0)) * CELL_XZ;
					double centreY = (cy + jitter(hash, 1)) * CELL_Y;
					double centreZ = (cz + jitter(hash, 2)) * CELL_XZ;
					double ex = px - centreX;
					double ey = (py - centreY) * verticalScale;
					double ez = pz - centreZ;
					double distance = ex * ex + ey * ey + ez * ez;
					if (distance < best) {
						best = distance;
						bestHash = hash;
						bestCentreY = centreY;
						bestX = cx;
						bestY = cy;
						bestZ = cz;
					}
				}
			}
		}
		Holder<Biome> biome = this.pick(bestHash, (int) Math.round(bestCentreY), y, null);
		// The overgrowth is never beside the deep dark (they share sculk and were mistaken for each other): an
		// overgrowth cell with a deep dark neighbour picks again without either, and deep dark near a hole's
		// overgrowth pocket does too. Only raw picks are compared, so the result doesn't depend on lookup order.
		if (biome != null && biome.is(OVERGROWTH) && this.deepDarkBeside(seed, bestX, bestY, bestZ, y)) {
			return this.pick(bestHash, (int) Math.round(bestCentreY), y, b -> b.is(OVERGROWTH) || b.is(DEEP_DARK));
		}
		if (biome != null && biome.is(DEEP_DARK) && this.nearOvergrowthPocket(x, y, z)) {
			return this.pick(bestHash, (int) Math.round(bestCentreY), y, b -> b.is(OVERGROWTH) || b.is(DEEP_DARK));
		}
		// Rare, and a hole has its own one or two: no more of it by chance near one.
		if (biome != null && biome.is(SULFUR) && !HoleRegistry.nearWithin(x, z, x, z, SULFUR_GAP).isEmpty()) {
			return this.pick(bestHash, (int) Math.round(bestCentreY), y, b -> b.is(SULFUR) || b.is(OVERGROWTH) || b.is(DEEP_DARK));
		}
		return biome;
	}

	private static final net.minecraft.resources.Identifier SULFUR = dev.deepworld.DeepWorld.id("sulfur_caves");
	private static final int SULFUR_GAP = 130;
	private static final net.minecraft.resources.Identifier OVERGROWTH = dev.deepworld.DeepWorld.id("overgrowth");
	private static final net.minecraft.resources.Identifier DEEP_DARK = dev.deepworld.DeepWorld.id("deep_dark");
	/** How far round a hole's overgrowth pocket the deep dark is kept away, past the pocket's own wobble. */
	private static final int POCKET_GAP = 40;

	/** Whether any of the 26 cells round this one picks the deep dark (raw pick, at that cell's centre). */
	private boolean deepDarkBeside(long seed, int cellX, int cellY, int cellZ, int y) {
		for (int dx = -1; dx <= 1; dx++) {
			for (int dy = -1; dy <= 1; dy++) {
				for (int dz = -1; dz <= 1; dz++) {
					if (dx == 0 && dy == 0 && dz == 0) {
						continue;
					}
					long hash = mix(cellX + dx, cellY + dy, cellZ + dz) ^ seed;
					int centreY = (int) Math.round((cellY + dy + jitter(hash, 1)) * CELL_Y);
					Holder<Biome> other = this.pick(hash, centreY, centreY, null);
					if (other != null && other.is(DEEP_DARK)) {
						return true;
					}
				}
			}
		}
		return false;
	}

	/** Whether a position is within reach of a hole's overgrowth pocket. */
	private boolean nearOvergrowthPocket(int x, int y, int z) {
		if (this.holePockets.isEmpty() || y < this.pocketMinY - POCKET_GAP || y > this.pocketMaxY + POCKET_GAP) {
			return false;
		}
		for (int i = 0; i < this.holePockets.size(); i++) {
			HolePocket pocket = this.holePockets.get(i);
			if (!pocket.biome().is(OVERGROWTH)) {
				continue;
			}
			for (net.minecraft.world.level.ChunkPos hole : HoleRegistry.nearWithin(x, z, x, z, this.pocketReach + POCKET_GAP)) {
				double centreY = pocketCentreY(hole, i, pocket);
				double dx = (x - hole.getMiddleBlockX()) / (pocket.radius() * 1.25 + POCKET_GAP);
				double dz = (z - hole.getMiddleBlockZ()) / (pocket.radius() * 1.25 + POCKET_GAP);
				double dy = (y - centreY) / (pocket.height() * 1.25 + POCKET_GAP);
				if (dx * dx + dz * dz + dy * dy <= 1.0) {
					return true;
				}
			}
		}
		return false;
	}

	private Holder<Biome> pick(long hash, int centreY, int y, java.util.function.Predicate<Holder<Biome>> excluded) {
		// Between the entries' top and deep_top (the shadow's unused top slice), use the
		// biomes found at the top of the deep range.
		int top = this.deepBiomes.stream().mapToInt(DeepBiomeEntry::maxY).max().orElse(y);
		if (y > top) {
			y = top;
			centreY = Math.min(centreY, top);
		}
		double total = 0.0;
		for (DeepBiomeEntry entry : this.deepBiomes) {
			if (entry.contains(y) && (excluded == null || !excluded.test(entry.biome()))) {
				total += entry.weightAt(Math.clamp(centreY, entry.minY(), entry.maxY()));
			}
		}
		if (total <= 0.0) {
			return null;
		}
		double roll = ((mix((int) hash, (int) (hash >>> 32), 0x5DEECE66) >>> 11) * 0x1.0p-53) * total;
		Holder<Biome> fallback = null;
		for (DeepBiomeEntry entry : this.deepBiomes) {
			if (!entry.contains(y) || (excluded != null && excluded.test(entry.biome()))) {
				continue;
			}
			double weight = entry.weightAt(Math.clamp(centreY, entry.minY(), entry.maxY()));
			if (weight <= 0.0) {
				continue;
			}
			fallback = entry.biome();
			roll -= weight;
			if (roll < 0.0) {
				return entry.biome();
			}
		}
		return fallback;
	}

	/** 0.1..0.9 of a cell, so neighbouring centres never coincide. */
	private static double jitter(long hash, int axis) {
		long bits = mix((int) hash, (int) (hash >>> 32), axis);
		return 0.1 + 0.8 * ((bits >>> 11) * 0x1.0p-53);
	}

	private static long mix(int x, int y, int z) {
		return Hashing.hash(0x6A09E667F3BCC909L, x, y, z);
	}

	@Override
	protected MapCodec<DeepBiomeSource> codec() {
		return CODEC;
	}
}
