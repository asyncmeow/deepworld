package dev.deepworld.worldgen;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.CrossCollisionBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.storage.loot.LootTable;

/**
 * What the deep villages have in common ({@link GalleryVillage} and the Last Village's {@link TownBuilder}): houses dug into a
 * cave's walls, each a room in the rock behind a front of planks with a door, windows, an eave and a lantern, some of them up
 * a flight of steps. Each chunk places only its own part ({@code chunkBB}).
 */
abstract class DugVillage {
	/** Woods and stones, and the colour of the beds. */
	record Look(Block planks, Block log, Block slab, Block stairs, Block fence, Block door, BlockState stone, BlockState paving,
		DyeColor bed, TreeFarm.Species trees, float villagerScale) {
	}

	static final Look SPRUCE = new Look(Blocks.SPRUCE_PLANKS, Blocks.SPRUCE_LOG, Blocks.SPRUCE_SLAB, Blocks.SPRUCE_STAIRS, Blocks.SPRUCE_FENCE,
		Blocks.SPRUCE_DOOR, Blocks.COBBLED_DEEPSLATE.defaultBlockState(), Blocks.DEEPSLATE_TILES.defaultBlockState(), DyeColor.BROWN, TreeFarm.Species.SPRUCE, 1.0F);
	static final Look DARK_OAK = new Look(Blocks.DARK_OAK_PLANKS, Blocks.DARK_OAK_LOG, Blocks.DARK_OAK_SLAB, Blocks.DARK_OAK_STAIRS, Blocks.DARK_OAK_FENCE,
		Blocks.DARK_OAK_DOOR, Blocks.DEEPSLATE_BRICKS.defaultBlockState(), Blocks.POLISHED_DEEPSLATE.defaultBlockState(), DyeColor.GRAY, TreeFarm.Species.DARK_OAK, 0.85F);
	static final Look BIRCH = new Look(Blocks.BIRCH_PLANKS, Blocks.STRIPPED_BIRCH_LOG, Blocks.BIRCH_SLAB, Blocks.BIRCH_STAIRS, Blocks.BIRCH_FENCE,
		Blocks.BIRCH_DOOR, Blocks.CALCITE.defaultBlockState(), Blocks.SMOOTH_QUARTZ.defaultBlockState(), DyeColor.WHITE, TreeFarm.Species.BIRCH, 0.7F);

	static final BlockState AIR = Blocks.AIR.defaultBlockState();
	static final BlockState ROCK = Blocks.DEEPSLATE.defaultBlockState();
	/** How deep the front room is, and how far back a second one reaches. */
	static final int ROOM = 4;
	static final int TWO_ROOMS = 8;
	/** How far up the raised houses are. */
	static final int RAISED = 3;

	final WorldGenLevel level;
	final BoundingBox chunkBB;
	private final long villageSeed;

	DugVillage(WorldGenLevel level, BoundingBox chunkBB, long seed) {
		this.level = level;
		this.chunkBB = chunkBB;
		this.villageSeed = seed;
	}

	/** Whether the cave itself is open here (houses and steps aside). */
	abstract boolean open(BlockPos pos);

	void set(BlockPos pos, BlockState state) {
		if (this.chunkBB.isInside(pos)) {
			this.level.setBlock(pos, state, 2);
		}
	}

	/** Makes sure a block is dry, solid rock, leaving it as it is if so. */
	void solid(BlockPos pos) {
		if (this.chunkBB.isInside(pos)) {
			BlockState state = this.level.getBlockState(pos);
			if (!state.isSolid() || !state.getFluidState().isEmpty() || state.getBlock() instanceof FallingBlock) {
				this.level.setBlock(pos, ROCK, 2);
			}
		}
	}

	double roll(int x, int y, int z) {
		return Hashing.unit(Hashing.hash(this.villageSeed, x, y, z));
	}

	static double smooth(double t) {
		double x = Math.clamp(t, 0.0, 1.0);
		return x * x * (3.0 - 2.0 * x);
	}

	static BlockState hanging() {
		return Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, true);
	}

	/** One of a path's rough paving blocks. */
	BlockState paving(int x, int y, int z) {
		double roll = this.roll(x, y, z);
		return roll < 0.35 ? Blocks.GRAVEL.defaultBlockState() : roll < 0.6 ? Blocks.COBBLESTONE.defaultBlockState()
			: roll < 0.8 ? Blocks.STONE_BRICKS.defaultBlockState() : Blocks.PACKED_MUD.defaultBlockState();
	}

	void lampPost(BlockPos ground, Look look) {
		this.set(ground.above(), look.fence.defaultBlockState());
		this.set(ground.above(2), look.fence.defaultBlockState());
		this.set(ground.above(3), Blocks.LANTERN.defaultBlockState());
	}

	void chest(BlockPos pos, Direction facing, ResourceKey<LootTable> loot) {
		this.loot(pos, Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, facing), loot);
	}

	void loot(BlockPos pos, BlockState container, ResourceKey<LootTable> loot) {
		if (this.chunkBB.isInside(pos)) {
			this.level.setBlock(pos, container, 2);
			RandomizableContainer.setBlockEntityLootTable(this.level, RandomSource.create(Hashing.hash(this.villageSeed, pos.getX(), pos.getY(), pos.getZ())), pos, loot);
		}
	}

	/**
	 * Where a house goes, and its own directions: {@code a} along the wall, {@code b} into the rock from its front wall,
	 * {@code up} from its floor. {@code half} is half its width to the middle of its side walls, {@code tall} its room's height.
	 */
	final class Plot {
		final BlockPos door;
		final Direction in;
		final Direction along;
		final int raised;
		final int depth;
		final int half;
		final int tall;
		final Look look;

		Plot(BlockPos door, Direction in, Direction along, int raised, int depth, int half, int tall, Look look) {
			this.door = door;
			this.in = in;
			this.along = along;
			this.raised = raised;
			this.depth = depth;
			this.half = half;
			this.tall = tall;
			this.look = look;
		}

		BlockPos at(int a, int up, int b) {
			return this.door.offset(this.along.getStepX() * a + this.in.getStepX() * b, up, this.along.getStepZ() * a + this.in.getStepZ() * b);
		}

		void put(int a, int up, int b, BlockState state) {
			DugVillage.this.set(this.at(a, up, b), state);
		}

		void put(int a, int up, int b, Block block) {
			this.put(a, up, b, block.defaultBlockState());
		}

		/** A block facing out of the house, if it faces any way at all. */
		void facingOut(int a, int up, int b, Block block) {
			BlockState state = block.defaultBlockState();
			this.put(a, up, b, state.hasProperty(HorizontalDirectionalBlock.FACING) ? state.setValue(HorizontalDirectionalBlock.FACING, this.out()) : state);
		}

		Direction out() {
			return this.in.getOpposite();
		}
	}

	/** Digs the room (or rooms) with its floor, and makes its walls, front and the way to it. The inside is left empty. */
	void dig(Plot plot) {
		int back = plot.depth + 1;
		// The room, its floor, and rock all round (the front stands proud of the cave wall in places).
		for (int a = -plot.half; a <= plot.half; a++) {
			for (int b = 0; b <= back; b++) {
				boolean wall = Math.abs(a) == plot.half || b == back;
				for (int up = -1; up <= plot.tall + 2; up++) {
					if (wall || up < 0 || up > plot.tall) {
						this.solid(plot.at(a, up, b));
					} else {
						plot.put(a, up, b, up == 0 ? plot.look.planks.defaultBlockState() : AIR);
					}
				}
			}
			// Down to the cave's floor under a raised or overhanging front.
			for (int up = -2; up >= -RAISED - 3; up--) {
				this.solid(plot.at(a, up, 0));
				this.solid(plot.at(a, up, 1));
			}
		}
		this.front(plot);
		this.approach(plot);
	}

	/** The wall between the two rooms of a small house, with a doorway in the middle. */
	void partition(Plot plot) {
		for (int a = -2; a <= 2; a++) {
			for (int up = 1; up <= 3; up++) {
				if (a != 0 || up == 3) {
					plot.put(a, up, ROOM + 1, plot.look.planks);
				}
			}
		}
	}

	void front(Plot plot) {
		boolean alongX = plot.along.getAxis() == Direction.Axis.X;
		BlockState pane = Blocks.GLASS_PANE.defaultBlockState()
			.setValue(alongX ? CrossCollisionBlock.EAST : CrossCollisionBlock.NORTH, true)
			.setValue(alongX ? CrossCollisionBlock.WEST : CrossCollisionBlock.SOUTH, true);
		BlockState beam = plot.look.log.defaultBlockState().setValue(RotatedPillarBlock.AXIS, plot.along.getAxis());
		for (int a = -plot.half; a <= plot.half; a++) {
			plot.put(a, 0, 0, plot.look.stone);
			for (int up = 1; up <= plot.tall; up++) {
				plot.put(a, up, 0, Math.abs(a) == plot.half ? plot.look.log.defaultBlockState() : up == 1 ? plot.look.stone
					: up < plot.tall && a != 0 && a % 2 == 0 ? pane : plot.look.planks.defaultBlockState());
			}
			plot.put(a, plot.tall + 1, 0, beam);
		}
		BlockState door = plot.look.door.defaultBlockState().setValue(DoorBlock.FACING, plot.in);
		plot.put(0, 1, 0, door.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER));
		plot.put(0, 2, 0, door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
	}

	/** Clears the way to the front, with an eave and a lantern over it, and a landing and steps if the house is raised. */
	void approach(Plot plot) {
		boolean raised = plot.raised > 0;
		for (int a = -plot.half; a <= (raised ? 6 : plot.half); a++) {
			int ground = raised ? -Math.clamp(a - 3, 0, RAISED) : 0;
			for (int b = -1; b >= -7; b--) {
				// Until it's out in the open cave.
				if (b < -2 && this.open(plot.at(a, 2, b)) && this.open(plot.at(a, 1, b))) {
					break;
				}
				for (int up = ground + 1; up <= plot.tall + 1; up++) {
					plot.put(a, up, b, AIR);
				}
				if (b >= -2 || !raised) {
					this.solid(plot.at(a, ground, b));
					this.solid(plot.at(a, ground - 1, b));
				}
			}
		}
		for (int a = 1 - plot.half; a <= plot.half - 1; a++) {
			plot.put(a, plot.tall + 1, -1, plot.look.slab);
		}
		plot.put(1, plot.tall, -1, hanging());
		if (!raised) {
			return;
		}
		BlockState rail = plot.look.fence.defaultBlockState()
			.setValue(plot.along.getAxis() == Direction.Axis.X ? CrossCollisionBlock.EAST : CrossCollisionBlock.NORTH, true)
			.setValue(plot.along.getAxis() == Direction.Axis.X ? CrossCollisionBlock.WEST : CrossCollisionBlock.SOUTH, true);
		for (int a = -3; a <= 3; a++) {
			plot.put(a, 0, -1, plot.look.planks);
			plot.put(a, 0, -2, plot.look.planks);
			plot.put(a, 1, -2, rail);
			for (int up = -1; up >= -RAISED - 1; up--) {
				this.solid(plot.at(a, up, -1));
				if (Math.abs(a) == 3) {
					plot.put(a, up, -2, plot.look.log);
				} else {
					this.solid(plot.at(a, up, -2));
				}
			}
		}
		BlockState step = plot.look.stairs.defaultBlockState().setValue(StairBlock.FACING, plot.along.getOpposite());
		for (int i = 0; i < RAISED; i++) {
			for (int b = -2; b <= -1; b++) {
				plot.put(4 + i, -i, b, step);
				for (int up = -i - 1; up >= -RAISED - 1; up--) {
					this.solid(plot.at(4 + i, up, b));
				}
			}
		}
	}

	void bed(Plot plot, int a, int back) {
		BlockState bed = Blocks.BED.pick(plot.look.bed).defaultBlockState().setValue(BedBlock.FACING, plot.in);
		plot.put(a, 1, back - 1, bed.setValue(BedBlock.PART, BedPart.FOOT));
		plot.put(a, 1, back, bed.setValue(BedBlock.PART, BedPart.HEAD));
	}
}
