package dev.deepworld.worldgen;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.vehicle.minecart.MinecartHopper;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.PoweredRailBlock;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonHeadBlock;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.PistonType;
import net.minecraft.world.level.block.state.properties.RailShape;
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
 * The two rooms off the lift's top station, long disused but in one piece, for players to take over.
 *
 * <p>On one side a store that copper golems sorted. Banks of double chests stand end on to the room, two high, with frames on
 * their ends to say what's in them; the copper chests things are put in are set in a glass wall at the far end. Behind it all
 * runs the golems' aisle, wide enough for two to pass, where they stand oxidised to statues (scraping them with an axe wakes
 * them). The way in is at the back of a niche by the door: a hidden door on two pistons, with its lever beside it.
 *
 * <p>On the other a bulk smelter: a bank of furnaces and one of blast furnaces. Over each a hopper minecart runs to and fro, under
 * the chest for what's to be smelted and over a hopper for each furnace, so they all get the same; another does the same with
 * fuel behind them. One lever a bank starts and stops both. One bank has lost a cart.
 *
 * <p>Places are {@code along} the station's side from the shaft's middle, {@code across} it (positive is the store's side),
 * and {@code up} from the floor's top.
 */
final class LiftWorkshops {
	/** Inside the walls: from here to here along, and across to each side (the first wall is the station's). */
	private static final int NEAR = 5;
	private static final int STORE_FROM = 0;
	private static final int STORE_TO = 12;
	private static final int STORE_FAR = 16;
	private static final int SMELTER_FROM = 1;
	private static final int SMELTER_TO = 11;
	private static final int SMELTER_FAR = 16;
	private static final int HIGH = 5;
	/** The store's banks: the nearer block along of each one's double chests, and the glass wall past them. */
	private static final int BANK_ONE = 2;
	private static final int BANK_TWO = 9;
	private static final int GLASS = 14;
	/** The hidden door's place across. */
	private static final int DOOR = 7;
	/** Furnaces in a bank, and where along a bank's length ({@code across}) the first is. */
	private static final int FURNACES = 5;
	private static final int FIRST = 9;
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
		int reach = STORE_FAR + 1;
		return new BoundingBox(shaft.getX() - reach, shaft.getY() - 2, shaft.getZ() - reach, shaft.getX() + reach, shaft.getY() + HIGH, shaft.getZ() + reach);
	}

	List<BoundingBox> boxes() {
		return List.of(BoundingBox.fromCorners(this.at(STORE_FROM - 1, NEAR - 1, -2), this.at(STORE_TO + 1, STORE_FAR + 1, HIGH)),
			BoundingBox.fromCorners(this.at(SMELTER_FROM - 1, -NEAR + 1, -2), this.at(SMELTER_TO + 1, -SMELTER_FAR - 1, HIGH)));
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
		this.room(clip, 1, STORE_FROM, STORE_TO, STORE_FAR, 9, GLASS);
		this.room(clip, -1, SMELTER_FROM, SMELTER_TO, SMELTER_FAR, 10, 15);
		this.store(clip);
		this.bank(clip, SMELTER_TO - 1, 1, Blocks.FURNACE, true);
		this.bank(clip, SMELTER_FROM + 1, -1, Blocks.BLAST_FURNACE, false);
	}

	private static BlockState hanging() {
		return Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, true);
	}

	private BlockState bricks(BlockPos pos) {
		double roll = this.roll(pos, 3);
		return (roll < 0.7 ? Blocks.DEEPSLATE_BRICKS : roll < 0.88 ? Blocks.CRACKED_DEEPSLATE_BRICKS : Blocks.COBBLED_DEEPSLATE).defaultBlockState();
	}

	/** Walls, floor and roof, open to the station; two beams, a lantern under the first, and cobwebs. */
	private void room(BoundingBox clip, int sign, int from, int to, int far, int... beams) {
		for (int along = from - 1; along <= to + 1; along++) {
			for (int out = NEAR - 1; out <= far + 1; out++) {
				for (int up = -2; up <= HIGH; up++) {
					BlockPos pos = this.at(along, out * sign, up);
					boolean wall = along == from - 1 || along == to + 1 || out == NEAR - 1 || out == far + 1;
					boolean door = out == NEAR - 1 && along >= 5 && along <= 7 && up >= 0 && up < 3;
					if (up == -1 && !wall) {
						this.set(clip, pos, (this.roll(pos, 3) < 0.75 ? Blocks.POLISHED_DEEPSLATE : Blocks.DEEPSLATE_TILES).defaultBlockState());
					} else if (up < 0 || up == HIGH || wall && !door) {
						// The station's own wall is only as long as the station; past it this is the rest of it.
						this.set(clip, pos, this.bricks(pos));
					} else {
						boolean edge = along == from || along == to || out == NEAR || out == far;
						this.set(clip, pos, (up == HIGH - 1 && edge && this.roll(pos, 4) < 0.16 ? Blocks.COBWEB : Blocks.AIR).defaultBlockState());
					}
				}
			}
		}
		for (int out : beams) {
			for (int along = from; along <= to; along++) {
				this.set(clip, this.at(along, out * sign, HIGH - 1), Blocks.STRIPPED_DARK_OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, this.side.getAxis()));
			}
		}
		this.set(clip, this.at(6, beams[0] * sign, HIGH - 2), hanging());
	}

	/** What each double chest was for and how much is left, from the glass wall towards the door: bank one's lower and upper, then
	 * bank two's. Golems try the nearest ten and use the first that's empty or has some of the same, so what a mine
	 * turns out most of is by the copper chests in both banks, with the first empty ones after it. */
	private static final Item[][] STOCK = {
		{Items.COBBLED_DEEPSLATE, Items.RAW_IRON, Items.COBBLED_DEEPSLATE, Items.RAW_IRON},
		{Items.TUFF, Items.COAL, Items.TUFF, Items.COAL},
		{Items.RAW_COPPER, Items.REDSTONE, Items.RAW_GOLD, Items.RAIL},
		{null, Items.LAPIS_LAZULI, Items.GRAVEL, null},
		{Items.DARK_OAK_PLANKS, Items.TORCH, Items.DARK_OAK_LOG, Items.STICK},
		{Items.CALCITE, null, Items.POINTED_DRIPSTONE, Items.DIRT},
		{Items.STRING, Items.BREAD, null, null},
		{Items.COPPER_INGOT, null, null, null},
		{null, Items.BUCKET, null, null}};
	private static final int[][] LEFT = {{74, 19, 38, 7}, {52, 14, 21, 5}, {37, 11, 6, 23}, {0, 5, 31, 0}, {41, 17, 12, 9}, {26, 0, 8, 33}, {7, 3, 0, 0}, {9, 0, 0, 0}, {0, 1, 0, 0}};

	/** The store's barrel by the door. */
	private BlockPos barrel() {
		return this.at(BANK_TWO - 1, 6, 0);
	}

	/** Somewhere to stand in the store, by its barrel. */
	BlockPos storeDoor() {
		return this.at(6, 6, 0);
	}

	private void store(BoundingBox clip) {
		for (int i = 0; i < STOCK.length; i++) {
			int out = GLASS - 1 - i;
			for (int up = 0; up < 2; up++) {
				this.chest(clip, BANK_ONE, out, up, STOCK[i][up], LEFT[i][up]);
				if (out > DOOR) {
					this.chest(clip, BANK_TWO, out, up, STOCK[i][2 + up], LEFT[i][2 + up]);
				}
			}
		}
		for (int up = 0; up < HIGH - 1; up++) {
			for (int along = BANK_ONE; along <= BANK_TWO + 1; along++) {
				BlockPos pos = this.at(along, GLASS, up);
				boolean glass = along > BANK_ONE + 1 && along < BANK_TWO;
				if (up == 0 && (along == 5 || along == 7)) {
					// Where it all came in.
					this.fill(clip, pos, Blocks.COPPER_CHEST.weathering().oxidized().defaultBlockState().setValue(ChestBlock.FACING, this.across(-1)), null, 0);
				} else {
					this.set(clip, pos, glass ? Blocks.GLASS.defaultBlockState() : this.bricks(pos));
				}
			}
		}
		this.door(clip);
		// Those who sorted it.
		BlockState golem = Blocks.COPPER_GOLEM_STATUE.weathering().oxidized().defaultBlockState();
		this.set(clip, this.at(4, 16, 0), golem.setValue(CopperGolemStatueBlock.FACING, this.across(-1)).setValue(CopperGolemStatueBlock.POSE, CopperGolemStatueBlock.Pose.STANDING));
		this.set(clip, this.at(9, 15, 0), golem.setValue(CopperGolemStatueBlock.FACING, this.side.getOpposite()).setValue(CopperGolemStatueBlock.POSE, CopperGolemStatueBlock.Pose.SITTING));
		for (int[] lantern : new int[][]{{0, 7}, {0, 15}, {12, 15}, {12, 9}}) {
			this.set(clip, this.at(lantern[0], lantern[1], HIGH - 1), hanging());
		}
		// Tools of the trade by the door: an axe that has scraped off more than one coat of green, and a cart for next door.
		BlockPos barrel = this.barrel();
		if (clip.isInside(barrel)) {
			this.shadow.setBlock(barrel, Blocks.BARREL.defaultBlockState().setValue(BarrelBlock.FACING, Direction.UP), QUIET);
			if (this.shadow.getBlockEntity(barrel) instanceof Container container) {
				ItemStack axe = new ItemStack(Items.IRON_AXE);
				axe.setDamageValue(180);
				container.setItem(4, axe);
				container.setItem(12, new ItemStack(Items.HOPPER_MINECART));
				container.setItem(15, new ItemStack(Items.HONEYCOMB, 5));
			}
			// And in the world's first store, its one netherite upgrade template.
			NetheriteTemplate.put(this.shadow.getServer().overworld(), this.shadow, barrel, RandomSource.create(this.seed));
		}
	}

	/** A double chest end on to the room, {@code along} and the next one on, with a frame on its end. */
	private void chest(BoundingBox clip, int along, int out, int up, Item item, int count) {
		Direction facing = this.across(-1);
		ChestType first = facing.getClockWise() == this.side ? ChestType.LEFT : ChestType.RIGHT;
		BlockState chest = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, facing);
		this.fill(clip, this.at(along, out, up), chest.setValue(ChestBlock.TYPE, first), item, count);
		this.fill(clip, this.at(along + 1, out, up), chest.setValue(ChestBlock.TYPE, first.getOpposite()), null, 0);
		BlockPos frame = this.at(along == BANK_ONE ? along + 2 : along - 1, out, up);
		// A few have come down over the years.
		if (clip.isInside(frame) && this.roll(frame, 6) > (item == null ? 0.35 : 0.1)) {
			ItemFrame entity = new ItemFrame(this.shadow, frame, along == BANK_ONE ? this.side : this.side.getOpposite());
			if (item != null) {
				entity.setItem(new ItemStack(item), false);
			}
			this.shadow.addFreshEntity(entity);
		}
	}

	/** The way into the aisle, shut: two blocks at the back of a niche, on sticky pistons in the wall beside it, and the lever. */
	private void door(BoundingBox clip) {
		int back = BANK_TWO + 1;
		for (int out = NEAR; out <= DOOR; out++) {
			for (int along = BANK_TWO; along <= STORE_TO; along++) {
				for (int up = 0; up < HIGH; up++) {
					// The niche, the door's own place, and behind it the aisle, which ends here.
					boolean open = out == DOOR && (up < 2 || along > back);
					if (!open) {
						this.set(clip, this.at(along, out, up), this.bricks(this.at(along, out, up)));
					}
				}
			}
		}
		Direction push = this.across(1);
		for (int up = 0; up < 2; up++) {
			this.set(clip, this.at(back, NEAR, up), Blocks.STICKY_PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, push).setValue(PistonBaseBlock.EXTENDED, true));
			this.set(clip, this.at(back, NEAR + 1, up), Blocks.PISTON_HEAD.defaultBlockState().setValue(PistonHeadBlock.FACING, push).setValue(PistonHeadBlock.TYPE, PistonType.STICKY));
			this.set(clip, this.at(back, DOOR, up), Blocks.CRACKED_DEEPSLATE_BRICKS.defaultBlockState());
		}
		// On the block in front of the upper piston, which it powers through; the lower one goes by the upper's.
		this.set(clip, this.at(BANK_TWO - 1, NEAR, 1), lever(this.side.getOpposite(), true));
	}

	private static BlockState lever(Direction out, boolean on) {
		return Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE, AttachFace.WALL).setValue(LeverBlock.FACING, out).setValue(LeverBlock.POWERED, on);
	}

	/**
	 * A bank of furnaces along a wall of the smelter, {@code along} from the shaft, the wall {@code wall} (1 or -1) further on.
	 * A track runs over the furnaces' own hoppers, and a lower one behind over the hoppers that push fuel in. At the end by
	 * the door each passes under its chest, which the cart empties as it goes by. There a redstone block keeps the powered rails on, so
	 * the carts are always kicked back; the one at the far end goes by the lever, and holds the carts while it's off. Between
	 * them are activator rails, which do nothing without power: unpowered powered rails would stop a cart wherever it was, with
	 * nothing to start it again, and plain rails bend to join the track beside them.
	 * A line of hoppers in the floor carries what's done to the chest at the far end.
	 */
	private void bank(BoundingBox clip, int along, int wall, Block furnace, boolean whole) {
		int behind = along + wall;
		Direction on = this.across(-1);
		Direction towards = wall > 0 ? this.side.getOpposite() : this.side;
		BlockState hopper = Blocks.HOPPER.defaultBlockState();
		BlockState chest = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, towards);
		RailShape shape = on.getAxis() == Direction.Axis.X ? RailShape.EAST_WEST : RailShape.NORTH_SOUTH;
		BlockState powered = Blocks.POWERED_RAIL.defaultBlockState().setValue(PoweredRailBlock.SHAPE, shape);
		BlockState plain = Blocks.ACTIVATOR_RAIL.defaultBlockState().setValue(PoweredRailBlock.SHAPE, shape);
		int last = FIRST + FURNACES - 1;
		int start = FIRST - 2;
		int end = last + 2;
		for (int up = 0; up < 3; up++) {
			for (int out : new int[]{start - 1, start, start + 1, end, end + 1}) {
				boolean buffer = out < start || out > end;
				if (up < 2 || buffer) {
					this.set(clip, this.at(along, -out, up), this.bricks(this.at(along, -out, up)));
				}
				if (up < 1 || up < 2 && buffer) {
					this.set(clip, this.at(behind, -out, up), this.bricks(this.at(behind, -out, up)));
				}
			}
		}
		this.set(clip, this.at(along, -last - 1, 1), this.bricks(this.at(along, -last - 1, 1)));
		this.set(clip, this.at(behind, -last - 1, 0), this.bricks(this.at(behind, -last - 1, 0)));
		for (int i = FIRST; i <= last; i++) {
			this.set(clip, this.at(along, -i, -1), hopper.setValue(HopperBlock.FACING, on));
			this.set(clip, this.at(along, -i, 0), furnace.defaultBlockState().setValue(FurnaceBlock.FACING, towards));
			this.set(clip, this.at(along, -i, 1), hopper.setValue(HopperBlock.FACING, Direction.DOWN));
			this.set(clip, this.at(behind, -i, 0), hopper.setValue(HopperBlock.FACING, towards));
		}
		// Under one track and beside the other.
		this.set(clip, this.at(along, -start, 1), Blocks.REDSTONE_BLOCK.defaultBlockState());
		for (int out = start; out <= end; out++) {
			BlockState rail = out <= start + 1 || out == end ? powered : plain;
			this.set(clip, this.at(along, -out, 2), rail);
			this.set(clip, this.at(behind, -out, 1), rail);
		}
		this.set(clip, this.at(along - wall, -end, 1), lever(towards, false));
		// Double chests: over one rail the cart is gone again before it has one for each furnace there and one back.
		ChestType first = towards.getClockWise() == on ? ChestType.LEFT : ChestType.RIGHT;
		for (int i = 0; i < 2; i++) {
			BlockState half = chest.setValue(ChestBlock.TYPE, i == 0 ? first : first.getOpposite());
			this.fill(clip, this.at(along, -start - i, 3), half, null, 0);
			this.fill(clip, this.at(behind, -start - i, 2), half, whole && i == 0 ? Items.COAL : null, 6);
		}
		this.fill(clip, this.at(along, -last - 1, -1), chest,
			whole ? Items.IRON_INGOT : null, 7);
		// Parked by the lever. The other bank has lost the one for what's to be smelted.
		if (whole) {
			this.cart(clip, this.at(along, -end, 2));
		}
		this.cart(clip, this.at(behind, -end, 1));
	}

	private void cart(BoundingBox clip, BlockPos pos) {
		if (clip.isInside(pos)) {
			MinecartHopper cart = new MinecartHopper(EntityTypes.HOPPER_MINECART, this.shadow);
			cart.setInitialPos(pos.getX() + 0.5, pos.getY() + 0.0625, pos.getZ() + 0.5);
			this.shadow.addFreshEntity(cart);
		}
	}
}
