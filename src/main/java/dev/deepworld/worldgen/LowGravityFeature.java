package dev.deepworld.worldgen;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.AmethystClusterBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.Feature;

import java.util.List;

/**
 * {@code deepworld:low_gravity}: the low-gravity caverns ({@link CavernZones#LOW_GRAVITY}; players inside fall
 * slowly, see {@link LowGravity}). Once per chunk, first of all features: hollows the chunk's part of each cavern
 * (fluids too), then builds the floating islands that cross the chunk: flattened lumps of tuff and deepslate topped
 * with calcite, some with amethyst on top, on a jittered grid spaced so a low-gravity jump (about five blocks up)
 * reaches the next one. Every block is a function of position, so each chunk builds its own part.
 */
public record LowGravityFeature() implements Feature {
	public static final MapCodec<LowGravityFeature> CODEC = MapCodec.unit(LowGravityFeature::new);
	private static final int CELL_XZ = 11;
	private static final int CELL_Y = 7;
	private static final double ISLAND_CHANCE = 0.45;

	@Override
	public MapCodec<LowGravityFeature> codec() {
		return CODEC;
	}

	@Override
	public boolean place(WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos origin) {
		int minX = origin.getX() & ~15;
		int minZ = origin.getZ() & ~15;
		int maxX = minX + 15;
		int maxZ = minZ + 15;
		List<CavernZones.Zone> zones = CavernZones.LOW_GRAVITY.near(minX, level.getMinY(), minZ, maxX, level.getMaxY(), maxZ);
		if (zones.isEmpty()) {
			return false;
		}
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		BlockState air = Blocks.AIR.defaultBlockState();
		for (CavernZones.Zone zone : zones) {
			for (int x = minX; x <= maxX; x++) {
				for (int z = minZ; z <= maxZ; z++) {
					for (int y = Math.max(zone.minY(), level.getMinY() + 1); y <= zone.maxY(); y++) {
						if (zone.distance(x, y, z) < 1.0) {
							level.setBlock(pos.set(x, y, z), air, 2);
						}
					}
				}
			}
		}
		for (CavernZones.Zone zone : zones) {
			islands(level, zone, minX, minZ, maxX, maxZ, pos);
		}
		return true;
	}

	private static void islands(WorldGenLevel level, CavernZones.Zone zone, int minX, int minZ, int maxX, int maxZ, BlockPos.MutableBlockPos pos) {
		int lowest = zone.cy() - zone.down() / 2;
		for (int gx = Math.floorDiv(minX - 6, CELL_XZ); gx <= Math.floorDiv(maxX + 6, CELL_XZ); gx++) {
			for (int gz = Math.floorDiv(minZ - 6, CELL_XZ); gz <= Math.floorDiv(maxZ + 6, CELL_XZ); gz++) {
				for (int gy = Math.floorDiv(lowest, CELL_Y); gy <= Math.floorDiv(zone.cy() + zone.up(), CELL_Y); gy++) {
					long hash = Hashing.hash(zone.hash() ^ 0x15A1, gx, gy, gz);
					if (Hashing.unit(hash) >= ISLAND_CHANCE) {
						continue;
					}
					int x = gx * CELL_XZ + (int) (CavernZones.unit(hash, 1) * CELL_XZ);
					int y = gy * CELL_Y + (int) (CavernZones.unit(hash, 2) * CELL_Y);
					int z = gz * CELL_XZ + (int) (CavernZones.unit(hash, 3) * CELL_XZ);
					if (y < lowest || zone.distance(x, y, z) >= 0.82) {
						continue;
					}
					double rxz = 1.6 + CavernZones.unit(hash, 4) * 3.4;
					double ry = 1.0 + CavernZones.unit(hash, 5) * 1.6;
					island(level, hash, x, y, z, rxz, ry, minX, minZ, maxX, maxZ, pos);
				}
			}
		}
	}

	/** A flattened lump, flat on top (the upper half is cut off), with a thin top layer and the odd amethyst. */
	private static void island(WorldGenLevel level, long hash, int cx, int cy, int cz, double rxz, double ry,
		int minX, int minZ, int maxX, int maxZ, BlockPos.MutableBlockPos pos) {
		int r = (int) Math.ceil(rxz);
		int depth = (int) Math.ceil(ry * 2.2);
		for (int x = Math.max(cx - r, minX); x <= Math.min(cx + r, maxX); x++) {
			for (int z = Math.max(cz - r, minZ); z <= Math.min(cz + r, maxZ); z++) {
				double dx = (x - cx) / rxz;
				double dz = (z - cz) / rxz;
				double flat = dx * dx + dz * dz;
				if (flat > 1.0) {
					continue;
				}
				// Thicker in the middle, tapering to a point underneath.
				int bottom = cy - (int) Math.round(depth * (1.0 - flat) * (0.7 + 0.3 * Hashing.unit(Hashing.hash(hash, x, 5, z))));
				for (int y = bottom; y <= cy; y++) {
					double roll = Hashing.unit(Hashing.hash(hash, x, y, z));
					BlockState state = y == cy ? Blocks.CALCITE.defaultBlockState()
						: (roll < 0.55 ? Blocks.TUFF : roll < 0.85 ? Blocks.DEEPSLATE : Blocks.SMOOTH_BASALT).defaultBlockState();
					level.setBlock(pos.set(x, y, z), state, 2);
				}
				double top = Hashing.unit(Hashing.hash(hash, x, 9, z));
				if (top < 0.06 && level.getBlockState(pos.set(x, cy + 1, z)).isAir()) {
					level.setBlock(pos, (top < 0.02 ? Blocks.AMETHYST_CLUSTER : Blocks.MEDIUM_AMETHYST_BUD).defaultBlockState()
						.setValue(AmethystClusterBlock.FACING, Direction.UP), 2);
				}
			}
		}
	}
}
