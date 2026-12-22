package dev.deepworld.worldgen;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

/**
 * A natural-looking cave passage from an anchored structure (a hole village, the Last Village)
 * to a hole, opening in the hole wall where digging the hole reaches it.
 *
 * <p>The passage is a chain of overlapping blobs that winds sideways (up to about 6 blocks) and
 * gently up and down (2 blocks), 4 to 7 blocks wide and 3 to 6 high, with a walkable floor. Its
 * ends sit on the hole's middle line: it starts at the structure's edge and ends two blocks inside
 * the hole's footprint, so digging the hole opens it. Fluids and falling blocks next to it are
 * sealed; glow lichen grows on its walls, more of it near the mouth so it shows from the hole.
 * The shape comes from the hole and side only, so it's the same every time.
 */
public final class HoleWallTunnel {
	public static final Direction[] SIDES = {Direction.EAST, Direction.WEST, Direction.SOUTH, Direction.NORTH};
	private static final BlockState ROCK = Blocks.DEEPSLATE.defaultBlockState();

	private HoleWallTunnel() {
	}

	/** Coordinate (x for east/west, z for north/south) of the first column outside the hole on that side. */
	public static int wall(ChunkPos hole, Direction side) {
		return switch (side) {
			case EAST -> hole.getMaxBlockX() + 1;
			case WEST -> hole.getMinBlockX() - 1;
			case SOUTH -> hole.getMaxBlockZ() + 1;
			default -> hole.getMinBlockZ() - 1;
		};
	}

	/** A point on the hole's middle line, {@code distance} blocks out from the hole centre on that side. */
	public static BlockPos out(ChunkPos hole, Direction side, int distance, int y) {
		return new BlockPos(
			hole.getMiddleBlockX() + side.getStepX() * distance, y, hole.getMiddleBlockZ() + side.getStepZ() * distance
		);
	}

	/**
	 * Carves the passage from {@code start} (on the hole's middle line, out on {@code side}) to the
	 * hole, its floor starting and ending at {@code floorY}. Returns the box it changed.
	 */
	public static BoundingBox carve(ServerLevel level, ChunkPos hole, Direction side, BlockPos start, int floorY) {
		int startAlong = side.getAxis() == Direction.Axis.X ? start.getX() : start.getZ();
		int wall = wall(hole, side);
		int step = -side.getAxisDirection().getStep();
		int end = wall + step * 2; // two blocks inside the footprint
		int length = Math.abs(end - startAlong);
		RandomSource random = RandomSource.create(((long) hole.x() << 32 ^ (hole.z() & 0xFFFFFFFFL)) * 31L + side.ordinal() * 0x9E3779B97F4A7C15L);
		// Wander: two sine waves across, one up and down, and one for the width, each with its own phase.
		double sway = Math.min(6.0, 2.0 + length / 10.0);
		double f1 = 0.5 + random.nextDouble() * 0.6;
		double f2 = 1.8 + random.nextDouble() * 1.2;
		double p1 = random.nextDouble() * Math.PI * 2;
		double p2 = random.nextDouble() * Math.PI * 2;
		double g = 0.6 + random.nextDouble() * 0.8;
		double p3 = random.nextDouble() * Math.PI * 2;
		double h = 1.5 + random.nextDouble() * 1.5;
		double p4 = random.nextDouble() * Math.PI * 2;

		LongOpenHashSet carved = new LongOpenHashSet();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		BoundingBox box = new BoundingBox(start);
		for (double a = 0; a <= length; a += 0.5) {
			double t = length == 0 ? 1.0 : a / length;
			// Zero at both ends (straight into the plaza and into the hole), smooth in between.
			double envelope = smooth(Math.min(1.0, t * 4.0)) * smooth(Math.min(1.0, (1.0 - t) * 3.0));
			double across = envelope * (sway * Math.sin(Math.PI * 2 * f1 * t + p1) + 1.5 * Math.sin(Math.PI * 2 * f2 * t + p2));
			int floor = floorY + (int) Math.round(envelope * 2.0 * Math.sin(Math.PI * 2 * g * t + p3));
			double wave = 0.5 + 0.5 * Math.sin(Math.PI * 2 * h * t + p4);
			double rh = 2.0 + 1.5 * wave;
			double ry = 1.8 + 1.2 * (1.0 - wave * 0.6);
			double along = startAlong + step * a;
			double cy = floor + ry * 0.8;
			int r = (int) Math.ceil(rh);
			for (int da = -r; da <= r; da++) {
				for (int dc = -r; dc <= r; dc++) {
					int bAlong = (int) Math.floor(along) + da;
					int bAcross = (int) Math.floor(across) + dc;
					double ea = (bAlong + 0.5 - along) / rh;
					double ec = (bAcross + 0.5 - across) / rh;
					double flat = ea * ea + ec * ec;
					if (flat > 1.0) {
						continue;
					}
					for (int y = floor + 1; y <= (int) Math.ceil(cy + ry); y++) {
						double ey = (y + 0.5 - cy) / ry;
						if (flat + ey * ey > 1.0 && y > floor + 2) {
							continue;
						}
						if (flat + ey * ey > 1.15) {
							continue;
						}
						set(pos, side, bAlong, bAcross, y, hole);
						if (carved.add(pos.asLong())) {
							level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
							box.encapsulate(pos);
						}
					}
					// A floor to walk on under the lowest air.
					set(pos, side, bAlong, bAcross, floor, hole);
					if (!carved.contains(pos.asLong())) {
						BlockState below = level.getBlockState(pos);
						if (!below.isSolid() || !below.getFluidState().isEmpty()) {
							level.setBlock(pos, ROCK, 2);
						}
					}
				}
			}
		}

		// Seal fluids and falling blocks next to the passage; then glow lichen on some walls.
		BlockPos.MutableBlockPos next = new BlockPos.MutableBlockPos();
		Direction[] all = Direction.values();
		for (long packed : carved) {
			pos.set(packed);
			for (Direction d : all) {
				next.setWithOffset(pos, d);
				if (carved.contains(next.asLong())) {
					continue;
				}
				BlockState state = level.getBlockState(next);
				if (!state.getFluidState().isEmpty() || state.getBlock() instanceof FallingBlock) {
					level.setBlock(next, ROCK, 2);
				}
			}
		}
		for (long packed : carved) {
			pos.set(packed);
			int along = side.getAxis() == Direction.Axis.X ? pos.getX() : pos.getZ();
			boolean nearMouth = Math.abs(along - wall) <= 8;
			if (random.nextFloat() > (nearMouth ? 0.10F : 0.025F)) {
				continue;
			}
			BlockState lichen = null;
			for (Direction d : all) {
				next.setWithOffset(pos, d);
				if (!carved.contains(next.asLong()) && level.getBlockState(next).isFaceSturdy(level, next, d.getOpposite())) {
					lichen = (lichen == null ? Blocks.GLOW_LICHEN.defaultBlockState() : lichen).setValue(MultifaceBlock.getFaceProperty(d), true);
				}
			}
			if (lichen != null) {
				level.setBlock(pos, lichen, 2);
			}
		}
		return box;
	}

	private static double smooth(double x) {
		return x * x * (3.0 - 2.0 * x);
	}

	private static void set(BlockPos.MutableBlockPos pos, Direction side, int along, int across, int y, ChunkPos hole) {
		if (side.getAxis() == Direction.Axis.X) {
			pos.set(along, y, hole.getMiddleBlockZ() + across);
		} else {
			pos.set(hole.getMiddleBlockX() + across, y, along);
		}
	}
}
