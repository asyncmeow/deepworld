package dev.deepworld.worldgen;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CrossCollisionBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SaplingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/**
 * Where the deep villages' wood comes from: a fenced plot of dirt under lanterns, two rows of trees at every stage
 * (grown, saplings, a stump), with a log pile, a composter and a barrel of saplings beside it. It really grows: the
 * lanterns light every sapling, and dark oak is planted two by two. Placed a chunk at a time, like the villages.
 */
final class TreeFarm {
	enum Species {
		SPRUCE(Blocks.SPRUCE_LOG, Blocks.SPRUCE_LEAVES, Blocks.SPRUCE_SAPLING, Blocks.SPRUCE_FENCE, Blocks.SPRUCE_FENCE_GATE),
		BIRCH(Blocks.BIRCH_LOG, Blocks.BIRCH_LEAVES, Blocks.BIRCH_SAPLING, Blocks.BIRCH_FENCE, Blocks.BIRCH_FENCE_GATE),
		DARK_OAK(Blocks.DARK_OAK_LOG, Blocks.DARK_OAK_LEAVES, Blocks.DARK_OAK_SAPLING, Blocks.DARK_OAK_FENCE, Blocks.DARK_OAK_FENCE_GATE);

		private final Block log;
		private final Block leaves;
		private final Block sapling;
		private final Block fence;
		private final Block gate;

		Species(Block log, Block leaves, Block sapling, Block fence, Block gate) {
			this.log = log;
			this.leaves = leaves;
			this.sapling = sapling;
			this.fence = fence;
			this.gate = gate;
		}
	}

	/** Between one tree and the next along a row. */
	private static final int SPACING = 4;
	/** Half the plot across (to its fence). */
	static final int ACROSS = 4;
	private static final int GROWN = 0;
	private static final int SAPLING = 1;
	private static final int STUMP = 2;
	private static final int[] STAGES = {GROWN, GROWN, SAPLING, SAPLING, STUMP, GROWN};
	private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

	private final WorldGenLevel level;
	private final BoundingBox chunkBB;
	/** The plot's middle, at its floor. */
	private final BlockPos middle;
	private final Direction dir;
	private final Direction gateSide;
	private final int along;
	private final long seed;

	private TreeFarm(WorldGenLevel level, BoundingBox chunkBB, BlockPos middle, Direction dir, Direction gateSide, int perRow, long seed) {
		this.level = level;
		this.chunkBB = chunkBB;
		this.middle = middle;
		this.dir = dir;
		this.gateSide = gateSide;
		this.along = along(perRow);
		this.seed = seed;
	}

	/** Half the plot along its rows (to its fence), for this many trees a row. */
	static int along(int perRow) {
		return (perRow - 1) * SPACING / 2 + 3;
	}

	/** Builds a farm of two rows along {@code dir}, its gate and way in on {@code gateSide}. Species take turns. */
	static void build(WorldGenLevel level, BoundingBox chunkBB, BlockPos middle, Direction dir, Direction gateSide, int perRow, long seed, Species... species) {
		TreeFarm farm = new TreeFarm(level, chunkBB, middle, dir, gateSide, perRow, seed);
		farm.plot(species[0]);
		int turn = (int) Math.floorMod(seed, (long) STAGES.length);
		for (int row = 0; row < 2; row++) {
			for (int i = 0; i < perRow; i++) {
				int tree = row * perRow + i;
				farm.tree(-(perRow - 1) * SPACING / 2 + i * SPACING, row == 0 ? -2 : 1, species[tree % species.length],
					STAGES[(tree + turn) % STAGES.length], Hashing.hash(seed, tree, 0, 1));
			}
		}
		farm.woodpile(species[0]);
	}

	private BlockPos at(int s, int up, int q) {
		return this.middle.offset(this.dir.getStepX() * s + this.gateSide.getStepX() * q, up, this.dir.getStepZ() * s + this.gateSide.getStepZ() * q);
	}

	private void set(BlockPos pos, BlockState state) {
		if (this.chunkBB.isInside(pos)) {
			this.level.setBlock(pos, state, QUIET);
		}
	}

	private void plot(Species wood) {
		for (int s = -this.along; s <= this.along; s++) {
			for (int q = -ACROSS; q <= ACROSS; q++) {
				BlockPos ground = this.at(s, 0, q);
				CaveVillagePiece.foundation(this.level, this.chunkBB, ground, Blocks.DIRT.defaultBlockState());
				double roll = Hashing.unit(Hashing.hash(this.seed, ground.getX(), ground.getY(), ground.getZ()));
				this.set(ground, (roll < 0.6 ? Blocks.DIRT : roll < 0.85 ? Blocks.PODZOL : Blocks.COARSE_DIRT).defaultBlockState());
				boolean end = Math.abs(s) == this.along;
				boolean edge = Math.abs(q) == ACROSS;
				for (int up = 1; up <= 4; up++) {
					this.set(this.at(s, up, q), Blocks.AIR.defaultBlockState());
				}
				if (!end && !edge) {
					continue;
				}
				if (s == 0 && q == ACROSS) {
					this.set(this.at(s, 1, q), wood.gate.defaultBlockState().setValue(FenceGateBlock.FACING, this.gateSide));
					continue;
				}
				BlockState fence = wood.fence.defaultBlockState();
				if (edge) {
					fence = s > -this.along ? join(fence, this.dir.getOpposite()) : fence;
					fence = s < this.along ? join(fence, this.dir) : fence;
				}
				if (end) {
					fence = q > -ACROSS ? join(fence, this.gateSide.getOpposite()) : fence;
					fence = q < ACROSS ? join(fence, this.gateSide) : fence;
				}
				this.set(this.at(s, 1, q), fence);
				// A lantern at least every five blocks along the fence, so the whole plot is bright enough to grow.
				if (end && edge || end && q == 0 || edge && Math.floorMod(s, 4) == 2) {
					this.set(this.at(s, 2, q), Blocks.LANTERN.defaultBlockState());
				}
			}
		}
	}

	private static BlockState join(BlockState fence, Direction toward) {
		return fence.setValue(switch (toward) {
			case NORTH -> CrossCollisionBlock.NORTH;
			case SOUTH -> CrossCollisionBlock.SOUTH;
			case EAST -> CrossCollisionBlock.EAST;
			default -> CrossCollisionBlock.WEST;
		}, true);
	}

	private void tree(int s, int q, Species species, int stage, long treeSeed) {
		int thick = species == Species.DARK_OAK ? 2 : 1;
		int tall = stage == STUMP ? 1 : stage == SAPLING ? 0 : (species == Species.SPRUCE ? 7 : 5) + (int) Math.floorMod(treeSeed, 2L);
		for (int ds = 0; ds < thick; ds++) {
			for (int dq = 0; dq < thick; dq++) {
				if (stage != SAPLING) {
					this.set(this.at(s + ds, 0, q + dq), Blocks.DIRT.defaultBlockState());
				}
				for (int up = 1; up <= tall; up++) {
					this.set(this.at(s + ds, up, q + dq), species.log.defaultBlockState());
				}
				if (stage == SAPLING) {
					this.set(this.at(s + ds, 1, q + dq), species.sapling.defaultBlockState().setValue(SaplingBlock.STAGE, (int) Math.floorMod(treeSeed, 2L)));
				}
			}
		}
		if (stage != GROWN) {
			return;
		}
		for (int up = 2; up <= tall + 1; up++) {
			// Spruce: skirts of leaves, narrower toward the tip. The others: a round crown on top.
			int fromTop = tall + 1 - up;
			double radius = species == Species.SPRUCE ? (fromTop == 0 ? 0.5 : fromTop % 2 == 1 ? 1.2 : up < 3 ? 0.0 : 2.3)
				: fromTop == 0 ? 1.5 : fromTop < 4 ? 2.4 : 0.0;
			if (radius == 0.0) {
				continue;
			}
			int reach = (int) Math.ceil(radius);
			for (int ds = -reach; ds < thick + reach; ds++) {
				for (int dq = -reach; dq < thick + reach; dq++) {
					int outS = Math.max(Math.max(-ds, ds - thick + 1), 0);
					int outQ = Math.max(Math.max(-dq, dq - thick + 1), 0);
					if (outS * outS + outQ * outQ > radius * radius || outS + outQ == 0 && up <= tall) {
						continue;
					}
					BlockPos pos = this.at(s + ds, up, q + dq);
					if (this.chunkBB.isInside(pos) && this.level.getBlockState(pos).isAir()) {
						this.set(pos, species.leaves.defaultBlockState()
							.setValue(LeavesBlock.DISTANCE, Math.clamp(outS + outQ + Math.max(0, up - tall), 1, 6)));
					}
				}
			}
		}
	}

	/** Behind the plot: cut logs, a composter, and a barrel with an old axe and saplings to replant. */
	private void woodpile(Species wood) {
		int q = -ACROSS - 1;
		BlockState log = wood.log.defaultBlockState().setValue(RotatedPillarBlock.AXIS, this.gateSide.getAxis());
		for (int s = -2; s <= 2; s++) {
			BlockPos ground = this.at(s, 0, q);
			CaveVillagePiece.foundation(this.level, this.chunkBB, ground, Blocks.DEEPSLATE.defaultBlockState());
			this.set(ground, Blocks.COARSE_DIRT.defaultBlockState());
			for (int up = 1; up <= 3; up++) {
				this.set(this.at(s, up, q), Blocks.AIR.defaultBlockState());
			}
		}
		this.set(this.at(-2, 1, q), log);
		this.set(this.at(-1, 1, q), log);
		this.set(this.at(0, 1, q), log);
		this.set(this.at(-1, 2, q), log);
		this.set(this.at(1, 1, q), Blocks.COMPOSTER.defaultBlockState());
		BlockPos barrel = this.at(2, 1, q);
		if (this.chunkBB.isInside(barrel)) {
			this.level.setBlock(barrel, Blocks.BARREL.defaultBlockState(), Block.UPDATE_CLIENTS);
			if (this.level.getBlockEntity(barrel) instanceof Container container) {
				ItemStack axe = new ItemStack(Items.IRON_AXE);
				axe.setDamageValue(axe.getMaxDamage() / 2);
				container.setItem(3, axe);
				container.setItem(11, new ItemStack(wood.sapling, 5));
				container.setItem(15, new ItemStack(Items.BONE_MEAL, 6));
			}
		}
	}
}
