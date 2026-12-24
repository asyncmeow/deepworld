package dev.deepworld.worldgen;

import dev.deepworld.world.DeepWorldState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.Feature;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * A cave beside a hole in its sulfur caves pocket: vanilla's sulfur caves, deep down. Walls in bands of sulfur and
 * cinnabar, bubbling pools and spikes (vanilla's own features). Every hole has one between the mirror caves' and the
 * overgrowth's depths, across the hole from where the first Other Hole passes, and about half have a second far below ({@link HoleLayout}); the biome turns up nowhere else near
 * a hole.
 */
public final class SulfurCave extends PocketCave {
	public static final String ID = "sulfur_cave";
	public static final String DEEP_ID = "sulfur_cave_deep";
	private static final BlockState SULFUR = Blocks.SULFUR.defaultBlockState();
	private static final BlockState CINNABAR = Blocks.CINNABAR.defaultBlockState();
	private static final int BRANCHES = 4;
	/** Its tunnels keep within this of its middle: other things lie not far above and below. */
	private static final int RISE = 18;
	private static final int POOLS = 5;
	private static final int POOL_SPACING = 14;
	/** Pools keep this far from the hole's middle, so digging it doesn't drain them. */
	private static final int POOL_CLEAR = 20;

	/** A cave's shell reaches this many times its radius, and this much rock stays between it and an Other Hole's shaft. */
	private static final double SHELL = 1.4;
	private static final double SHAFT_GAP = 3.0;

	private final String key;
	/** The Other Holes go by the world's own seed; set before placing. */
	private long worldSeed;

	private SulfurCave(String id, String key, int depth) {
		super(id, "sulfur_caves", depth);
		this.key = key;
	}

	public static SulfurCave first() {
		return new SulfurCave(ID, HoleLayout.SULFUR, HoleLayout.SULFUR_Y);
	}

	public static SulfurCave second() {
		return new SulfurCave(DEEP_ID, HoleLayout.SULFUR_TWO, -1500);
	}

	@Override
	protected String layoutKey() {
		return this.key;
	}

	@Override
	public boolean isPlacedFor(DeepWorldState state, ChunkPos hole) {
		// Nothing to place at a hole without a second one.
		return !HoleLayout.places(hole, this.key) || super.isPlacedFor(state, hole);
	}

	@Override
	public BlockPos place(ServerLevel overworld, ServerLevel shadow, ChunkPos hole, RandomSource random) {
		this.worldSeed = overworld.getSeed();
		return HoleLayout.places(hole, this.key) ? super.place(overworld, shadow, hole, random) : null;
	}

	@Override
	protected int footprintRadius() {
		return 7;
	}

	@Override
	protected List<CavernField.Cavern> caverns(ChunkPos hole, Direction side, int cy, long seed) {
		Random random = new Random(seed ^ side.ordinal());
		double angle = Math.atan2(side.getStepZ(), side.getStepX());
		double rx;
		double rz;
		double distance;
		List<OtherHole.Layout> shafts = OtherHole.layouts(hole, this.worldSeed);
		if (this.key.equals(HoleLayout.SULFUR)) {
			// The first Other Hole comes down past the hole at this depth, on one side of it: straight across from it.
			OtherHole.Layout shaft = shafts.getFirst();
			angle = Math.atan2(-shaft.sideZ(), -shaft.sideX());
			rx = 20 + random.nextInt(4);
			rz = 20 + random.nextInt(4);
			distance = Math.max(rx, rz) + 2;
		} else {
			boolean alongZ = side.getAxis() == Direction.Axis.X;
			double out = 20 + random.nextInt(5);
			double along = 26 + random.nextInt(8);
			rx = alongZ ? out : along;
			rz = alongZ ? along : out;
			distance = 3 + out;
		}
		CavernField.Cavern hall = cavern((int) Math.round(hole.getMiddleBlockX() + Math.cos(angle) * distance), cy,
			(int) Math.round(hole.getMiddleBlockZ() + Math.sin(angle) * distance), rx, 12 + random.nextInt(4), 4, rz);
		List<CavernField.Cavern> caverns = new ArrayList<>();
		caverns.add(hall);
		system(caverns, random, hall.cx(), cy - 1, hall.cz(), angle, 3.0, BRANCHES, SystemShape.CAVES, hole.getMiddleBlockX(),
			hole.getMiddleBlockZ(), footprintRadius() * 16 - 6, hole.getMiddleBlockX(), hole.getMiddleBlockZ(), 14);
		caverns.replaceAll(c -> Math.abs(c.cy() - cy) <= RISE ? c
			: cavern(c.cx(), Math.clamp(c.cy(), cy - RISE, cy + RISE), c.cz(), c.rx(), c.ryUp(), c.ryDown(), c.rz()));
		caverns.removeIf(c -> c != hall && shafts.stream().anyMatch(shaft -> shaft.near(c.cx(), c.cy(), c.cz(),
			Math.max(c.rx(), c.rz()) * SHELL + SHAFT_GAP, Math.max(c.ryUp(), c.ryDown()) * SHELL + SHAFT_GAP)));
		return joined(caverns);
	}

	/** Those that can still be reached from the first, now that some between them may be gone. */
	private static List<CavernField.Cavern> joined(List<CavernField.Cavern> caverns) {
		List<CavernField.Cavern> left = new ArrayList<>(caverns.subList(1, caverns.size()));
		List<CavernField.Cavern> kept = new ArrayList<>(List.of(caverns.getFirst()));
		for (int i = 0; i < kept.size(); i++) {
			CavernField.Cavern from = kept.get(i);
			left.removeIf(c -> {
				double dx = (c.cx() - from.cx()) / (from.rx() + c.rx());
				double dy = (c.cy() - from.cy()) / (from.ryUp() + c.ryUp());
				double dz = (c.cz() - from.cz()) / (from.rz() + c.rz());
				boolean touches = dx * dx + dy * dy + dz * dz < 0.8;
				if (touches) {
					kept.add(c);
				}
				return touches;
			});
		}
		return kept;
	}

	/** Wavy bands, mostly sulfur. */
	@Override
	protected BlockState shell(long seed, int x, int y, int z) {
		int band = Math.floorMod(y + (int) (SnowCave.floorNoise(seed, x, z) * 9.0), 8);
		return band < 5 ? SULFUR : CINNABAR;
	}

	@Override
	protected void decorate(ServerLevel shadow, List<BlockPos> open, RandomSource random, int flags) {
		Registry<Feature> features = shadow.registryAccess().lookupOrThrow(Registries.FEATURE);
		Feature pool = feature(features, "sulfur_pool");
		Feature cluster = feature(features, "sulfur_spike_cluster");
		Feature spike = feature(features, "sulfur_spike");
		var generator = shadow.getChunkSource().getGenerator();
		List<BlockPos> floors = new ArrayList<>();
		for (BlockPos at : open) {
			if (floor(shadow, at)) {
				shadow.setBlock(at.below(), SULFUR, flags);
				floors.add(at);
			}
		}
		if (floors.isEmpty()) {
			return;
		}
		List<BlockPos> pools = new ArrayList<>();
		for (int tries = 0; tries < 400 && pools.size() < POOLS; tries++) {
			BlockPos at = floors.get(random.nextInt(floors.size()));
			if (pools.stream().anyMatch(p -> p.closerThan(at, POOL_SPACING)) || !clearOfHoles(at) || !roomy(shadow, at)) {
				continue;
			}
			if (pool.place(shadow, generator, random, at.below())) {
				pools.add(at);
			}
		}
		for (int i = floors.size() / 90; i > 0; i--) {
			cluster.place(shadow, generator, random, floors.get(random.nextInt(floors.size())));
		}
		for (int i = floors.size() / 30; i > 0; i--) {
			spike.place(shadow, generator, random, floors.get(random.nextInt(floors.size())));
		}
		dev.deepworld.DeepWorld.LOGGER.info("Deep World: sulfur cave has {} pools: {}", pools.size(), pools.stream().map(BlockPos::toShortString).toList());
	}

	private static Feature feature(Registry<Feature> features, String name) {
		return features.getValueOrThrow(ResourceKey.create(Registries.FEATURE, Identifier.withDefaultNamespace(name)));
	}

	private static boolean clearOfHoles(BlockPos at) {
		for (ChunkPos hole : HoleRegistry.nearWithin(at.getX(), at.getZ(), at.getX(), at.getZ(), POOL_CLEAR)) {
			if (Math.abs(hole.getMiddleBlockX() - at.getX()) < POOL_CLEAR && Math.abs(hole.getMiddleBlockZ() - at.getZ()) < POOL_CLEAR) {
				return false;
			}
		}
		return true;
	}

	/** Open for a few blocks round, so a pool isn't squeezed into a tunnel. */
	private static boolean roomy(ServerLevel shadow, BlockPos at) {
		for (Direction way : Direction.Plane.HORIZONTAL) {
			if (!shadow.getBlockState(at.relative(way, 4).above(2)).isAir()) {
				return false;
			}
		}
		return true;
	}
}
