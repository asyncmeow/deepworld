package dev.deepworld.worldgen;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CandleBlock;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.Feature;

import java.util.List;

/**
 * {@code deepworld:scale_fields}: the scale fields ({@link CavernZones#SCALE_FIELDS}; players and mobs shrink the
 * further in they go, see {@link dev.deepworld.world.ScaleField}). Once per chunk, first of all features: hollows the
 * chunk's part of each zone and fills its bottom up to a flat floor, a meadow of moss with grass, ferns, flowers,
 * mushrooms and firefly bushes (a forest, once you're small), lit by shroomlights in the ceiling. Near the middle,
 * where everyone is smallest, stand mossy rock mounds; each has a passage under a row of slabs, half a block high,
 * into a room one block high with a barrel (a chest would be blocked by the rock above it) and a candle. Only someone shrunk to a fifth fits through. Every block is
 * a function of position, so each chunk builds its own part.
 */
public record ScaleFieldsFeature() implements Feature {
	public static final MapCodec<ScaleFieldsFeature> CODEC = MapCodec.unit(ScaleFieldsFeature::new);
	/** The floor: this fraction of the zone's depth below its middle. */
	private static final double FLOOR = 0.55;
	/** Mounds stand inside this zone distance (everyone there is at the smallest scale). */
	public static final double MOUND_REACH = 0.28;
	private static final int MOUND_CELL = 17;
	private static final double MOUND_CHANCE = 0.55;
	private static final ResourceKey<net.minecraft.world.level.storage.loot.LootTable> LOOT =
		ResourceKey.create(Registries.LOOT_TABLE, Identifier.withDefaultNamespace("chests/simple_dungeon"));

	@Override
	public MapCodec<ScaleFieldsFeature> codec() {
		return CODEC;
	}

	/** Distance from the zone's middle across the floor, 0 there, 1 at its ellipse (the floor meets the wall at about 0.83). */
	public static double across(CavernZones.Zone zone, int x, int z) {
		double dx = (x - zone.cx()) / (double) zone.rx();
		double dz = (z - zone.cz()) / (double) zone.rz();
		return Math.sqrt(dx * dx + dz * dz);
	}

	public static int floorY(CavernZones.Zone zone) {
		return zone.cy() - (int) Math.round(zone.down() * FLOOR);
	}

	/** The skeleton cavern whose floor this column of a scale field belongs to, where the one opens into the other, or null. */
	private static CavernZones.Zone nextDoor(CavernZones.Zone zone, int x, int z) {
		CavernZones.Zone beside = CavernZones.SKELETONS.beside(zone);
		return beside != null && SkeletonCavernFeature.owns(beside, zone, x, z) ? beside : null;
	}

	@Override
	public boolean place(WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos origin) {
		int minX = origin.getX() & ~15;
		int minZ = origin.getZ() & ~15;
		int maxX = minX + 15;
		int maxZ = minZ + 15;
		List<CavernZones.Zone> zones = CavernZones.SCALE_FIELDS.near(minX, level.getMinY(), minZ, maxX, level.getMaxY(), maxZ);
		if (zones.isEmpty()) {
			return false;
		}
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		BlockState air = Blocks.AIR.defaultBlockState();
		for (CavernZones.Zone zone : zones) {
			int floor = floorY(zone);
			for (int x = minX; x <= maxX; x++) {
				for (int z = minZ; z <= maxZ; z++) {
					if (nextDoor(zone, x, z) != null) {
						continue;
					}
					boolean any = false;
					for (int y = Math.max(zone.minY(), level.getMinY() + 1); y <= zone.maxY(); y++) {
						if (zone.distance(x, y, z) < 1.0) {
							level.setBlock(pos.set(x, y, z), y <= floor ? ground(zone, x, y, z, floor) : air, 2);
							any = true;
						}
					}
					if (any) {
						// Ground under the floor's edge too, where the zone's curve rises above it.
						for (int y = floor; y > floor - 3; y--) {
							if (!level.getBlockState(pos.set(x, y, z)).isSolid() && zone.distance(x, floor + 1, z) < 1.0) {
								level.setBlock(pos, ground(zone, x, y, z, floor), 2);
							}
						}
					}
				}
			}
		}
		for (CavernZones.Zone zone : zones) {
			int floor = floorY(zone);
			CavernZones.Zone beside = CavernZones.SKELETONS.beside(zone);
			if (beside != null) {
				SkeletonCavernFeature.lay(level, beside, zone, minX, minZ, maxX, maxZ);
			}
			for (int x = minX; x <= maxX; x++) {
				for (int z = minZ; z <= maxZ; z++) {
					if (nextDoor(zone, x, z) != null) {
						continue;
					}
					if (zone.distance(x, floor + 1, z) < 0.97 && level.getBlockState(pos.set(x, floor + 1, z)).isAir()
						&& level.getBlockState(pos.set(x, floor, z)).is(Blocks.MOSS_BLOCK)) {
						plant(level, zone, x, floor + 1, z, pos);
					}
					ceiling(level, zone, x, z, pos);
				}
			}
			mounds(level, zone, floor, minX, minZ, maxX, maxZ, pos);
		}
		return true;
	}

	private static BlockState ground(CavernZones.Zone zone, int x, int y, int z, int floor) {
		if (y == floor) {
			return Blocks.MOSS_BLOCK.defaultBlockState();
		}
		double roll = Hashing.unit(Hashing.hash(zone.hash() ^ 0x6A0D, x, y, z));
		return y >= floor - 2 ? (roll < 0.7 ? Blocks.DIRT : Blocks.ROOTED_DIRT).defaultBlockState()
			: (roll < 0.7 ? Blocks.DEEPSLATE : Blocks.TUFF).defaultBlockState();
	}

	/** The meadow: what grows on one floor block. */
	private static void plant(WorldGenLevel level, CavernZones.Zone zone, int x, int y, int z, BlockPos.MutableBlockPos pos) {
		long hash = Hashing.hash(zone.hash() ^ 0x3EAD, x, y, z);
		double roll = Hashing.unit(hash);
		// Patchy: denser in some places than others.
		double patch = Hashing.unit(Hashing.hash(zone.hash() ^ 0x9A7C, Math.floorDiv(x, 6), 0, Math.floorDiv(z, 6)));
		roll = roll / (0.6 + 0.8 * patch);
		Block block = null;
		if (roll < 0.30) {
			block = Blocks.SHORT_GRASS;
		} else if (roll < 0.40) {
			double tall = CavernZones.unit(hash, 1);
			BlockState lower = (tall < 0.6 ? Blocks.TALL_GRASS : Blocks.LARGE_FERN).defaultBlockState();
			if (level.getBlockState(pos.set(x, y + 1, z)).isAir()) {
				level.setBlock(pos.set(x, y, z), lower.setValue(DoublePlantBlock.HALF, DoubleBlockHalf.LOWER), 2);
				level.setBlock(pos.set(x, y + 1, z), lower.setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER), 2);
			}
			return;
		} else if (roll < 0.47) {
			block = Blocks.FERN;
		} else if (roll < 0.53) {
			Block[] flowers = {Blocks.DANDELION, Blocks.POPPY, Blocks.AZURE_BLUET, Blocks.OXEYE_DAISY, Blocks.CORNFLOWER, Blocks.BLUE_ORCHID};
			block = flowers[(int) (CavernZones.unit(hash, 2) * flowers.length)];
		} else if (roll < 0.56) {
			block = CavernZones.unit(hash, 3) < 0.5 ? Blocks.BROWN_MUSHROOM : Blocks.RED_MUSHROOM;
		} else if (roll < 0.575) {
			block = Blocks.FIREFLY_BUSH;
		} else if (roll < 0.60) {
			block = Blocks.MOSS_CARPET;
		}
		if (block != null) {
			level.setBlock(pos.set(x, y, z), block.defaultBlockState(), 2);
		}
	}

	/** Shroomlights set into the ceiling, a few glow lichen and hanging roots. */
	private static void ceiling(WorldGenLevel level, CavernZones.Zone zone, int x, int z, BlockPos.MutableBlockPos pos) {
		int top = zone.maxY();
		while (top > zone.cy() && zone.distance(x, top, z) >= 1.0) {
			top--;
		}
		if (top <= zone.cy() || !level.getBlockState(pos.set(x, top + 1, z)).isSolid()) {
			return;
		}
		long hash = Hashing.hash(zone.hash() ^ 0xCE11, x, top, z);
		double roll = Hashing.unit(hash);
		if (roll < 0.012) {
			level.setBlock(pos.set(x, top + 1, z), Blocks.SHROOMLIGHT.defaultBlockState(), 2);
		} else if (roll < 0.04) {
			level.setBlock(pos.set(x, top, z), Blocks.HANGING_ROOTS.defaultBlockState(), 2);
		} else if (roll < 0.043) {
			level.setBlock(pos.set(x, top, z), Blocks.SPORE_BLOSSOM.defaultBlockState(), 2);
		}
	}

	private static void mounds(WorldGenLevel level, CavernZones.Zone zone, int floor, int minX, int minZ, int maxX, int maxZ,
		BlockPos.MutableBlockPos pos) {
		for (int gx = Math.floorDiv(minX - 8, MOUND_CELL); gx <= Math.floorDiv(maxX + 8, MOUND_CELL); gx++) {
			for (int gz = Math.floorDiv(minZ - 8, MOUND_CELL); gz <= Math.floorDiv(maxZ + 8, MOUND_CELL); gz++) {
				long hash = Hashing.hash(zone.hash() ^ 0x40D5, gx, 0, gz);
				if (Hashing.unit(hash) >= MOUND_CHANCE) {
					continue;
				}
				int cx = gx * MOUND_CELL + 4 + (int) (CavernZones.unit(hash, 1) * (MOUND_CELL - 8));
				int cz = gz * MOUND_CELL + 4 + (int) (CavernZones.unit(hash, 2) * (MOUND_CELL - 8));
				if (across(zone, cx, cz) >= MOUND_REACH) {
					continue;
				}
				mound(level, hash, cx, floor, cz, minX, minZ, maxX, maxZ, pos);
			}
		}
	}

	/**
	 * A rock mound 9-13 across and 5-7 high, with a room inside (3x3, one block high) reached by a passage under a
	 * row of slabs (half a block high) from one side.
	 */
	private static void mound(WorldGenLevel level, long hash, int cx, int floor, int cz, int minX, int minZ, int maxX, int maxZ,
		BlockPos.MutableBlockPos pos) {
		double radius = 4.5 + CavernZones.unit(hash, 3) * 2.0;
		double height = 5.0 + CavernZones.unit(hash, 4) * 2.0;
		Direction door = Direction.from2DDataValue((int) (CavernZones.unit(hash, 5) * 4));
		int r = (int) Math.ceil(radius);
		for (int x = Math.max(cx - r, minX); x <= Math.min(cx + r, maxX); x++) {
			for (int z = Math.max(cz - r, minZ); z <= Math.min(cz + r, maxZ); z++) {
				double d = Math.hypot(x - cx, z - cz) / radius;
				d += (Hashing.unit(Hashing.hash(hash, x, 1, z)) - 0.5) * 0.15;
				if (d >= 1.0) {
					continue;
				}
				int top = floor + (int) Math.round(height * Math.sqrt(1.0 - d * d));
				for (int y = floor + 1; y <= top; y++) {
					double roll = Hashing.unit(Hashing.hash(hash, x, y, z));
					BlockState state = y == top ? (roll < 0.7 ? Blocks.MOSS_BLOCK : Blocks.MOSSY_COBBLESTONE).defaultBlockState()
						: (roll < 0.45 ? Blocks.MOSSY_COBBLESTONE : roll < 0.75 ? Blocks.COBBLESTONE : Blocks.TUFF).defaultBlockState();
					level.setBlock(pos.set(x, y, z), state, 2);
				}
				if (top >= floor + 1 && Hashing.unit(Hashing.hash(hash, x, 7, z)) < 0.3 && level.getBlockState(pos.set(x, top + 1, z)).isAir()) {
					level.setBlock(pos, Blocks.SHORT_GRASS.defaultBlockState(), 2);
				}
			}
		}
		int y = floor + 1;
		// The room.
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				set(level, cx + dx, y, cz + dz, Blocks.AIR.defaultBlockState(), minX, minZ, maxX, maxZ, pos);
				set(level, cx + dx, floor, cz + dz, Blocks.MOSS_BLOCK.defaultBlockState(), minX, minZ, maxX, maxZ, pos);
			}
		}
		set(level, cx, y, cz, Blocks.BARREL.defaultBlockState().setValue(BarrelBlock.FACING, door), minX, minZ, maxX, maxZ, pos);
		if (cx >= minX && cx <= maxX && cz >= minZ && cz <= maxZ) {
			RandomizableContainer.setBlockEntityLootTable(level, RandomSource.create(hash), new BlockPos(cx, y, cz), LOOT);
		}
		Direction side = door.getClockWise();
		set(level, cx - door.getStepX() + side.getStepX(), y, cz - door.getStepZ() + side.getStepZ(),
			Blocks.CANDLE.defaultBlockState().setValue(CandleBlock.LIT, true).setValue(CandleBlock.CANDLES, 2), minX, minZ, maxX, maxZ, pos);
		set(level, cx - door.getStepX() - side.getStepX(), y, cz - door.getStepZ() - side.getStepZ(),
			Blocks.MOSS_CARPET.defaultBlockState(), minX, minZ, maxX, maxZ, pos);
		// The passage: slabs at the top of each block from the room's edge out past the mound's edge.
		BlockState slab = Blocks.MOSSY_COBBLESTONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP);
		for (int i = 2; i <= r + 1; i++) {
			int x = cx + door.getStepX() * i;
			int z = cz + door.getStepZ() * i;
			set(level, x, y, z, slab, minX, minZ, maxX, maxZ, pos);
			set(level, x, floor, z, Blocks.MOSS_BLOCK.defaultBlockState(), minX, minZ, maxX, maxZ, pos);
		}
		// Keep plants off the ground in front of the passage so its mouth can be seen: 3 wide, 3 out.
		for (int i = r + 2; i <= r + 4; i++) {
			for (int s = -1; s <= 1; s++) {
				int x = cx + door.getStepX() * i + side.getStepX() * s;
				int z = cz + door.getStepZ() * i + side.getStepZ() * s;
				if (x < minX || x > maxX || z < minZ || z > maxZ) {
					continue;
				}
				for (int dy = 0; dy <= 1; dy++) {
					BlockState state = level.getBlockState(pos.set(x, y + dy, z));
					if (!state.isAir() && state.getFluidState().isEmpty() && !state.is(Blocks.MOSS_CARPET)
						&& state.getCollisionShape(level, pos).isEmpty()) {
						level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
					}
				}
			}
		}
	}

	private static void set(WorldGenLevel level, int x, int y, int z, BlockState state, int minX, int minZ, int maxX, int maxZ,
		BlockPos.MutableBlockPos pos) {
		if (x >= minX && x <= maxX && z >= minZ && z <= maxZ) {
			level.setBlock(pos.set(x, y, z), state, 2);
		}
	}
}
