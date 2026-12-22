package dev.deepworld.worldgen;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.Feature;

import java.util.List;

/**
 * {@code deepworld:zone_cleanup}: the last feature in every deep biome. The lattice and shard fields are hollowed
 * first thing in each chunk, but later features of the biomes around them (geodes, lava lakes, dripstone...) build
 * into the open space, from this chunk or a neighbour. A feature can write one chunk out, so each chunk clears the
 * 3x3 chunks round it: whichever chunk of a neighbourhood is decorated last clears up after all of them. Only
 * non-air blocks inside a zone are looked at; beams, lichen, the pool and anything in or just round a shard stay.
 */
public record ZoneCleanupFeature() implements Feature {
	public static final MapCodec<ZoneCleanupFeature> CODEC = MapCodec.unit(ZoneCleanupFeature::new);

	@Override
	public MapCodec<ZoneCleanupFeature> codec() {
		return CODEC;
	}

	@Override
	public boolean place(WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos origin) {
		int minX = (origin.getX() & ~15) - 16;
		int minZ = (origin.getZ() & ~15) - 16;
		int maxX = minX + 47;
		int maxZ = minZ + 47;
		List<LatticeZones.Zone> lattices = LatticeZones.near(minX, level.getMinY(), minZ, maxX, level.getMaxY(), maxZ);
		List<ShardZones.Zone> fields = ShardZones.near(minX, level.getMinY(), minZ, maxX, level.getMaxY(), maxZ);
		if (lattices.isEmpty() && fields.isEmpty()) {
			return false;
		}
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		BlockState air = Blocks.AIR.defaultBlockState();
		BlockState water = Blocks.WATER.defaultBlockState();
		for (LatticeZones.Zone zone : lattices) {
			int pool = zone.poolTop();
			for (int x = Math.max(minX, zone.cx() - zone.rx() - 8); x <= Math.min(maxX, zone.cx() + zone.rx() + 8); x++) {
				for (int z = Math.max(minZ, zone.cz() - zone.rz() - 8); z <= Math.min(maxZ, zone.cz() + zone.rz() + 8); z++) {
					for (int y = Math.max(zone.minY(), level.getMinY() + 1); y <= zone.maxY(); y++) {
						BlockState state = level.getBlockState(pos.set(x, y, z));
						if (state.isAir() || latticeBlock(state) || y < pool && state.is(Blocks.WATER)) {
							continue;
						}
						if (zone.distance(x, y, z) < 1.0) {
							level.setBlock(pos, y < pool ? water : air, 2);
						}
					}
				}
			}
		}
		if (!fields.isEmpty()) {
			List<ShardZones.Shard> shards = ShardZones.shardsIn(fields, minX, level.getMinY(), minZ, maxX, level.getMaxY(), maxZ);
			for (ShardZones.Zone zone : fields) {
				for (int x = Math.max(minX, zone.cx() - zone.rx() - 8); x <= Math.min(maxX, zone.cx() + zone.rx() + 8); x++) {
					for (int z = Math.max(minZ, zone.cz() - zone.rz() - 8); z <= Math.min(maxZ, zone.cz() + zone.rz() + 8); z++) {
						for (int y = Math.max(zone.minY(), level.getMinY() + 1); y <= zone.maxY(); y++) {
							BlockState state = level.getBlockState(pos.set(x, y, z));
							if (state.isAir() || state.is(BlockTags.LOGS) || state.is(BlockTags.LEAVES) || state.is(Blocks.MUSHROOM_STEM)
								|| state.is(Blocks.RED_MUSHROOM_BLOCK) || state.is(Blocks.BROWN_MUSHROOM_BLOCK) || nearShard(shards, x, y, z)) {
								continue;
							}
							if (zone.distance(x, y, z) < 1.0) {
								level.setBlock(pos, air, 2);
							}
						}
					}
				}
			}
		}
		return true;
	}

	private static boolean latticeBlock(BlockState state) {
		return state.is(Blocks.POLISHED_BLACKSTONE_BRICKS) || state.is(Blocks.CRACKED_POLISHED_BLACKSTONE_BRICKS)
			|| state.is(Blocks.POLISHED_BLACKSTONE) || state.is(Blocks.BLACKSTONE) || state.is(Blocks.GILDED_BLACKSTONE)
			|| state.is(Blocks.GLOW_LICHEN);
	}

	/** In a shard, or just round it or above it (what grows on it). */
	private static boolean nearShard(List<ShardZones.Shard> shards, int x, int y, int z) {
		for (ShardZones.Shard shard : shards) {
			if (x >= shard.x0() - 1 && x <= shard.x1() + 1 && z >= shard.z0() - 1 && z <= shard.z1() + 1
				&& y >= shard.y0() && y <= shard.y1() + 4) {
				return true;
			}
		}
		return false;
	}
}
