package dev.deepworld.worldgen;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.CopperGolemStatueBlock;
import net.minecraft.world.level.block.FurnaceBlock;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

import java.util.List;

/**
 * The two rooms off the lift's top station, long disused but in one piece, for players to take over. On one side a store
 * that copper golems sorted: a copper chest to put things in, rows of ordinary chests, and the golems, oxidised to statues
 * (scraping them with an axe wakes them). On the other a bulk smelter: a bank of furnaces and one of blast furnaces, each
 * with one chest for what's to be smelted, one for fuel and one it all ends up in. One bank has lost a hopper.
 *
 * <p>Places are {@code along} the station's side from the shaft's middle, {@code across} it (positive is the store's side),
 * and {@code up} from the floor's top.
 */
final class LiftWorkshops {
	/** The rooms: from here to here along, and across to each side (inside the walls; the first wall is the station's). */
	private static final int FROM = 1;
	private static final int TO = 11;
	private static final int NEAR = 5;
	private static final int FAR = 15;
	private static final int HIGH = 5;
	/** Furnaces in a bank, and where along a bank's length ({@code across}) the first is. */
	private static final int FURNACES = 5;
	private static final int FIRST = 8;
	private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

	private final ServerLevel shadow;
	private final BlockPos shaft;
	private final Direction side;
	private final long seed;

	LiftWorkshops(ServerLevel shadow, BlockPos shaft, Direction side, long seed) {
		this.shadow = shadow;
		this.shaft = shaft;
		this.side = side;
		this.seed = seed;
	}

	/** All the space either could take up beside a shaft, whichever way it faces ({@code shaft} is the top station's floor). */
	static BoundingBox around(BlockPos shaft) {
		int reach = FAR + 1;
		return new BoundingBox(shaft.getX() - reach, shaft.getY() - 2, shaft.getZ() - reach, shaft.getX() + reach, shaft.getY() + HIGH, shaft.getZ() + reach);
	}

	List<BoundingBox> boxes() {
		return List.of(BoundingBox.fromCorners(this.at(FROM - 1, NEAR - 1, -2), this.at(TO + 1, FAR + 1, HIGH)),
			BoundingBox.fromCorners(this.at(FROM - 1, -NEAR + 1, -2), this.at(TO + 1, -FAR - 1, HIGH)));
	}

	private BlockPos at(int along, int across, int up) {
		return new BlockPos(this.shaft.getX() + this.side.getStepX() * along - this.side.getStepZ() * across, this.shaft.getY() + up,
			this.shaft.getZ() + this.side.getStepZ() * along + this.side.getStepX() * across);
	}

	/** The way {@code across} grows (sign 1) or shrinks (-1). */
	private Direction across(int sign) {
		return Direction.getNearest(-this.side.getStepZ() * sign, 0, this.side.getStepX() * sign, Direction.NORTH);
	}

	private double roll(BlockPos pos, int salt) {
		return Hashing.unit(Hashing.hash(this.seed + salt, pos.getX(), pos.getY(), pos.getZ()));
	}

	private void set(BoundingBox clip, BlockPos pos, BlockState state) {
		if (clip.isInside(pos)) {
			this.shadow.setBlock(pos, state, QUIET);
		}
	}

	private void fill(BoundingBox clip, BlockPos pos, BlockState state, ItemLike item, int count) {
		if (!clip.isInside(pos)) {
			return;
		}
		this.shadow.setBlock(pos, state, QUIET);
		if (item != null && this.shadow.getBlockEntity(pos) instanceof Container container) {
			// In a few part stacks, as they were left.
			int slot = (int) (this.roll(pos, 1) * 5.0);
			for (int left = count; left > 0 && slot < container.getContainerSize(); slot += 2) {
				int here = Math.min(left, 9 + (int) (this.roll(pos.above(slot), 2) * 20.0));
				container.setItem(slot, new ItemStack(item, here));
				left -= here;
			}
		}
	}

	void build(BoundingBox clip) {
		this.room(clip, 1);
		this.room(clip, -1);
		this.store(clip);
		this.bank(clip, TO - 1, 1, Blocks.FURNACE, true);
		this.bank(clip, FROM + 1, -1, Blocks.BLAST_FURNACE, false);
	}

	/** Walls, floor and roof, open to the station; posts and beams, lanterns and cobwebs. */
	private void room(BoundingBox clip, int sign) {
		for (int along = FROM - 1; along <= TO + 1; along++) {
			for (int out = NEAR - 1; out <= FAR + 1; out++) {
				for (int up = -2; up <= HIGH; up++) {
					BlockPos pos = this.at(along, out * sign, up);
					boolean wall = along == FROM - 1 || along == TO + 1 || out == NEAR - 1 || out == FAR + 1;
					boolean door = out == NEAR - 1 && along >= 5 && along <= 7 && up >= 0 && up < 3;
					if (up < 0 || up == HIGH || wall && !door) {
						// The station's own wall is only as long as the station; past it this is the rest of it.
						double roll = this.roll(pos, 3);
						this.set(clip, pos, (up == -1 && !wall ? (roll < 0.75 ? Blocks.POLISHED_DEEPSLATE : Blocks.DEEPSLATE_TILES)
							: roll < 0.7 ? Blocks.DEEPSLATE_BRICKS : roll < 0.88 ? Blocks.CRACKED_DEEPSLATE_BRICKS : Blocks.COBBLED_DEEPSLATE).defaultBlockState());
						continue;
					}
					boolean edge = along == FROM || along == TO || out == NEAR || out == FAR;
					this.set(clip, pos, (up == HIGH - 1 && edge && this.roll(pos, 4) < 0.16 ? Blocks.COBWEB : Blocks.AIR).defaultBlockState());
				}
			}
		}
		for (int out : new int[]{7, 13}) {
			for (int along = FROM; along <= TO; along++) {
				this.set(clip, this.at(along, out * sign, HIGH - 1), Blocks.STRIPPED_DARK_OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, this.side.getAxis()));
			}
			this.set(clip, this.at(6, out * sign, HIGH - 2), Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, true));
		}
	}

	/** Two chests side by side, {@code out} and the next one on, facing across the room. */
	private void chests(BoundingBox clip, int along, int out, Direction facing, ItemLike item, int count) {
		Direction next = this.across(1);
		ChestType first = facing.getClockWise() == next ? ChestType.LEFT : ChestType.RIGHT;
		BlockState chest = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, facing);
		this.fill(clip, this.at(along, out, 0), chest.setValue(ChestBlock.TYPE, first), item, count);
		this.fill(clip, this.at(along, out + 1, 0), chest.setValue(ChestBlock.TYPE, first.getOpposite()), null, 0);
	}

	private void store(BoundingBox clip) {
		Direction back = this.side.getOpposite();
		// What each was for, with a little left in it: the golems put things where there's already some. Few enough that they
		// look in every one before they give up (they remember ten).
		ItemLike[] left = {Items.COBBLED_DEEPSLATE, Items.RAIL, Items.RAW_IRON, Items.DARK_OAK_PLANKS};
		int[] leftCount = {74, 23, 19, 41};
		ItemLike[] right = {Items.TUFF, Items.COAL, Items.RAW_COPPER, null};
		int[] rightCount = {52, 14, 37, 0};
		for (int i = 0; i < 4; i++) {
			int out = 7 + i * 2 + i / 2;
			this.chests(clip, FROM, out, this.side, left[i], leftCount[i]);
			if (i < 3) {
				this.chests(clip, TO, out, back, right[i], rightCount[i]);
			}
		}
		// The last pair on one side is gone: rubble from the roof where it stood.
		for (int out = 13; out <= FAR; out++) {
			for (int along = TO - 1; along <= TO; along++) {
				BlockPos pos = this.at(along, out, 0);
				if (this.roll(pos, 5) < 0.75) {
					this.set(clip, pos, Blocks.COBBLED_DEEPSLATE.defaultBlockState());
				}
			}
		}
		this.set(clip, this.at(TO, FAR, 1), Blocks.COBBLED_DEEPSLATE_SLAB.defaultBlockState());
		// Where it all came in, and those who sorted it.
		this.fill(clip, this.at(6, FAR, 0), Blocks.COPPER_CHEST.weathering().oxidized().defaultBlockState().setValue(ChestBlock.FACING, this.across(-1)), null, 0);
		BlockState golem = Blocks.COPPER_GOLEM_STATUE.weathering().oxidized().defaultBlockState();
		this.set(clip, this.at(4, 12, 0), golem.setValue(CopperGolemStatueBlock.FACING, back).setValue(CopperGolemStatueBlock.POSE, CopperGolemStatueBlock.Pose.STANDING));
		this.set(clip, this.at(8, 9, 0), golem.setValue(CopperGolemStatueBlock.FACING, this.across(1)).setValue(CopperGolemStatueBlock.POSE, CopperGolemStatueBlock.Pose.SITTING));
		// Tools of the trade by the door: an axe that has scraped off more than one coat of green.
		BlockPos barrel = this.at(TO, NEAR, 0);
		if (clip.isInside(barrel)) {
			this.shadow.setBlock(barrel, Blocks.BARREL.defaultBlockState().setValue(BarrelBlock.FACING, Direction.UP), QUIET);
			if (this.shadow.getBlockEntity(barrel) instanceof Container container) {
				ItemStack axe = new ItemStack(Items.IRON_AXE);
				axe.setDamageValue(180);
				container.setItem(4, axe);
				container.setItem(12, new ItemStack(Items.HOPPER));
				container.setItem(15, new ItemStack(Items.HONEYCOMB, 5));
			}
		}
	}

	/**
	 * A bank of furnaces along a wall of the smelter, {@code along} from the shaft, the wall {@code wall} (1 or -1) further on.
	 * From the door inwards: the chests for what's to be smelted (over the furnaces' line) and for fuel (over the line behind),
	 * a line of hoppers from each, with another under every one of the first to drop it into the furnace below and one behind
	 * each furnace to push fuel in; and a line in the floor under them that carries what's done to the chest at the far end.
	 */
	private void bank(BoundingBox clip, int along, int wall, Block furnace, boolean whole) {
		int behind = along + wall;
		Direction on = this.across(-1);
		Direction towards = wall > 0 ? this.side.getOpposite() : this.side;
		BlockState hopper = Blocks.HOPPER.defaultBlockState();
		BlockState line = hopper.setValue(HopperBlock.FACING, on);
		BlockState down = hopper.setValue(HopperBlock.FACING, Direction.DOWN);
		BlockState bricks = Blocks.DEEPSLATE_BRICKS.defaultBlockState();
		BlockState chest = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, this.across(1));
		int last = FIRST + FURNACES - 1;
		int start = -(FIRST - 1);
		this.set(clip, this.at(along, start, 0), bricks);
		this.set(clip, this.at(along, start, 1), bricks);
		this.set(clip, this.at(along, start, 2), line);
		this.fill(clip, this.at(along, start, 3), chest, null, 0);
		this.set(clip, this.at(behind, start, 0), bricks);
		this.set(clip, this.at(behind, start, 1), line);
		this.fill(clip, this.at(behind, start, 2), chest, whole ? Items.COAL : null, 6);
		for (int i = FIRST; i <= last; i++) {
			this.set(clip, this.at(along, -i, -1), line);
			this.set(clip, this.at(along, -i, 0), furnace.defaultBlockState().setValue(FurnaceBlock.FACING, towards));
			this.set(clip, this.at(along, -i, 1), down);
			// The other bank has lost one, so nothing gets past the second furnace.
			if (whole || i != FIRST + 2) {
				this.set(clip, this.at(along, -i, 2), i == last ? down : line);
			}
			this.set(clip, this.at(behind, -i, 0), hopper.setValue(HopperBlock.FACING, towards));
			this.set(clip, this.at(behind, -i, 1), i == last ? down : line);
		}
		this.fill(clip, this.at(along, -last - 1, -1), Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, towards),
			whole ? Items.IRON_INGOT : null, 7);
	}
}
