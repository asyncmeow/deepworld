package dev.deepworld.worldgen;

import dev.deepworld.content.DeepContent;
import dev.deepworld.world.DeepWorldState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.CopperBulbBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.WallSignBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.block.entity.SignTextSlot;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The miners' lift beside every hole: a shaft of updraft columns from just under the bedrock band to below the hole's
 * village, where players find out what columns do. The shaft is 3 across with a chain down its middle holding a column
 * block every {@link #SPACING} blocks, each in a ring of copper bulbs, so a rider is always in the draft and the lights
 * make a pattern. One is missing: its ring is dark, the chain hangs empty, and a spare is in a chest at the station just
 * above it (a ladder runs down past the gap, so nobody is stuck). Putting it in lights the ring ({@link
 * dev.deepworld.content.ColumnBlock}).
 *
 * <p>Stations open off the shaft: the top and bottom ones lead to the hole, two lead into {@link DeepMine}s, one is a
 * store. Off the top one, set up while the lift was being dug, are a store sorted by copper golems and a bulk smelter
 * ({@link LiftWorkshops}). The shaft stands off the hole's corner, as everything else by a hole is on its middle lines.
 */
public final class LiftShaft implements AnchorSystem.Anchored {
	public static final String ID = "lift_shaft";
	/** The shaft's middle, out from the hole's along both axes. */
	private static final int OUT = 48;
	private static final int SPACING = 12;
	static final int TOP = -100;
	private static final int LAST = 38;
	static final int BOTTOM = TOP - LAST * SPACING;
	/** Which column blocks have a station (its floor is level with the block), and the missing one. */
	private static final int UPPER_MINE = 9;
	private static final int STORE = 19;
	private static final int LOWER_MINE = 28;
	private static final int[] STATIONS = {0, UPPER_MINE, STORE, LOWER_MINE, LAST};
	private static final int MISSING = UPPER_MINE + 1;
	/** The chain is gone this far over it. */
	private static final int SNAPPED = 4;
	/** A station's room: from the shaft's wall to this far from its middle, and to each side. */
	private static final int ROOM_END = 9;
	private static final int ROOM_HALF = 3;
	private static final int ROOM_HIGH = 5;
	/** How far the mines reach from the shaft. */
	private static final int MINE_REACH = 80;
	private static final int MINE_PARTS = 46;
	private static final int MINE_DEEP = 75;
	private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

	@Override
	public String id() {
		return ID;
	}

	@Override
	public int depth() {
		return TOP - 300;
	}

	@Override
	public int triggerAbove() {
		// From the first digging near the surface: it starts just under the band.
		return 470;
	}

	@Override
	public boolean requiresHole() {
		return true;
	}

	@Override
	public boolean isPlaced(DeepWorldState state) {
		return false;
	}

	@Override
	public boolean isPlacedFor(DeepWorldState state, ChunkPos hole) {
		return near(state, hole) != null;
	}

	/** Where to stand at this hole's top station, or null if it has no lift yet. */
	public static BlockPos near(DeepWorldState state, ChunkPos hole) {
		for (long packed : state.anchorPlacements(ID)) {
			BlockPos pos = BlockPos.of(packed);
			if (Math.abs(pos.getX() - hole.getMiddleBlockX()) == OUT && Math.abs(pos.getZ() - hole.getMiddleBlockZ()) == OUT) {
				return pos;
			}
		}
		return null;
	}

	/** The stations' names and floors, from the top, for hole info. */
	static java.util.Map<String, Integer> stations() {
		java.util.Map<String, Integer> floors = new java.util.LinkedHashMap<>();
		floors.put("top station (to the hole, golem store, smelter)", level(0));
		floors.put("upper mine's station", level(UPPER_MINE));
		floors.put("store", level(STORE));
		floors.put("lower mine's station", level(LOWER_MINE));
		floors.put("bottom station (to the hole)", level(LAST));
		return floors;
	}

	/** Each lift's mines and passages by its place: planned the same way every time, so not saved. */
	private static final java.util.Map<BlockPos, Build> PLANS = new java.util.concurrent.ConcurrentHashMap<>();

	private static Build plan(ServerLevel overworld, ChunkPos hole, BlockPos shaft) {
		return PLANS.computeIfAbsent(shaft, at -> new Build(overworld, overworld.getServer().getLevel(FillManager.SHADOW_DIMENSION), hole, at));
	}

	/** A new world is starting: forget the last one's. */
	public static void reset() {
		PLANS.clear();
	}

	/** The first room of each of this hole's lift's mines, by name (none if it has no lift). */
	static java.util.Map<String, BlockPos> mines(ServerLevel overworld, ChunkPos hole) {
		java.util.Map<String, BlockPos> rooms = new java.util.LinkedHashMap<>();
		BlockPos shaft = near(DeepWorldState.get(overworld), hole);
		if (shaft != null) {
			Build build = plan(overworld, hole, shaft);
			build.mines.forEach((station, parts) -> parts.stream().filter(part -> part.kind() == DeepMine.ROOM).findFirst().ifPresent(room ->
				rooms.put(station == UPPER_MINE ? "upper mine" : "lower mine", new BlockPos(room.x(), room.y(), room.z()))));
		}
		return rooms;
	}

	/** Somewhere to stand in the golem store of this hole's lift, or null if it has no lift. */
	static BlockPos store(ServerLevel overworld, ChunkPos hole) {
		BlockPos shaft = near(DeepWorldState.get(overworld), hole);
		return shaft == null ? null : plan(overworld, hole, shaft).workshops.storeDoor();
	}

	/** The lifts' own space, walls included, that touches a box: shafts, stations, workshops, mines and passages. */
	static List<BoundingBox> kept(ServerLevel overworld, BoundingBox near) {
		List<BoundingBox> kept = new ArrayList<>();
		for (long packed : DeepWorldState.get(overworld).anchorPlacements(ID)) {
			BlockPos shaft = BlockPos.of(packed);
			if (!new BoundingBox(shaft).inflatedBy(MINE_REACH + 60).intersects(near.minX(), near.minZ(), near.maxX(), near.maxZ())) {
				continue;
			}
			// Its hole is whichever of the four it could be a corner of has it as its own.
			for (int i = 0; i < 4; i++) {
				ChunkPos hole = ChunkPos.containing(shaft.offset((i & 1) == 0 ? OUT : -OUT, 0, (i & 2) == 0 ? OUT : -OUT));
				if (HoleRegistry.all().contains(hole)) {
					for (BoundingBox box : plan(overworld, hole, shaft).boxes()) {
						if (box.intersects(near)) {
							kept.add(box);
						}
					}
					break;
				}
			}
		}
		return kept;
	}

	static int missingY() {
		return level(MISSING);
	}

	private static int level(int block) {
		return TOP - block * SPACING;
	}

	@Override
	public Collection<Long> footprint(ServerLevel overworld, ChunkPos hole) {
		// Whichever corner it goes in: the hole's surroundings out to the farthest mine.
		return AnchorSystem.squareAround(hole, 8);
	}

	@Override
	public BlockPos place(ServerLevel overworld, ServerLevel shadow, ChunkPos hole, RandomSource random) {
		if (near(DeepWorldState.get(overworld), hole) != null) {
			// Asked for by command: a second one would refill its chests.
			return null;
		}
		int start = random.nextInt(4);
		BlockPos shaft = null;
		// A corner with nothing in the way that isn't copied yet; then any with nothing in the way; then any.
		for (int pass = 0; pass < 3 && shaft == null; pass++) {
			for (int i = 0; i < 4 && shaft == null; i++) {
				int corner = (start + i) % 4;
				int x = hole.getMiddleBlockX() + ((corner & 1) == 0 ? OUT : -OUT);
				int z = hole.getMiddleBlockZ() + ((corner & 2) == 0 ? OUT : -OUT);
				BoundingBox box = new BoundingBox(x - 10, BOTTOM - 2, z - 10, x + 10, TOP + 8, z + 10);
				BoundingBox top = LiftWorkshops.around(new BlockPos(x, TOP + 1, z));
				if ((pass == 2 || DeepMine.clear(box) && DeepMine.clear(top))
					&& (pass > 0 || !AnchorSystem.anyFilled(overworld, x - 3, BOTTOM, z - 3, x + 3, TOP, z + 3))) {
					shaft = new BlockPos(x, TOP + 1, z);
				}
			}
		}
		plan(overworld, hole, shaft).start();
		return shaft;
	}

	/** Carries on building a lift the server stopped in the middle of. */
	static void resume(ServerLevel overworld, ChunkPos hole) {
		BlockPos shaft = near(DeepWorldState.get(overworld), hole);
		if (shaft == null) {
			ShadowBuild.finished(overworld, ID, hole);
		} else {
			plan(overworld, hole, shaft).start();
		}
	}

	/** One hole's lift, being built. */
	private static final class Build {
		private final ServerLevel overworld;
		private final ServerLevel shadow;
		private final ChunkPos hole;
		private final BlockPos shaft;
		private final long seed;
		/** Towards the hole's middle line (the passages), and outwards two ways (the mines). */
		private final Direction in;
		private final Direction out;
		private final Direction aside;
		private final List<DeepMine.Part> parts = new ArrayList<>();
		private final java.util.Map<Integer, List<DeepMine.Part>> mines = new java.util.LinkedHashMap<>();
		private final LiftWorkshops workshops;

		Build(ServerLevel overworld, ServerLevel shadow, ChunkPos hole, BlockPos shaft) {
			this.overworld = overworld;
			this.shadow = shadow;
			this.hole = hole;
			this.shaft = shaft;
			this.seed = Hashing.hash(overworld.getSeed() ^ 0x11F7L, shaft.getX(), 0, shaft.getZ());
			this.in = shaft.getZ() > hole.getMiddleBlockZ() ? Direction.NORTH : Direction.SOUTH;
			this.out = this.in.getOpposite();
			this.aside = shaft.getX() > hole.getMiddleBlockX() ? Direction.EAST : Direction.WEST;
			this.workshops = new LiftWorkshops(shadow, shaft, this.in, this.seed);
			this.plan();
		}

		private Direction side(int station) {
			return switch (station) {
				case UPPER_MINE -> this.out;
				case LOWER_MINE, STORE -> this.aside;
				default -> this.in;
			};
		}

		private void plan() {
			for (int station : new int[]{0, LAST}) {
				// From the station to the hole's middle line, where the passage takes over.
				BlockPos from = this.at(this.in, ROOM_END + 2, 0, level(station) + 1);
				this.parts.add(new DeepMine.Part(DeepMine.GALLERY, from.getX(), from.getY(), from.getZ(), this.in, OUT - ROOM_END, 0, (int) Hashing.hash(this.seed, station, 1, 0)));
			}
			for (int station : new int[]{UPPER_MINE, LOWER_MINE}) {
				Direction side = this.side(station);
				List<DeepMine.Part> mine = DeepMine.planTight(Hashing.hash(this.seed, station, 2, 0), this.at(side, ROOM_END + 2, 0, level(station) + 1), side, MINE_PARTS,
					box -> box.minY() > level(station) - MINE_DEEP && this.allowed(box));
				this.parts.addAll(mine);
				this.mines.put(station, mine);
			}
		}

		/** Everything of the lift's, walls included. */
		List<BoundingBox> boxes() {
			List<BoundingBox> boxes = new ArrayList<>();
			int x = this.shaft.getX();
			int z = this.shaft.getZ();
			boxes.add(new BoundingBox(x - 2, BOTTOM - 1, z - 2, x + 2, TOP + ROOM_HIGH + 1, z + 2));
			for (int station : STATIONS) {
				Direction side = this.side(station);
				boxes.add(BoundingBox.fromCorners(this.at(side, 3, -ROOM_HALF - 1, level(station)), this.at(side, ROOM_END + 1, ROOM_HALF + 1, level(station) + ROOM_HIGH + 1)));
			}
			boxes.addAll(this.workshops.boxes());
			for (DeepMine.Part part : this.parts) {
				boxes.add(part.box().inflatedBy(1));
			}
			return boxes;
		}

		void start() {
			this.mines.forEach((station, mine) -> dev.deepworld.DeepWorld.LOGGER.info("Deep World: lift station at Y {} leads into a mine of {} parts", level(station) + 1, mine.size()));
			Set<ChunkPos> chunks = new LinkedHashSet<>();
			chunks.add(ChunkPos.containing(this.shaft));
			int minY = BOTTOM - 4;
			List<BoundingBox> boxes = new ArrayList<>();
			boxes.add(new BoundingBox(this.shaft).inflatedBy(ROOM_END + 1));
			boxes.addAll(this.workshops.boxes());
			for (DeepMine.Part part : this.parts) {
				boxes.add(part.box().inflatedBy(1));
				minY = Math.min(minY, part.box().minY() - 32);
			}
			for (BoundingBox box : boxes) {
				for (int cx = box.minX() >> 4; cx <= box.maxX() >> 4; cx++) {
					for (int cz = box.minZ() >> 4; cz <= box.maxZ() >> 4; cz++) {
						chunks.add(new ChunkPos(cx, cz));
					}
				}
			}
			int low = minY;
			ShadowBuild.startKept(this.overworld, ID, this.hole, "the lift shaft", new ArrayList<>(chunks), low, TOP + 10, chunk -> this.chunk(chunk, low), this::passages);
		}

		/** The mines keep off the hole's middle lines, where its own caves and passages are, and out of everything special. */
		private boolean allowed(BoundingBox box) {
			if (box.minX() < this.shaft.getX() - MINE_REACH || box.maxX() > this.shaft.getX() + MINE_REACH
				|| box.minZ() < this.shaft.getZ() - MINE_REACH || box.maxZ() > this.shaft.getZ() + MINE_REACH) {
				return false;
			}
			int mx = this.hole.getMiddleBlockX();
			int mz = this.hole.getMiddleBlockZ();
			if (box.minX() <= mx + 34 && box.maxX() >= mx - 34 || box.minZ() <= mz + 34 && box.maxZ() >= mz - 34) {
				return false;
			}
			// And clear of the shaft itself, but for the station it starts from.
			BoundingBox own = new BoundingBox(this.shaft.getX() - ROOM_END - 1, box.minY(), this.shaft.getZ() - ROOM_END - 1,
				this.shaft.getX() + ROOM_END + 1, box.maxY(), this.shaft.getZ() + ROOM_END + 1);
			return !box.intersects(own) && DeepMine.clear(box);
		}

		/** A place {@code along} from the shaft's middle on a side, {@code across} from the middle of that side. */
		private BlockPos at(Direction side, int along, int across, int y) {
			return new BlockPos(this.shaft.getX() + side.getStepX() * along - side.getStepZ() * across, y,
				this.shaft.getZ() + side.getStepZ() * along + side.getStepX() * across);
		}

		private void chunk(ChunkPos chunk, int minY) {
			BoundingBox clip = new BoundingBox(chunk.getMinBlockX(), minY, chunk.getMinBlockZ(), chunk.getMaxBlockX(), TOP + 10, chunk.getMaxBlockZ());
			DeepMine.build(this.shadow, clip, this.parts);
			for (int station : STATIONS) {
				this.station(clip, station);
			}
			this.column(clip);
			for (int station : STATIONS) {
				this.furnish(clip, station);
			}
			this.workshops.build(clip);
		}

		private void set(BoundingBox clip, BlockPos pos, BlockState state) {
			if (clip.isInside(pos)) {
				this.shadow.setBlock(pos, state, QUIET);
			}
		}

		private BlockState bricks(BlockPos pos) {
			double roll = Hashing.unit(Hashing.hash(this.seed, pos.getX(), pos.getY(), pos.getZ()));
			return (roll < 0.72 ? Blocks.DEEPSLATE_BRICKS : roll < 0.9 ? Blocks.CRACKED_DEEPSLATE_BRICKS : Blocks.COBBLED_DEEPSLATE).defaultBlockState();
		}

		private void column(BoundingBox clip) {
			BlockState bulb = Blocks.COPPER_BULB.waxed().exposed().defaultBlockState();
			BlockState air = Blocks.AIR.defaultBlockState();
			for (int y = TOP + ROOM_HIGH + 1; y >= BOTTOM - 1; y--) {
				int index = Math.floorDiv(TOP - y, SPACING);
				boolean ring = Math.floorMod(TOP - y, SPACING) == 0 && index >= 0 && index <= LAST;
				boolean beside = Math.floorMod(TOP - y + 1, SPACING) == 0 || Math.floorMod(TOP - y - 1, SPACING) == 0;
				boolean solid = y == TOP + ROOM_HIGH + 1 || y == BOTTOM - 1;
				for (int dx = -2; dx <= 2; dx++) {
					for (int dz = -2; dz <= 2; dz++) {
						BlockPos pos = new BlockPos(this.shaft.getX() + dx, y, this.shaft.getZ() + dz);
						if (!clip.isInside(pos)) {
							continue;
						}
						int out = Math.max(Math.abs(dx), Math.abs(dz));
						boolean corner = Math.abs(dx) == 2 && Math.abs(dz) == 2;
						BlockState state;
						if (solid) {
							state = this.bricks(pos);
						} else if (corner) {
							state = Blocks.POLISHED_DEEPSLATE.defaultBlockState();
						} else if (out == 2) {
							if (this.doorway(pos)) {
								state = air;
							} else if (ring) {
								state = bulb.setValue(CopperBulbBlock.LIT, index != MISSING);
							} else {
								state = beside ? Blocks.DEEPSLATE_TILES.defaultBlockState() : this.bricks(pos);
							}
						} else if (out == 1) {
							// Open all the way down to the floor, level with the last block.
							state = y == BOTTOM ? Blocks.DEEPSLATE_TILES.defaultBlockState() : air;
						} else if (ring) {
							state = index == MISSING ? air : DeepContent.UPDRAFT_COLUMN.defaultBlockState();
						} else if (Math.floorMod(TOP - y - 1, SPACING) == 0) {
							// The seat each block stands on.
							state = Blocks.DEEPSLATE_BRICK_WALL.defaultBlockState();
						} else {
							// Snapped over the missing block, which leaves its seat bare.
							state = y > level(MISSING) && y <= level(MISSING) + SNAPPED ? air : Blocks.IRON_CHAIN.defaultBlockState();
						}
						this.shadow.setBlock(pos, state, QUIET);
					}
				}
			}
			// The ladder past the gap, as the lift lets nobody down into it: beside the station's doorway, from over its floor.
			Direction door = this.side(UPPER_MINE);
			Direction wall = door.getClockWise();
			for (int y = level(UPPER_MINE) + 2; y > level(MISSING + 1); y--) {
				this.set(clip, this.shaft.relative(door).relative(wall).atY(y), Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, wall.getOpposite()));
			}
		}

		/** Whether a block of the shaft's wall is in the doorway of a station. */
		private boolean doorway(BlockPos pos) {
			for (int station : STATIONS) {
				int up = pos.getY() - level(station) - 1;
				if (up >= 0 && up < 3) {
					Direction side = this.side(station);
					int along = (pos.getX() - this.shaft.getX()) * side.getStepX() + (pos.getZ() - this.shaft.getZ()) * side.getStepZ();
					return along == 2;
				}
			}
			return false;
		}

		/** A station's room, of deepslate brick, open to the shaft and (but for the store) on through its far wall. */
		private void station(BoundingBox clip, int station) {
			Direction side = this.side(station);
			int floor = level(station);
			for (int along = 3; along <= ROOM_END + 1; along++) {
				for (int across = -ROOM_HALF - 1; across <= ROOM_HALF + 1; across++) {
					for (int up = -1; up <= ROOM_HIGH; up++) {
						BlockPos pos = this.at(side, along, across, floor + 1 + up);
						boolean shell = along == ROOM_END + 1 || Math.abs(across) == ROOM_HALF + 1 || up == -1 || up == ROOM_HIGH;
						boolean open = along == ROOM_END + 1 && station != STORE && Math.abs(across) <= 1 && up >= 0 && up < 3;
						if (up == -1) {
							this.set(clip, pos, Math.abs(across) <= 1 ? Blocks.DEEPSLATE_TILES.defaultBlockState() : this.bricks(pos));
						} else {
							this.set(clip, pos, shell && !open ? this.bricks(pos) : Blocks.AIR.defaultBlockState());
						}
					}
				}
			}
		}

		private void furnish(BoundingBox clip, int station) {
			Direction side = this.side(station);
			int y = level(station) + 1;
			// Posts and a beam at the shaft and the far end, lanterns between.
			for (int along : new int[]{3, ROOM_END}) {
				for (int across = -ROOM_HALF; across <= ROOM_HALF; across++) {
					if (Math.abs(across) == ROOM_HALF) {
						for (int up = 0; up < ROOM_HIGH - 1; up++) {
							this.set(clip, this.at(side, along, across, y + up), Blocks.DARK_OAK_LOG.defaultBlockState());
						}
					}
					this.set(clip, this.at(side, along, across, y + ROOM_HIGH - 1), Blocks.STRIPPED_DARK_OAK_LOG.defaultBlockState()
						.setValue(net.minecraft.world.level.block.RotatedPillarBlock.AXIS, side.getClockWise().getAxis()));
				}
			}
			this.set(clip, this.at(side, 6, 0, y + ROOM_HIGH - 1), Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, true));
			// What it is, on the wall by the shaft (how to ride it is for them to find out).
			BlockPos sign = this.at(side, 4, ROOM_HALF, y + 1);
			if (clip.isInside(sign)) {
				Direction facing = this.toward(side, -1);
				this.shadow.setBlock(sign, Blocks.DARK_OAK_WALL_SIGN.defaultBlockState().setValue(WallSignBlock.FACING, facing), QUIET);
				if (this.shadow.getBlockEntity(sign) instanceof SignBlockEntity entity) {
					List<Component> lines = List.of(Component.empty(), Component.literal("LIFT"), Component.empty(), Component.empty());
					entity.setText(new SignText(lines, lines, DyeColor.WHITE, true), SignTextSlot.FRONT);
					entity.setWaxed(true);
					entity.setChanged();
				}
			}
			if (station == UPPER_MINE) {
				// The spare block, for the gap just below.
				BlockPos chest = this.at(side, 6, -ROOM_HALF, y);
				if (clip.isInside(chest)) {
					this.shadow.setBlock(chest, Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, this.toward(side, 1)), QUIET);
					if (this.shadow.getBlockEntity(chest) instanceof ChestBlockEntity entity) {
						entity.setItem(13, new ItemStack(DeepContent.UPDRAFT_COLUMN));
						entity.setItem(3, new ItemStack(Items.IRON_CHAIN, 3));
						entity.setItem(20, new ItemStack(Items.TORCH, 7));
						entity.setChanged();
					}
				}
			} else if (station == STORE) {
				for (int across : new int[]{-2, 1, 2}) {
					BlockPos barrel = this.at(side, ROOM_END, across, y);
					if (clip.isInside(barrel)) {
						this.shadow.setBlock(barrel, Blocks.BARREL.defaultBlockState().setValue(BarrelBlock.FACING, across == 1 ? side.getOpposite() : Direction.UP), QUIET);
						net.minecraft.world.RandomizableContainer.setBlockEntityLootTable(this.shadow, RandomSource.create(this.seed + across), barrel,
							across == 2 ? DeepMine.SUPPLIES : DeepMine.LOOT);
					}
				}
				this.set(clip, this.at(side, 7, -ROOM_HALF, y), Blocks.CRAFTING_TABLE.defaultBlockState());
			}
		}

		/** The way that {@code across} grows ({@code sign} 1) or shrinks (-1) on a side. */
		private Direction toward(Direction side, int sign) {
			return Direction.getNearest(-side.getStepZ() * sign, 0, side.getStepX() * sign, Direction.NORTH);
		}

		/** Last: the passages from the hole's middle line into the hole. */
		private void passages() {
			for (int station : new int[]{0, LAST}) {
				int floor = level(station);
				BlockPos start = new BlockPos(this.shaft.getX(), floor, this.hole.getMiddleBlockZ());
				BoundingBox box = HoleWallTunnel.carve(this.shadow, this.hole, this.aside, start, floor);
				FillManager.refill(this.overworld, box.minX() - 1, box.minY() - 1, box.minZ() - 1, box.maxX() + 1, box.maxY() + 1, box.maxZ() + 1);
			}
			ShadowBuild.finished(this.overworld, ID, this.hole);
		}
	}
}
