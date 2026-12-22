package dev.deepworld.worldgen;

import dev.deepworld.world.DeepWorldState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * A cave beside every hole in its snowfall caves pocket: snow and ice where no weather ever reached.
 * A large cavern with smaller caves branching off it; its floor is patches of powder snow (sink in,
 * freeze) with paths of packed ice winding between them and drifts of snow elsewhere, icicles hang
 * from the ceiling, and the biome's white ash drifts down like snowfall. Walls mostly snow.
 */
public final class SnowCave extends PocketCave {
	public static final String ID = "snow_cave";
	/** Used for triggering; the cave sits at the hole's pocket centre (-380..-340). */
	private static final int DEPTH = -360;
	private static final BlockState[] SHELL = {Blocks.SNOW_BLOCK.defaultBlockState(), Blocks.SNOW_BLOCK.defaultBlockState(),
		Blocks.SNOW_BLOCK.defaultBlockState(), Blocks.SNOW_BLOCK.defaultBlockState(), Blocks.SNOW_BLOCK.defaultBlockState(),
		Blocks.PACKED_ICE.defaultBlockState(), Blocks.CALCITE.defaultBlockState(), Blocks.PACKED_ICE.defaultBlockState()};
	/** Floor patches: the noise's cell size, and its bands (powder snow above, an ice path along the edge). */
	private static final int PATCH_CELL = 7;
	private static final double POWDER = 0.46;
	private static final double PATH = 0.06;
	private static final int BRANCHES = 5;
	/** Solid blocks kept under the floor (the floor block itself and this many more). */
	private static final int FLOOR_DEPTH = 4;

	public SnowCave() {
		super(ID, "snowfall_caves", DEPTH);
	}

	public static BlockPos near(DeepWorldState state, ChunkPos hole) {
		return PocketCave.near(state, ID, hole);
	}

	@Override
	protected int footprintRadius() {
		return 8;
	}

	@Override
	protected List<CavernField.Cavern> caverns(ChunkPos hole, Direction side, int cy, long seed) {
		Random random = new Random(seed ^ side.ordinal());
		boolean alongZ = side.getAxis() == Direction.Axis.X;
		// The cavern: its near end reaches into the hole's footprint, so digging the hole opens it.
		double out = 22 + random.nextInt(5);
		double along = 30 + random.nextInt(9);
		BlockPos centre = HoleWallTunnel.out(hole, side, 3 + (int) out, cy);
		CavernField.Cavern hall = cavern(centre.getX(), cy, centre.getZ(), alongZ ? out : along, 14 + random.nextInt(4), 4, alongZ ? along : out);
		List<CavernField.Cavern> caverns = new ArrayList<>();
		caverns.add(hall);
		// Caves branching off it, any way but back toward the hole: winding tunnels with rooms, branching again.
		double away = Math.atan2(side.getStepZ(), side.getStepX());
		system(caverns, random, hall.cx(), cy - 1, hall.cz(), away, 3.4, BRANCHES, SystemShape.CAVES, hole.getMiddleBlockX(),
			hole.getMiddleBlockZ(), footprintRadius() * 16 - 6, hole.getMiddleBlockX(), hole.getMiddleBlockZ(), 14);
		return caverns;
	}

	@Override
	protected BlockState shell(long seed, int x, int y, int z) {
		return SHELL[patch(seed, x, y, z, SHELL.length)];
	}

	/** Smooth 2D value noise in 0..1 over the floor. */
	private static double floorNoise(long seed, int x, int z) {
		int gx = Math.floorDiv(x, PATCH_CELL);
		int gz = Math.floorDiv(z, PATCH_CELL);
		double fx = (x - gx * PATCH_CELL) / (double) PATCH_CELL;
		double fz = (z - gz * PATCH_CELL) / (double) PATCH_CELL;
		fx = fx * fx * (3 - 2 * fx);
		fz = fz * fz * (3 - 2 * fz);
		double a = Hashing.unit(Hashing.hash(seed, gx, 0, gz));
		double b = Hashing.unit(Hashing.hash(seed, gx + 1, 0, gz));
		double c = Hashing.unit(Hashing.hash(seed, gx, 0, gz + 1));
		double d = Hashing.unit(Hashing.hash(seed, gx + 1, 0, gz + 1));
		return (a + (b - a) * fx) + ((c + (d - c) * fx) - (a + (b - a) * fx)) * fz;
	}

	@Override
	protected void decorate(ServerLevel shadow, List<BlockPos> open, RandomSource random, int flags) {
		long seed = random.nextLong();
		// The floor can run over an older cave just below, leaving a crust a block or two thick (you'd fall through
		// the powder snow): fill open space under the floor, FLOOR_DEPTH deep, except the cave's own spaces.
		java.util.Set<BlockPos> own = new java.util.HashSet<>(open);
		for (BlockPos at : open) {
			if (!shadow.getBlockState(at).isAir() || !floor(shadow, at)) {
				continue;
			}
			BlockPos.MutableBlockPos below = at.mutable().move(Direction.DOWN, 2);
			for (int i = 0; i < FLOOR_DEPTH; i++, below.move(Direction.DOWN)) {
				if (!own.contains(below) && !shadow.getBlockState(below).isSolid()) {
					shadow.setBlock(below, i == 0 ? Blocks.PACKED_ICE.defaultBlockState() : shell(seed, below.getX(), below.getY(), below.getZ()), flags);
				}
			}
		}
		for (BlockPos at : open) {
			if (!shadow.getBlockState(at).isAir()) {
				continue;
			}
			if (floor(shadow, at)) {
				double n = floorNoise(seed, at.getX(), at.getZ());
				if (Math.abs(n - POWDER + PATH) < PATH) {
					// The ice path, just outside each powder patch.
					shadow.setBlock(at.below(), Blocks.PACKED_ICE.defaultBlockState(), flags);
				} else if (n >= POWDER) {
					// Powder snow: one block deep, sinks you to the knees.
					shadow.setBlock(at.below(), Blocks.POWDER_SNOW.defaultBlockState(), flags);
				} else {
					shadow.setBlock(at.below(), Blocks.SNOW_BLOCK.defaultBlockState(), flags);
					if (random.nextFloat() < 0.6F) {
						shadow.setBlock(at, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 1 + random.nextInt(3)), flags);
					}
				}
			} else if (ceiling(shadow, at) && random.nextFloat() < 0.06F) {
				// An icicle, 1-4 long (packed ice: plain ice melts by a torch).
				int length = 1 + random.nextInt(4);
				BlockPos.MutableBlockPos cursor = at.mutable();
				for (int i = 0; i < length && shadow.getBlockState(cursor).isAir(); i++) {
					shadow.setBlock(cursor, Blocks.PACKED_ICE.defaultBlockState(), flags);
					cursor.move(Direction.DOWN);
				}
			}
		}
	}
}
