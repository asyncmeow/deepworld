package dev.deepworld.worldgen;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FlowerBedBlock;
import net.minecraft.world.level.block.KelpBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.SnowyBlock;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.Feature;

import java.util.List;

/**
 * {@code deepworld:shard_field}: the shard fields ({@link ShardZones}). Once per chunk (placed at its corner,
 * first of all features): hollows out the chunk's part of each zone (fluids too, so no aquifer floods it),
 * then builds its part of each shard, block-exact: the ground of its surface biome, and on top what grows
 * there (cactus, spruce, huge mushrooms, cherry trees, kelp...). Trees and huge mushrooms come from the
 * vanilla features; a neighbouring chunk's hollowing leaves their logs, leaves and caps alone.
 */
public record ShardFieldFeature() implements Feature {
	public static final MapCodec<ShardFieldFeature> CODEC = MapCodec.unit(ShardFieldFeature::new);
	private static final Block[] BADLANDS_BANDS = {Blocks.DYED_TERRACOTTA.pick(DyeColor.ORANGE), Blocks.TERRACOTTA,
		Blocks.DYED_TERRACOTTA.pick(DyeColor.YELLOW), Blocks.DYED_TERRACOTTA.pick(DyeColor.WHITE), Blocks.DYED_TERRACOTTA.pick(DyeColor.ORANGE),
		Blocks.DYED_TERRACOTTA.pick(DyeColor.RED), Blocks.TERRACOTTA, Blocks.DYED_TERRACOTTA.pick(DyeColor.BROWN)};

	@Override
	public MapCodec<ShardFieldFeature> codec() {
		return CODEC;
	}

	@Override
	public boolean place(WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos origin) {
		int minX = origin.getX() & ~15;
		int minZ = origin.getZ() & ~15;
		List<ShardZones.Zone> zones = ShardZones.near(minX, level.getMinY(), minZ, minX + 15, level.getMaxY(), minZ + 15);
		if (zones.isEmpty()) {
			return false;
		}
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		BlockState air = Blocks.AIR.defaultBlockState();
		int minY = Integer.MAX_VALUE;
		int maxY = Integer.MIN_VALUE;
		for (ShardZones.Zone zone : zones) {
			minY = Math.min(minY, zone.minY());
			maxY = Math.max(maxY, zone.maxY());
			for (int x = minX; x <= minX + 15; x++) {
				for (int z = minZ; z <= minZ + 15; z++) {
					for (int y = Math.max(zone.minY(), level.getMinY() + 1); y <= zone.maxY(); y++) {
						if (zone.distance(x, y, z) >= 1.0) {
							continue;
						}
						BlockState state = level.getBlockState(pos.set(x, y, z));
						// Keep trees and huge mushrooms a neighbouring chunk grew into this one.
						if (!state.isAir() && !state.is(Blocks.BEDROCK) && !state.is(BlockTags.LOGS) && !state.is(BlockTags.LEAVES)
							&& !state.is(Blocks.MUSHROOM_STEM) && !state.is(Blocks.RED_MUSHROOM_BLOCK) && !state.is(Blocks.BROWN_MUSHROOM_BLOCK)) {
							level.setBlock(pos, air, 2);
						}
					}
				}
			}
		}
		for (ShardZones.Shard shard : ShardZones.shardsIn(zones, minX, minY, minZ, minX + 15, maxY, minZ + 15)) {
			build(level, generator, shard, minX, minZ, pos);
		}
		return true;
	}

	private static void build(WorldGenLevel level, ChunkGenerator generator, ShardZones.Shard shard, int minX, int minZ, BlockPos.MutableBlockPos pos) {
		int x0 = Math.max(shard.x0(), minX);
		int x1 = Math.min(shard.x1(), minX + 15);
		int z0 = Math.max(shard.z0(), minZ);
		int z1 = Math.min(shard.z1(), minZ + 15);
		if (x0 > x1 || z0 > z1) {
			return;
		}
		RandomSource random = RandomSource.create(shard.hash() ^ ((long) minX << 20) ^ minZ);
		// The ground.
		for (int x = x0; x <= x1; x++) {
			for (int z = z0; z <= z1; z++) {
				for (int y = shard.y0(); y <= shard.y1(); y++) {
					level.setBlock(pos.set(x, y, z), ground(shard, x, y, z), 2);
				}
			}
		}
		// What grows on it. Trees first (they need the air).
		trees(level, generator, shard, minX, minZ, random);
		int top = shard.y1() + 1;
		for (int x = x0; x <= x1; x++) {
			for (int z = z0; z <= z1; z++) {
				boolean edge = x == shard.x0() || x == shard.x1() || z == shard.z0() || z == shard.z1();
				double roll = Hashing.unit(Hashing.hash(shard.hash(), x, 7, z));
				if (shard.kind() == ShardZones.Kind.OCEAN) {
					ocean(level, shard, x, z, edge, roll, pos);
					continue;
				}
				if (!level.getBlockState(pos.set(x, top, z)).isAir()) {
					continue;
				}
				BlockState plant = switch (shard.kind()) {
					case DESERT -> !edge && x % 3 == 0 && z % 3 == 0 && roll < 0.25 ? Blocks.CACTUS.defaultBlockState()
						: roll > 0.95 ? Blocks.DEAD_BUSH.defaultBlockState() : null;
					case BADLANDS -> roll > 0.94 ? Blocks.DEAD_BUSH.defaultBlockState()
						: !edge && x % 4 == 0 && z % 4 == 0 && roll < 0.15 ? Blocks.CACTUS.defaultBlockState() : null;
					case SNOWY_TAIGA -> roll < 0.85 ? Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, roll < 0.2 ? 2 : 1) : null;
					case MUSHROOM_FIELDS -> roll < 0.04 ? Blocks.RED_MUSHROOM.defaultBlockState() : roll < 0.08 ? Blocks.BROWN_MUSHROOM.defaultBlockState() : null;
					case CHERRY_GROVE -> roll < 0.35 ? Blocks.PINK_PETALS.defaultBlockState()
						.setValue(FlowerBedBlock.AMOUNT, 1 + (int) (roll * 11.0) % 4)
						.setValue(FlowerBedBlock.FACING, Direction.from2DDataValue((int) (roll * 1000) % 4))
						: roll > 0.9 ? Blocks.SHORT_GRASS.defaultBlockState() : null;
					default -> null;
				};
				if (plant != null) {
					int height = plant.is(Blocks.CACTUS) ? 1 + (int) (roll * 40) % 3 : 1;
					for (int i = 0; i < height; i++) {
						level.setBlock(pos.set(x, top + i, z), plant, 2);
					}
				}
			}
		}
	}

	/** The ground block of a shard at a position, by its depth below the shard's top. */
	private static BlockState ground(ShardZones.Shard shard, int x, int y, int z) {
		int depth = shard.y1() - y;
		int height = shard.y1() - shard.y0() + 1;
		return switch (shard.kind()) {
			case DESERT -> (depth < 3 ? Blocks.SAND : Blocks.SANDSTONE).defaultBlockState();
			case BADLANDS -> depth == 0 ? Blocks.RED_SAND.defaultBlockState() : BADLANDS_BANDS[Math.floorMod(y, BADLANDS_BANDS.length)].defaultBlockState();
			case SNOWY_TAIGA -> depth == 0 ? Blocks.GRASS_BLOCK.defaultBlockState().setValue(SnowyBlock.SNOWY, true)
				: (depth < 4 ? Blocks.DIRT : Blocks.STONE).defaultBlockState();
			case MUSHROOM_FIELDS -> (depth == 0 ? Blocks.MYCELIUM : depth < 4 ? Blocks.DIRT : Blocks.STONE).defaultBlockState();
			case CHERRY_GROVE -> (depth == 0 ? Blocks.GRASS_BLOCK : depth < 4 ? Blocks.DIRT : Blocks.STONE).defaultBlockState();
			case OCEAN -> {
				// The bottom three layers are the sea bed; above it water, held in by glass walls.
				int bed = Math.min(3, height - 2);
				int fromBottom = y - shard.y0();
				if (fromBottom < bed) {
					yield (fromBottom == bed - 1 ? Blocks.SAND : fromBottom == 0 ? Blocks.STONE : Blocks.GRAVEL).defaultBlockState();
				}
				boolean wall = x == shard.x0() || x == shard.x1() || z == shard.z0() || z == shard.z1();
				yield (wall ? Blocks.GLASS : Blocks.WATER).defaultBlockState();
			}
		};
	}

	private static void ocean(WorldGenLevel level, ShardZones.Shard shard, int x, int z, boolean edge, double roll, BlockPos.MutableBlockPos pos) {
		if (edge) {
			return;
		}
		int height = shard.y1() - shard.y0() + 1;
		int bed = shard.y0() + Math.min(3, height - 2) - 1;
		int water = shard.y1() - bed;
		if (roll < 0.25 && water >= 1) {
			level.setBlock(pos.set(x, bed + 1, z), Blocks.SEAGRASS.defaultBlockState(), 2);
		} else if (roll > 0.93 && water >= 3) {
			int length = 1 + (int) (roll * 100) % (water - 1);
			for (int i = 0; i < length; i++) {
				level.setBlock(pos.set(x, bed + 1 + i, z), i == length - 1
					? Blocks.KELP.defaultBlockState().setValue(KelpBlock.AGE, 20) : Blocks.KELP_PLANT.defaultBlockState(), 2);
			}
		}
	}

	/** Trees (and huge mushrooms) from the vanilla features, at spots hashed from the shard, if the trunk is in this chunk. */
	private static void trees(WorldGenLevel level, ChunkGenerator generator, ShardZones.Shard shard, int minX, int minZ, RandomSource random) {
		String[] features = switch (shard.kind()) {
			case SNOWY_TAIGA -> new String[] {"spruce"};
			case CHERRY_GROVE -> new String[] {"cherry"};
			case MUSHROOM_FIELDS -> new String[] {"huge_red_mushroom", "huge_brown_mushroom"};
			default -> null;
		};
		if (features == null) {
			return;
		}
		int area = (shard.x1() - shard.x0() + 1) * (shard.z1() - shard.z0() + 1);
		int count = 1 + area / 40;
		var registry = level.registryAccess().lookupOrThrow(Registries.FEATURE);
		for (int i = 0; i < count; i++) {
			long hash = Hashing.hash(shard.hash(), i, 0x7EE, 0);
			int x = shard.x0() + 1 + (int) (Hashing.unit(hash) * Math.max(1, shard.x1() - shard.x0() - 1));
			int z = shard.z0() + 1 + (int) (Hashing.unit(Hashing.hash(hash, 1, 0, 0)) * Math.max(1, shard.z1() - shard.z0() - 1));
			// Each trunk belongs to the chunk it's in; the tree may reach into the neighbours (features can write there).
			if (x < minX || x > minX + 15 || z < minZ || z > minZ + 15) {
				continue;
			}
			String name = features[(int) (Hashing.unit(Hashing.hash(hash, 2, 0, 0)) * features.length)];
			registry.get(ResourceKey.create(Registries.FEATURE, Identifier.withDefaultNamespace(name)))
				.ifPresent(feature -> feature.value().place(level, generator, random, new BlockPos(x, shard.y1() + 1, z)));
		}
	}
}
