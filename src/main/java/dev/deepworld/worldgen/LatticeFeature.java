package dev.deepworld.worldgen;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.Feature;

import java.util.List;

/**
 * {@code deepworld:lattice}: the lattice ({@link LatticeZones}). Once per chunk, first of all features: hollows
 * the chunk's part of each zone (water below the pool line, air above, so no aquifer leaks in) and fills
 * open space in the shell round it (so neighbouring caverns don't open into it), then lays the
 * beams that cross the chunk: 3x3 blackstone, mostly polished bricks, with glow lichen on their sides and
 * undersides. Every block is a function of position, so each chunk builds its own part on its own.
 */
public record LatticeFeature() implements Feature {
	public static final MapCodec<LatticeFeature> CODEC = MapCodec.unit(LatticeFeature::new);
	private static final double LICHEN = 0.1;
	private static final Direction[] LICHEN_SIDES = {Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};

	@Override
	public MapCodec<LatticeFeature> codec() {
		return CODEC;
	}

	@Override
	public boolean place(WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos origin) {
		int minX = origin.getX() & ~15;
		int minZ = origin.getZ() & ~15;
		int maxX = minX + 15;
		int maxZ = minZ + 15;
		List<LatticeZones.Zone> zones = LatticeZones.near(minX, level.getMinY(), minZ, maxX, level.getMaxY(), maxZ);
		if (zones.isEmpty()) {
			return false;
		}
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		BlockState air = Blocks.AIR.defaultBlockState();
		BlockState water = Blocks.WATER.defaultBlockState();
		for (LatticeZones.Zone zone : zones) {
			// In a showcase's open space: no pool (it would pour out) and no shell (nothing to wall off).
			boolean open = Showcase.holdsZone(zone.cx(), zone.cy(), zone.cz());
			int pool = open ? Integer.MIN_VALUE : zone.poolTop();
			for (int x = minX; x <= maxX; x++) {
				for (int z = minZ; z <= maxZ; z++) {
					for (int y = Math.max(zone.minY(), level.getMinY() + 1); y <= zone.maxY(); y++) {
						double distance = zone.distance(x, y, z);
						if (distance < 1.0) {
							level.setBlock(pos.set(x, y, z), y < pool ? water : air, 2);
						} else if (distance < LatticeZones.SHELL && !open) {
							BlockState state = level.getBlockState(pos.set(x, y, z));
							if (state.isAir() || !state.getFluidState().isEmpty()) {
								level.setBlock(pos, shell(zone, x, y, z), 2);
							}
						}
					}
				}
			}
		}
		for (LatticeZones.Zone zone : zones) {
			beams(level, zone, minX, minZ, maxX, maxZ, pos);
		}
		return true;
	}

	private static void beams(WorldGenLevel level, LatticeZones.Zone zone, int minX, int minZ, int maxX, int maxZ, BlockPos.MutableBlockPos pos) {
		int sx = LatticeZones.SPACING_XZ;
		int sy = LatticeZones.SPACING_Y;
		int i0 = Math.floorDiv(minX - 2 - zone.cx(), sx) - 1;
		int i1 = Math.floorDiv(maxX + 2 - zone.cx(), sx) + 1;
		int k0 = Math.floorDiv(minZ - 2 - zone.cz(), sx) - 1;
		int k1 = Math.floorDiv(maxZ + 2 - zone.cz(), sx) + 1;
		int j0 = Math.floorDiv(zone.minY() - zone.cy(), sy) - 1;
		int j1 = Math.floorDiv(zone.maxY() - zone.cy(), sy) + 1;
		for (int i = i0; i <= i1; i++) {
			for (int j = j0; j <= j1; j++) {
				for (int k = k0; k <= k1; k++) {
					for (Direction.Axis axis : Direction.Axis.values()) {
						if (!zone.beam(i, j, k, axis)) {
							continue;
						}
						int nx = zone.cx() + i * sx;
						int ny = zone.cy() + j * sy;
						int nz = zone.cz() + k * sx;
						int x1 = nx + 1 + (axis == Direction.Axis.X ? sx : 0);
						int y1 = ny + 1 + (axis == Direction.Axis.Y ? sy : 0);
						int z1 = nz + 1 + (axis == Direction.Axis.Z ? sx : 0);
						beam(level, zone, nx - 1, ny - 1, nz - 1, x1, y1, z1, minX, minZ, maxX, maxZ, pos);
					}
				}
			}
		}
	}

	/** One beam, the box {@code x0..x1, y0..y1, z0..z1}: its blocks in this chunk, then lichen beside it in this chunk. */
	private static void beam(WorldGenLevel level, LatticeZones.Zone zone, int x0, int y0, int z0, int x1, int y1, int z1,
		int minX, int minZ, int maxX, int maxZ, BlockPos.MutableBlockPos pos) {
		if (x1 + 1 < minX || x0 - 1 > maxX || z1 + 1 < minZ || z0 - 1 > maxZ) {
			return;
		}
		for (int x = Math.max(x0, minX); x <= Math.min(x1, maxX); x++) {
			for (int z = Math.max(z0, minZ); z <= Math.min(z1, maxZ); z++) {
				for (int y = y0; y <= y1; y++) {
					level.setBlock(pos.set(x, y, z), material(zone, x, y, z), 2);
				}
			}
		}
		for (Direction side : LICHEN_SIDES) {
			// The layer of blocks just outside this face of the beam.
			int fx0 = side == Direction.EAST ? x1 + 1 : side == Direction.WEST ? x0 - 1 : x0;
			int fx1 = side == Direction.EAST ? x1 + 1 : side == Direction.WEST ? x0 - 1 : x1;
			int fz0 = side == Direction.SOUTH ? z1 + 1 : side == Direction.NORTH ? z0 - 1 : z0;
			int fz1 = side == Direction.SOUTH ? z1 + 1 : side == Direction.NORTH ? z0 - 1 : z1;
			int fy0 = side == Direction.DOWN ? y0 - 1 : y0;
			int fy1 = side == Direction.DOWN ? y0 - 1 : y1;
			BlockState lichen = Blocks.GLOW_LICHEN.defaultBlockState().setValue(MultifaceBlock.getFaceProperty(side.getOpposite()), true);
			for (int x = Math.max(fx0, minX); x <= Math.min(fx1, maxX); x++) {
				for (int z = Math.max(fz0, minZ); z <= Math.min(fz1, maxZ); z++) {
					for (int y = fy0; y <= fy1; y++) {
						if (Hashing.unit(Hashing.hash(zone.hash() ^ 0x11C4, x, y * 7 + side.ordinal(), z)) < LICHEN
							&& level.getBlockState(pos.set(x, y, z)).isAir()) {
							level.setBlock(pos, lichen, 2);
						}
					}
				}
			}
		}
	}

	/** What fills open space in the shell: dark rock, so it reads as the void's wall. */
	private static BlockState shell(LatticeZones.Zone zone, int x, int y, int z) {
		double roll = Hashing.unit(Hashing.hash(zone.hash() ^ 0x5E11, x, y, z));
		return (roll < 0.7 ? Blocks.DEEPSLATE : roll < 0.9 ? Blocks.TUFF : Blocks.SMOOTH_BASALT).defaultBlockState();
	}

	private static BlockState material(LatticeZones.Zone zone, int x, int y, int z) {
		double roll = Hashing.unit(Hashing.hash(zone.hash() ^ 0xB1AC, x, y, z));
		return (roll < 0.62 ? Blocks.POLISHED_BLACKSTONE_BRICKS : roll < 0.8 ? Blocks.CRACKED_POLISHED_BLACKSTONE_BRICKS
			: roll < 0.97 ? Blocks.POLISHED_BLACKSTONE : roll < 0.995 ? Blocks.BLACKSTONE : Blocks.GILDED_BLACKSTONE).defaultBlockState();
	}
}
