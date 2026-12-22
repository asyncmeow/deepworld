package dev.deepworld.worldgen;

import dev.deepworld.world.DeepWorldState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

/**
 * A cave beside every hole in its root seam pocket: tree roots far deeper than any tree. Its shell
 * is rooted dirt, mud and deepslate, hanging roots and mangrove root tangles hang from its ceiling,
 * and muddy roots cover parts of its floor.
 */
public final class RootCave extends PocketCave {
	public static final String ID = "root_cave";
	/** Used for triggering; the cave itself sits at the hole's pocket centre (-260..-200). */
	private static final int DEPTH = -230;
	private static final double RADIUS_ALONG = 14.0;
	private static final double RADIUS_OUT = 10.0;
	private static final double RADIUS_UP = 7.0;
	private static final double RADIUS_DOWN = 3.0;
	private static final int OVERLAP = 5;
	private static final BlockState[] SHELL = {Blocks.ROOTED_DIRT.defaultBlockState(), Blocks.ROOTED_DIRT.defaultBlockState(),
		Blocks.DEEPSLATE.defaultBlockState(), Blocks.MUD.defaultBlockState(), Blocks.PACKED_MUD.defaultBlockState(), Blocks.COARSE_DIRT.defaultBlockState()};

	public RootCave() {
		super(ID, "root_seam", DEPTH);
	}

	public static BlockPos near(DeepWorldState state, ChunkPos hole) {
		return PocketCave.near(state, ID, hole);
	}

	@Override
	protected List<CavernField.Cavern> caverns(ChunkPos hole, Direction side, int cy, long seed) {
		boolean alongZ = side.getAxis() == Direction.Axis.X;
		BlockPos centre = HoleWallTunnel.out(hole, side, 8 - OVERLAP + (int) RADIUS_OUT, cy);
		List<CavernField.Cavern> caverns = new java.util.ArrayList<>();
		// The first room, reaching into the hole's footprint so digging the hole opens it, then a cave system off it.
		caverns.add(cavern(centre.getX(), cy, centre.getZ(), alongZ ? RADIUS_OUT : RADIUS_ALONG, RADIUS_UP, RADIUS_DOWN,
			alongZ ? RADIUS_ALONG : RADIUS_OUT));
		java.util.Random random = new java.util.Random(seed ^ side.ordinal());
		BlockPos far = HoleWallTunnel.out(hole, side, 8 - OVERLAP + (int) (RADIUS_OUT * 1.6), cy);
		system(caverns, random, far.getX(), cy - 1, far.getZ(), Math.atan2(side.getStepZ(), side.getStepX()), 2.6, 4,
			SystemShape.CAVES, hole.getMiddleBlockX(), hole.getMiddleBlockZ(), footprintRadius() * 16 - 6,
			hole.getMiddleBlockX(), hole.getMiddleBlockZ(), 16);
		return caverns;
	}

	@Override
	protected int footprintRadius() {
		return 6;
	}

	@Override
	protected BlockState shell(long seed, int x, int y, int z) {
		return SHELL[patch(seed, x, y, z, SHELL.length)];
	}

	@Override
	protected void decorate(ServerLevel shadow, List<BlockPos> open, RandomSource random, int flags) {
		for (BlockPos at : open) {
			if (!shadow.getBlockState(at).isAir()) {
				continue;
			}
			if (ceiling(shadow, at)) {
				float roll = random.nextFloat();
				if (roll < 0.07F) {
					// A tangle of mangrove roots, 2-6 long.
					int length = 2 + random.nextInt(5);
					BlockPos.MutableBlockPos cursor = at.mutable();
					for (int i = 0; i < length && shadow.getBlockState(cursor).isAir(); i++) {
						shadow.setBlock(cursor, Blocks.MANGROVE_ROOTS.defaultBlockState(), flags);
						cursor.move(Direction.DOWN);
					}
				} else if (roll < 0.45F) {
					shadow.setBlock(at, Blocks.HANGING_ROOTS.defaultBlockState(), flags);
				} else if (roll < 0.48F) {
					shadow.setBlock(at, Blocks.GLOW_LICHEN.defaultBlockState().setValue(MultifaceBlock.getFaceProperty(Direction.UP), true), flags);
				}
			} else if (floor(shadow, at) && random.nextFloat() < 0.12F) {
				shadow.setBlock(at.below(), Blocks.MUDDY_MANGROVE_ROOTS.defaultBlockState(), flags);
			}
		}
	}
}
