package dev.deepworld.worldgen;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.Feature;

import java.util.List;
import java.util.Set;

/**
 * {@code deepworld:mirror_ores}: the mirror caves' ores, mirrored like the terrain. The ores are a
 * fixed field of blobs hashed from position (cells of {@link #CELL} blocks, a blob in some of them),
 * looked up at the reflected position on the mirrored side, so both sides get the same ores without
 * either chunk having to see the other. Mirror zones get no other ores (the biome has none). In the
 * zone's fading edge, where the terrain isn't an exact reflection, the field is used unreflected.
 * Runs once per chunk (placed at the chunk's corner).
 */
public record MirrorOresFeature() implements Feature {
	public static final MapCodec<MirrorOresFeature> CODEC = MapCodec.unit(MirrorOresFeature::new);

	private static final int CELL = 8;
	/** Blobs per cell: buried ones (every block placed) and surface ones (only blocks next to air, so they show in walls). */
	private static final double BURIED_CHANCE = 0.2;
	private static final double SURFACE_CHANCE = 0.55;
	private static final Set<Block> HOST = Set.of(Blocks.DEEPSLATE, Blocks.TUFF, Blocks.CALCITE, Blocks.SMOOTH_BASALT, Blocks.STONE);
	/** Ores by weight. */
	private static final List<Block> ORES = List.of(
		Blocks.DEEPSLATE_IRON_ORE, Blocks.DEEPSLATE_IRON_ORE, Blocks.DEEPSLATE_IRON_ORE, Blocks.DEEPSLATE_IRON_ORE,
		Blocks.DEEPSLATE_COPPER_ORE, Blocks.DEEPSLATE_COPPER_ORE, Blocks.DEEPSLATE_COPPER_ORE,
		Blocks.DEEPSLATE_GOLD_ORE, Blocks.DEEPSLATE_GOLD_ORE,
		Blocks.DEEPSLATE_REDSTONE_ORE, Blocks.DEEPSLATE_REDSTONE_ORE,
		Blocks.DEEPSLATE_LAPIS_ORE, Blocks.DEEPSLATE_COAL_ORE,
		Blocks.DEEPSLATE_DIAMOND_ORE, Blocks.DEEPSLATE_EMERALD_ORE);

	@Override
	public MapCodec<MirrorOresFeature> codec() {
		return CODEC;
	}

	@Override
	public boolean place(WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos origin) {
		int minX = origin.getX() & ~15;
		int minZ = origin.getZ() & ~15;
		List<MirrorZones.Zone> zones = MirrorZones.near(minX, level.getMinY(), minZ, minX + 15, level.getMaxY(), minZ + 15);
		if (zones.isEmpty()) {
			return false;
		}
		long seed = level.getSeed() ^ 0x0E5EED5L;
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		boolean changed = false;
		for (MirrorZones.Zone zone : zones) {
			int minY = zone.cy() - zone.height();
			int maxY = zone.cy() + zone.height();
			// Blobs that can reach this chunk, directly or by reflection, keyed by cell.
			java.util.Map<Long, Blob> blobs = new java.util.HashMap<>();
			collect(seed, blobs, minX, minY, minZ, minX + 15, maxY, minZ + 15);
			if (zone.normalX()) {
				collect(seed, blobs, 2 * zone.plane() - minX - 15, minY, minZ, 2 * zone.plane() - minX, maxY, minZ + 15);
			} else {
				collect(seed, blobs, minX, minY, 2 * zone.plane() - minZ - 15, minX + 15, maxY, 2 * zone.plane() - minZ);
			}
			for (Blob blob : blobs.values()) {
				int r = (int) Math.ceil(blob.radius);
				for (int qx = (int) Math.floor(blob.x) - r; qx <= (int) Math.floor(blob.x) + r; qx++) {
					for (int qy = (int) Math.floor(blob.y) - r; qy <= (int) Math.floor(blob.y) + r; qy++) {
						for (int qz = (int) Math.floor(blob.z) - r; qz <= (int) Math.floor(blob.z) + r; qz++) {
							if (!blob.covers(qx, qy, qz)) {
								continue;
							}
							// Where this point of the field shows: itself, and its reflection.
							for (int k = 0; k < 2; k++) {
								int px = qx;
								int pz = qz;
								if (k == 1) {
									if (zone.normalX()) {
										px = 2 * zone.plane() - qx;
									} else {
										pz = 2 * zone.plane() - qz;
									}
									if (px == qx && pz == qz) {
										break;
									}
								}
								if (px < minX || px > minX + 15 || pz < minZ || pz > minZ + 15 || zone.distance(px, qy, pz) >= 1.0) {
									continue;
								}
								if (!sourceOf(zone, px, qy, pz, qx, qz)) {
									continue;
								}
								BlockState state = level.getBlockState(pos.set(px, qy, pz));
								// Air next to a block mirrors with the terrain, so this choice mirrors too.
								if (HOST.contains(state.getBlock()) && (!blob.surface || exposed(level, pos))) {
									level.setBlock(pos, blob.ore.defaultBlockState(), 2);
									changed = true;
								}
							}
						}
					}
				}
			}
		}
		return changed;
	}

	/** Whether the field at (qx, qz) is what shows at (px, y, pz): its reflection in the exact part on the mirrored side, else itself. */
	private static boolean sourceOf(MirrorZones.Zone zone, int px, int y, int pz, int qx, int qz) {
		int sx = px;
		int sz = pz;
		if (zone.distance(px, y, pz) <= 0.7) {
			int offset = (zone.normalX() ? px : pz) - zone.plane();
			if (offset * zone.sourceSign() < 0) {
				if (zone.normalX()) {
					sx = 2 * zone.plane() - px;
				} else {
					sz = 2 * zone.plane() - pz;
				}
			}
		}
		return sx == qx && sz == qz;
	}

	private static boolean exposed(WorldGenLevel level, BlockPos pos) {
		for (net.minecraft.core.Direction direction : net.minecraft.core.Direction.values()) {
			// Fluids count as open: aquifers fill one side and not the other, the cave behind them mirrors.
			BlockState next = level.getBlockState(pos.relative(direction));
			if (next.isAir() || !next.getFluidState().isEmpty()) {
				return true;
			}
		}
		return false;
	}

	private record Blob(double x, double y, double z, double radius, Block ore, long hash, boolean surface) {
		boolean covers(int qx, int qy, int qz) {
			double dx = qx + 0.5 - this.x;
			double dy = qy + 0.5 - this.y;
			double dz = qz + 0.5 - this.z;
			double d2 = dx * dx + dy * dy + dz * dz;
			if (d2 > this.radius * this.radius) {
				return false;
			}
			// Ragged edges: drop some of the outer blocks (by position, so it mirrors too).
			return d2 <= this.radius * this.radius * 0.4 || Hashing.unit(Hashing.hash(this.hash, qx, qy, qz)) >= 0.35;
		}
	}

	/** Adds the blobs whose cells could reach the box. */
	private static void collect(long seed, java.util.Map<Long, Blob> blobs, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
		int reach = 4;
		for (int cx = Math.floorDiv(minX - reach, CELL); cx <= Math.floorDiv(maxX + reach, CELL); cx++) {
			for (int cy = Math.floorDiv(minY - reach, CELL); cy <= Math.floorDiv(maxY + reach, CELL); cy++) {
				for (int cz = Math.floorDiv(minZ - reach, CELL); cz <= Math.floorDiv(maxZ + reach, CELL); cz++) {
					long key = BlockPos.asLong(cx, cy, cz);
					if (blobs.containsKey(key)) {
						continue;
					}
					long hash = Hashing.hash(seed, cx, cy, cz);
					double roll = unit(hash, 0);
					if (roll >= BURIED_CHANCE + SURFACE_CHANCE) {
						continue;
					}
					Block ore = ORES.get((int) (unit(hash, 4) * ORES.size()));
					// Rarer ores in smaller blobs.
					boolean rare = ore == Blocks.DEEPSLATE_DIAMOND_ORE || ore == Blocks.DEEPSLATE_EMERALD_ORE;
					boolean surface = roll >= BURIED_CHANCE;
					// Surface blobs larger (only their outside shows), rarer ores smaller.
					double radius = surface ? (rare ? 1.2 : 1.8) + unit(hash, 5) * (rare ? 0.8 : 1.6)
						: (rare ? 0.9 : 1.2) + unit(hash, 5) * (rare ? 0.6 : 1.0);
					blobs.put(key, new Blob(cx * CELL + unit(hash, 1) * CELL, cy * CELL + unit(hash, 2) * CELL, cz * CELL + unit(hash, 3) * CELL,
						radius, ore, hash, surface));
				}
			}
		}
	}

	private static double unit(long hash, int index) {
		return Hashing.unit(Hashing.hash(hash, index, 0x51, 0));
	}
}
