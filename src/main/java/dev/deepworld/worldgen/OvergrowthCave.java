package dev.deepworld.worldgen;

import dev.deepworld.world.DeepWorldState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.GrowingPlantHeadBlock;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * A cave beside every hole in its overgrowth pocket: a hall and branching caves grown over with the nether's crimson
 * and the deep dark's sculk. Nylium floors with crimson roots and fungi, weeping vines and shroomlights hanging from
 * the ceiling, crimson stems grown down like roots. Sculk only round the catalysts, which breathe
 * ({@link dev.deepworld.world.Overgrowth}: their veins creep out and draw back): a heart in the middle of the hall (a
 * mass of wart and hyphae with catalysts in it and shroomlights glowing through, vines running into it from the
 * ceiling like vessels) and smaller ones spread through the cave, which beat a moment after it.
 */
public final class OvergrowthCave extends PocketCave {
	public static final String ID = "overgrowth_cave";
	/** Used for triggering; the cave sits at the hole's pocket centre (-840..-800). */
	private static final int DEPTH = -820;
	private static final BlockState[] SHELL = {Blocks.NETHER_WART_BLOCK.defaultBlockState(), Blocks.NETHER_WART_BLOCK.defaultBlockState(),
		Blocks.CRIMSON_HYPHAE.defaultBlockState(), Blocks.NETHERRACK.defaultBlockState(),
		Blocks.NETHER_WART_BLOCK.defaultBlockState(), Blocks.CRIMSON_HYPHAE.defaultBlockState()};
	private static final int BRANCHES = 4;
	/** Smaller hearts round the cave: how many at most, and how far apart (and from the big heart). */
	private static final int SMALL_HEARTS = 8;
	private static final int SMALL_SPACING = 10;
	private static final int HEART_CLEAR = 13;

	public OvergrowthCave() {
		super(ID, "overgrowth", DEPTH);
	}

	public static BlockPos near(DeepWorldState state, ChunkPos hole) {
		return PocketCave.near(state, ID, hole);
	}

	@Override
	protected int footprintRadius() {
		return 7;
	}

	@Override
	protected List<CavernField.Cavern> caverns(ChunkPos hole, Direction side, int cy, long seed) {
		Random random = new Random(seed ^ side.ordinal());
		boolean alongZ = side.getAxis() == Direction.Axis.X;
		double out = 18 + random.nextInt(5);
		double along = 24 + random.nextInt(8);
		BlockPos centre = HoleWallTunnel.out(hole, side, 3 + (int) out, cy);
		CavernField.Cavern hall = cavern(centre.getX(), cy, centre.getZ(), alongZ ? out : along, 12 + random.nextInt(4), 4, alongZ ? along : out);
		List<CavernField.Cavern> caverns = new ArrayList<>();
		caverns.add(hall);
		double away = Math.atan2(side.getStepZ(), side.getStepX());
		system(caverns, random, hall.cx(), cy - 1, hall.cz(), away, 3.0, BRANCHES, SystemShape.CAVES, hole.getMiddleBlockX(),
			hole.getMiddleBlockZ(), footprintRadius() * 16 - 6, hole.getMiddleBlockX(), hole.getMiddleBlockZ(), 14);
		return caverns;
	}

	@Override
	protected BlockState shell(long seed, int x, int y, int z) {
		return SHELL[patch(seed, x, y, z, SHELL.length)];
	}

	@Override
	protected void decorate(ServerLevel shadow, List<BlockPos> open, RandomSource random, int flags) {
		List<BlockPos> catalysts = new ArrayList<>();
		List<BlockPos> floors = new ArrayList<>();
		for (BlockPos at : open) {
			if (!shadow.getBlockState(at).isAir()) {
				continue;
			}
			if (floor(shadow, at)) {
				float roll = random.nextFloat();
				floors.add(at);
				shadow.setBlock(at.below(), Blocks.CRIMSON_NYLIUM.defaultBlockState(), flags);
				if (roll < 0.20F) {
					shadow.setBlock(at, Blocks.CRIMSON_ROOTS.defaultBlockState(), flags);
				} else if (roll < 0.24F) {
					shadow.setBlock(at, Blocks.CRIMSON_FUNGUS.defaultBlockState(), flags);
				}
			} else if (ceiling(shadow, at)) {
				float roll = random.nextFloat();
				if (roll < 0.015F) {
					shadow.setBlock(at.above(), Blocks.SHROOMLIGHT.defaultBlockState(), flags);
				} else if (roll < 0.10F) {
					// Weeping vines, 1-6 long.
					int length = 1 + random.nextInt(6);
					BlockPos.MutableBlockPos cursor = at.mutable();
					for (int i = 0; i < length; i++) {
						boolean tip = i == length - 1 || !shadow.getBlockState(cursor.below()).isAir();
						shadow.setBlock(cursor, tip ? Blocks.WEEPING_VINES.defaultBlockState().setValue(GrowingPlantHeadBlock.AGE, 25)
							: Blocks.WEEPING_VINES_PLANT.defaultBlockState(), flags);
						if (tip) {
							break;
						}
						cursor.move(Direction.DOWN);
					}
				} else if (roll < 0.12F) {
					// A crimson stem grown down from the ceiling like a root, 1-3 long.
					int length = 1 + random.nextInt(3);
					BlockPos.MutableBlockPos cursor = at.mutable();
					for (int i = 0; i < length && shadow.getBlockState(cursor).isAir(); i++, cursor.move(Direction.DOWN)) {
						shadow.setBlock(cursor, Blocks.CRIMSON_STEM.defaultBlockState(), flags);
					}
				}
			}
		}
		// The heart, where the hall is tallest (its middle), then smaller hearts spread round the cave.
		java.util.Set<Long> openSet = new java.util.HashSet<>();
		for (BlockPos at : open) {
			openSet.add(at.asLong());
		}
		BlockPos heart = null;
		int tallest = -1;
		for (BlockPos at : floors) {
			int height = 0;
			while (height < 24 && openSet.contains(at.above(height + 1).asLong())) {
				height++;
			}
			if (height > tallest || (height == tallest && heart != null && Math.floorMod(at.hashCode() ^ heart.hashCode(), 2) == 0)) {
				tallest = height;
				heart = at;
			}
		}
		if (heart != null) {
			catalysts.addAll(this.heart(shadow, heart, random, flags));
		}
		List<BlockPos> shuffled = new ArrayList<>(floors);
		java.util.Collections.shuffle(shuffled, new Random(random.nextLong()));
		List<BlockPos> small = new ArrayList<>();
		for (BlockPos at : shuffled) {
			if (small.size() >= SMALL_HEARTS) {
				break;
			}
			if (heart != null && at.closerThan(heart, HEART_CLEAR)) {
				continue;
			}
			boolean clear = true;
			for (BlockPos other : small) {
				if (at.closerThan(other, SMALL_SPACING)) {
					clear = false;
					break;
				}
			}
			BlockState here = shadow.getBlockState(at);
			if (clear && (here.isAir() || here.is(Blocks.CRIMSON_ROOTS) || here.is(Blocks.CRIMSON_FUNGUS))) {
				small.add(at);
			}
		}
		for (BlockPos at : small) {
			shadow.setBlock(at.below(), Blocks.SCULK.defaultBlockState(), flags);
			shadow.setBlock(at, Blocks.SCULK_CATALYST.defaultBlockState(), flags);
			catalysts.add(at);
		}
		// Sculk spread round each catalyst: the floor and walls within a few blocks (further round the heart).
		for (BlockPos catalyst : catalysts) {
			int r = heart != null && catalyst.closerThan(heart, 5) ? 8 + random.nextInt(2) : 4 + random.nextInt(3);
			BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
			for (int dx = -r; dx <= r; dx++) {
				for (int dy = -2; dy <= 3; dy++) {
					for (int dz = -r; dz <= r; dz++) {
						if (dx * dx + dz * dz + dy * dy * 2 > r * r || random.nextFloat() < 0.25F) {
							continue;
						}
						pos.set(catalyst.getX() + dx, catalyst.getY() + dy, catalyst.getZ() + dz);
						if (heart != null && pos.getY() >= heart.getY() && Math.abs(pos.getX() - heart.getX()) <= 4
							&& Math.abs(pos.getZ() - heart.getZ()) <= 4) {
							continue; // the heart's own skin stays flesh
						}
						BlockState state = shadow.getBlockState(pos);
						if (state.is(Blocks.CRIMSON_NYLIUM) || state.is(Blocks.NETHER_WART_BLOCK) || state.is(Blocks.NETHERRACK)
							|| state.is(Blocks.CRIMSON_HYPHAE)) {
							shadow.setBlock(pos, Blocks.SCULK.defaultBlockState(), flags);
							BlockState above = shadow.getBlockState(pos.above());
							if (above.is(Blocks.CRIMSON_ROOTS) || above.is(Blocks.CRIMSON_FUNGUS)) {
								shadow.setBlock(pos.above(), Blocks.AIR.defaultBlockState(), flags);
							}
						}
					}
				}
			}
		}
	}

	/**
	 * The heart: a mass about 7 across and 5 high of nether wart and crimson hyphae on the floor, sculk inside,
	 * shroomlights glowing through and five catalysts in its skin (on top and round the sides), with weeping vines
	 * and crimson stems running down into it from the ceiling. Returns the catalysts.
	 */
	private List<BlockPos> heart(ServerLevel shadow, BlockPos base, RandomSource random, int flags) {
		List<BlockPos> catalysts = new ArrayList<>();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		double rx = 3.3;
		double ry = 4.6;
		for (int dx = -4; dx <= 4; dx++) {
			for (int dz = -4; dz <= 4; dz++) {
				for (int dy = -1; dy <= 5; dy++) {
					double e = (dx * dx + dz * dz) / (rx * rx) + (dy + 0.5) * (dy + 0.5) / (ry * ry);
					if (e > 1.0) {
						continue;
					}
					pos.set(base.getX() + dx, base.getY() + dy, base.getZ() + dz);
					BlockState here = shadow.getBlockState(pos);
					if (!here.isAir() && !here.canBeReplaced() && dy >= 0) {
						continue;
					}
					// Skin: the outer shell of the shape.
					double outer = (dx * dx + dz * dz) / ((rx - 1.1) * (rx - 1.1)) + (dy + 0.5) * (dy + 0.5) / ((ry - 1.1) * (ry - 1.1));
					BlockState state;
					if (outer <= 1.0 || dy < 0) {
						state = Blocks.SCULK.defaultBlockState();
					} else {
						float roll = random.nextFloat();
						state = (roll < 0.55F ? Blocks.NETHER_WART_BLOCK : roll < 0.8F ? Blocks.CRIMSON_HYPHAE
							: roll < 0.92F ? Blocks.SHROOMLIGHT : Blocks.SCULK).defaultBlockState();
					}
					shadow.setBlock(pos, state, flags);
				}
			}
		}
		// Catalysts: on top, and one on each side about a third of the way up.
		int top = base.getY();
		while (top < base.getY() + 6 && !shadow.getBlockState(pos.set(base.getX(), top + 1, base.getZ())).isAir()) {
			top++;
		}
		catalysts.add(new BlockPos(base.getX(), top, base.getZ()));
		for (Direction direction : Direction.Plane.HORIZONTAL) {
			BlockPos at = base.relative(direction, 3).above(1);
			if (!shadow.getBlockState(at).isAir() && shadow.getBlockState(at.relative(direction)).isAir()) {
				catalysts.add(at);
			} else if (!shadow.getBlockState(at.relative(direction.getOpposite())).isAir()) {
				catalysts.add(at.relative(direction.getOpposite()));
			}
		}
		for (BlockPos at : catalysts) {
			shadow.setBlock(at, Blocks.SCULK_CATALYST.defaultBlockState(), flags);
		}
		// Vessels: weeping vines from the ceiling down to the heart (a long column ends in a head), and crimson
		// stems part of the way down.
		int[][] vessels = {{2, 1}, {-1, 2}, {-2, -1}, {1, -2}, {0, 3}, {3, 0}, {-3, 0}};
		for (int i = 0; i < vessels.length; i++) {
			int x = base.getX() + vessels[i][0];
			int z = base.getZ() + vessels[i][1];
			int bottom = top - 3;
			while (bottom < top + 6 && !shadow.getBlockState(pos.set(x, bottom + 1, z)).isAir()) {
				bottom++;
			}
			int ceiling = bottom + 1;
			while (ceiling < bottom + 26 && shadow.getBlockState(pos.set(x, ceiling, z)).isAir()) {
				ceiling++;
			}
			if (ceiling >= bottom + 26 || ceiling - bottom < 3) {
				continue;
			}
			if (i % 3 == 2) {
				// A crimson stem, a third to half the way down.
				int length = (ceiling - bottom) / 3 + random.nextInt(Math.max(1, (ceiling - bottom) / 6));
				for (int y = ceiling - 1; y >= ceiling - length; y--) {
					shadow.setBlock(pos.set(x, y, z), Blocks.CRIMSON_STEM.defaultBlockState(), flags);
				}
			} else {
				for (int y = ceiling - 1; y > bottom; y--) {
					shadow.setBlock(pos.set(x, y, z), y == bottom + 1
						? Blocks.WEEPING_VINES.defaultBlockState().setValue(GrowingPlantHeadBlock.AGE, 25)
						: Blocks.WEEPING_VINES_PLANT.defaultBlockState(), flags);
				}
			}
		}
		return catalysts;
	}

	/** A sculk vein state covering every face of {@code pos} that has a sturdy neighbour, or null if none. */
	public static BlockState veinFor(net.minecraft.world.level.BlockGetter level, BlockPos pos) {
		BlockState vein = Blocks.SCULK_VEIN.defaultBlockState();
		boolean any = false;
		for (Direction direction : Direction.values()) {
			BlockPos next = pos.relative(direction);
			if (level.getBlockState(next).isFaceSturdy(level, next, direction.getOpposite())) {
				vein = vein.setValue(MultifaceBlock.getFaceProperty(direction), true);
				any = true;
			}
		}
		return any ? vein : null;
	}
}
