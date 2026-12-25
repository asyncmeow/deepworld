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
		boolean dried = false;
		for (CavernZones kind : DRY) {
			for (CavernZones.Zone zone : kind.near(minX + 16, level.getMinY(), minZ + 16, maxX - 16, level.getMaxY(), maxZ - 16)) {
				dry(level, zone, minX + 16, minZ + 16, maxX - 16, maxZ - 16);
				dried = true;
			}
		}
		if (lattices.isEmpty() && fields.isEmpty()) {
			return dried;
		}
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		BlockState air = Blocks.AIR.defaultBlockState();
		BlockState water = Blocks.WATER.defaultBlockState();
		for (LatticeZones.Zone zone : lattices) {
			// (A showcase's hangs in the open, without a pool: LatticeFeature.)
			int pool = Showcase.holdsZone(zone.cx(), zone.cy(), zone.cz()) ? Integer.MIN_VALUE : zone.poolTop();
			for (int x = Math.max(minX, zone.cx() - zone.rx() - 8); x <= Math.min(maxX, zone.cx() + zone.rx() + 8); x++) {
				for (int z = Math.max(minZ, zone.cz() - zone.rz() - 8); z <= Math.min(maxZ, zone.cz() + zone.rz() + 8); z++) {
					for (int y = Math.max(zone.minY(), level.getMinY() + 1); y <= zone.maxY(); y++) {
						BlockState state = level.getBlockState(pos.set(x, y, z));
						if (state.isAir() || latticeBlock(state) || y < pool && state.is(Blocks.WATER)) {
							continue;
						}
						if (zone.inside(x, y, z)) {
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
							if (zone.inside(x, y, z)) {
								level.setBlock(pos, air, 2);
							}
						}
					}
				}
			}
		}
		return true;
	}

	/** Caverns kept dry: the biomes round them put springs in their walls. */
	private static final CavernZones[] DRY = {CavernZones.SCALE_FIELDS, CavernZones.SKELETONS};

	/** Out to this distance, springs in the caves round a dry cavern are capped: their streams would find a way in. */
	static final double SPRINGS = 1.5;

	/** Takes the water and lava out of a cavern and the rock just round it, in this chunk (springs only go in their own chunk). */
	static boolean dry(WorldGenLevel level, CavernZones.Zone zone, int minX, int minZ, int maxX, int maxZ) {
		boolean changed = false;
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int x = minX; x <= maxX; x++) {
			for (int z = minZ; z <= maxZ; z++) {
				for (int y = Math.max(zone.minY() - 3, level.getMinY() + 1); y <= zone.maxY() + springsAbove(zone); y++) {
					if (level.getFluidState(pos.set(x, y, z)).isEmpty()) {
						continue;
					}
					double distance = zone.distance(x, y, z);
					if (distance < SkeletonCavernFeature.SEALED) {
						changed = true;
						level.setBlock(pos, (distance < 1.0 ? Blocks.AIR : Blocks.DEEPSLATE).defaultBlockState(), 2);
					} else if ((distance < SPRINGS || over(zone, x, y, z)) && level.getFluidState(pos).isSource() && level.getBlockState(pos.set(x, y + 1, z)).isSolid()
						&& level.getBlockState(pos.set(x, y - 1, z)).isSolid()) {
						// Rock above and below: a spring, not a lake.
						changed = true;
						level.setBlock(pos.set(x, y, z), Blocks.DEEPSLATE.defaultBlockState(), 2);
					}
				}
			}
		}
		return changed;
	}

	/** How far above a dry cavern's top springs are capped. */
	static int springsAbove(CavernZones.Zone zone) {
		return zone.up();
	}

	/** Right above a cavern: a spring there runs down through any crack in the roof, from further off than from the sides. */
	private static boolean over(CavernZones.Zone zone, int x, int y, int z) {
		double dx = (x - zone.cx()) / (double) zone.rx();
		double dz = (z - zone.cz()) / (double) zone.rz();
		return y > zone.cy() && dx * dx + dz * dz < 1.2 * 1.2;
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
