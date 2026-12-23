package dev.deepworld.worldgen;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.CopperGolemStatueBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.FurnaceBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.RailBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.storage.loot.LootTable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * The deep's mineshafts: older and bigger than the surface's, dark oak in deepslate. A mine is a list of {@link Part}s
 * (galleries, rooms and stairs), planned once ({@link #plan}) and then built a chunk at a time ({@link #build}): every
 * block depends only on the part and its position. Galleries run straight on through any cavern in the way, on planks
 * and trestles. Used by {@link DeepMineshaftStructure} and by the stations of a hole's {@link LiftShaft}.
 */
public final class DeepMine {
	public static final ResourceKey<LootTable> LOOT = ResourceKey.create(Registries.LOOT_TABLE, dev.deepworld.DeepWorld.id("chests/deep_mineshaft"));
	/** The barrels nobody hid anything in: a little of what miners use. */
	public static final ResourceKey<LootTable> SUPPLIES = ResourceKey.create(Registries.LOOT_TABLE, dev.deepworld.DeepWorld.id("chests/mine_supplies"));
	static final int GALLERY = 0;
	static final int ROOM = 1;
	static final int STAIRS = 2;
	static final int RAILS = 1;
	static final int SPIDERS = 2;
	static final int BLOCKED = 4;
	/** A main gallery: wider and higher. */
	static final int WIDE = 8;
	/** Its lanterns still burn: all along a gallery or stairs, and in the room it leads to. The rest is dark. */
	static final int LIT = 16;
	/** A gallery reaches this far to each side of its middle, a room to each side of its. */
	private static final int HALF = 2;
	private static final int ROOM_HALF = 4;
	private static final int GALLERY_HIGH = 4;
	/** Galleries this many turnings from the start are main ones. */
	private static final int MAIN = 3;
	private static final int ROOM_HIGH = 6;
	/** Rock kept between parts that aren't joined. */
	private static final int APART = 3;
	private static final int SUPPORT_EVERY = 6;
	/** Blocks between the lanterns of a lit gallery. */
	private static final int LANTERN_EVERY = 2 * SUPPORT_EVERY;
	/** Trestles reach down this far for ground to stand on. */
	private static final int TRESTLE = 30;
	private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

	/**
	 * One part. A gallery or stairs starts at x, y, z (the lowest air at its middle) and runs {@code length} blocks along
	 * {@code dir}; stairs go down a block with each step after the first, which is level with the floor they start from. A room's x, y, z is the middle of its floor.
	 */
	public record Part(int kind, int x, int y, int z, Direction dir, int length, int flags, int seed) {
		private boolean wide() {
			return (this.flags & WIDE) != 0;
		}

		/** How far a gallery or stairs reach to each side, and how high they are. */
		private int half() {
			return this.wide() ? HALF + 1 : HALF;
		}

		private int high() {
			return this.wide() ? GALLERY_HIGH + 1 : GALLERY_HIGH;
		}

		public BoundingBox box() {
			if (this.kind == ROOM) {
				return new BoundingBox(this.x - ROOM_HALF, this.y, this.z - ROOM_HALF, this.x + ROOM_HALF, this.y + ROOM_HIGH - 1, this.z + ROOM_HALF);
			}
			int endX = this.x + this.dir.getStepX() * (this.length - 1);
			int endZ = this.z + this.dir.getStepZ() * (this.length - 1);
			int wideX = Math.abs(this.dir.getStepZ()) * this.half();
			int wideZ = Math.abs(this.dir.getStepX()) * this.half();
			int drop = this.kind == STAIRS ? this.length : 0;
			return new BoundingBox(Math.min(this.x, endX) - wideX, this.y - drop, Math.min(this.z, endZ) - wideZ,
				Math.max(this.x, endX) + wideX, this.y + this.high() - 1, Math.max(this.z, endZ) + wideZ);
		}

		private Part with(int flag) {
			return new Part(this.kind, this.x, this.y, this.z, this.dir, this.length, this.flags | flag, this.seed);
		}

		public int[] pack() {
			return new int[]{this.kind, this.x, this.y, this.z, this.dir.get2DDataValue(), this.length, this.flags, this.seed};
		}

		public static Part unpack(int[] data, int at) {
			return new Part(data[at], data[at + 1], data[at + 2], data[at + 3], Direction.from2DDataValue(data[at + 4]), data[at + 5], data[at + 6], data[at + 7]);
		}
	}

	private record End(int x, int y, int z, Direction dir, int depth, Part from) {
	}

	private DeepMine() {
	}

	/**
	 * Plans a mine growing from a gallery at {@code start} running along {@code dir}: up to {@code most} parts, only
	 * where {@code allowed} (asked of each part's box).
	 */
	public static List<Part> plan(long seed, BlockPos start, Direction dir, int most, Predicate<BoundingBox> allowed) {
		return lit(plan(seed, start, dir, most, 38, allowed), 0.5);
	}

	/** The biggest of several mines tried in a tight space, with shorter galleries. */
	static List<Part> planTight(long seed, BlockPos start, Direction dir, int most, Predicate<BoundingBox> allowed) {
		List<Part> best = List.of();
		for (int i = 0; i < 24 && best.size() < most; i++) {
			List<Part> parts = plan(Hashing.hash(seed, i, 0, 0), start, dir, most, 24, allowed);
			if (parts.size() > best.size()) {
				best = parts;
			}
		}
		// Whoever kept the lift kept the lights on near it.
		return lit(best, 0.95);
	}

	/**
	 * Lights stretches of a mine: its first gallery with this chance, and then mostly whatever leads on from a lit part, so it's
	 * lit all along for a while and then dark for good (or nearly). A lit part's rooms are lit from every side.
	 */
	private static List<Part> lit(List<Part> parts, double first) {
		List<Part> lit = new ArrayList<>();
		for (Part part : parts) {
			// What it leads on from is always before it, and the only part there that touches it.
			Part from = null;
			for (Part other : lit) {
				if (other.box().inflatedBy(1).intersects(part.box())) {
					from = other;
					break;
				}
			}
			double chance = from == null ? first : (from.flags & LIT) != 0 ? part.kind == GALLERY ? 0.86 : 1.0 : part.kind == GALLERY ? 0.14 : 0.0;
			boolean on = (part.flags & (SPIDERS | BLOCKED)) == 0 && Hashing.unit(Hashing.hash(part.seed, 0x117, 0, 0)) < chance;
			lit.add(on ? part.with(LIT) : part);
			if (on && from != null && from.kind == ROOM && (from.flags & LIT) == 0) {
				lit.set(lit.indexOf(from), from.with(LIT));
			}
		}
		return lit;
	}

	private static List<Part> plan(long seed, BlockPos start, Direction dir, int most, int longest, Predicate<BoundingBox> allowed) {
		RandomSource random = RandomSource.create(seed);
		List<Part> parts = new ArrayList<>();
		List<End> ends = new ArrayList<>();
		ends.add(new End(start.getX(), start.getY(), start.getZ(), dir, 0, null));
		int more = most;
		while (parts.size() < most) {
			if (ends.isEmpty()) {
				// Everything has come to an end too soon: another way off a gallery there is already.
				if (parts.isEmpty() || more-- <= 0) {
					break;
				}
				Part from = parts.get(random.nextInt(parts.size()));
				if (from.kind == GALLERY && from.length > 11) {
					ends.add(branch(from, random, MAIN));
				}
				continue;
			}
			// Mostly the oldest end, so it spreads out evenly.
			End end = ends.remove(random.nextInt(Math.min(3, ends.size())));
			Part gallery = null;
			for (int length : new int[]{longest * 2 / 5 + random.nextInt(longest * 3 / 5), 12, 8}) {
				Part part = new Part(GALLERY, end.x, end.y, end.z, end.dir, length,
					(end.depth < MAIN ? WIDE : 0) | (random.nextFloat() < 0.65F ? RAILS : 0) | (end.depth > 0 && length > 10 && random.nextFloat() < 0.12F ? SPIDERS : 0), random.nextInt());
				if (fits(part, end.from, parts, allowed)) {
					gallery = part;
					break;
				}
			}
			if (gallery == null) {
				continue;
			}
			// Side galleries, starting just outside this one's wall.
			if (gallery.length > 14 && random.nextFloat() < 0.5F) {
				ends.add(branch(gallery, random, end.depth + 1));
			}
			int x = end.x + end.dir.getStepX() * gallery.length;
			int z = end.z + end.dir.getStepZ() * gallery.length;
			float roll = random.nextFloat();
			boolean joined = false;
			boolean roomFirst = roll < 0.54F || end.depth == 0;
			// Whichever comes up, or the other if there's no space for it; now and then a dead end.
			for (int attempt = 0; attempt < 2 && !joined && roll < 0.94F; attempt++) {
				if (roomFirst == (attempt == 0)) {
					Part room = new Part(ROOM, x + end.dir.getStepX() * ROOM_HALF, end.y, z + end.dir.getStepZ() * ROOM_HALF, end.dir, 0, 0, random.nextInt());
					if (fits(room, gallery, parts, allowed)) {
						parts.add(gallery);
						parts.add(room);
						joined = true;
						// At most two ways on, so there's always a wall to put things against.
						Direction[] ways = {end.dir, end.dir.getClockWise(), end.dir.getCounterClockWise()};
						int none = random.nextInt(ways.length);
						for (int i = 0; i < ways.length; i++) {
							Direction way = ways[i];
							if (i != none && random.nextFloat() < 0.88F) {
								ends.add(new End(room.x + way.getStepX() * (ROOM_HALF + 1), end.y, room.z + way.getStepZ() * (ROOM_HALF + 1), way, end.depth + 1, room));
							}
						}
					}
				} else {
					Part stairs = new Part(STAIRS, x, end.y, z, end.dir, 8 + random.nextInt(7), 0, random.nextInt());
					if (fits(stairs, gallery, parts, allowed)) {
						parts.add(gallery);
						parts.add(stairs);
						joined = true;
						ends.add(new End(x + end.dir.getStepX() * stairs.length, end.y - stairs.length, z + end.dir.getStepZ() * stairs.length, end.dir, end.depth + 1, stairs));
					}
				}
			}
			if (!joined) {
				parts.add(new Part(GALLERY, gallery.x, gallery.y, gallery.z, gallery.dir, gallery.length, gallery.flags | BLOCKED, gallery.seed));
			}
		}
		return parts;
	}

	/** A way off one side of a gallery, starting just outside its wall. */
	private static End branch(Part gallery, RandomSource random, int depth) {
		Direction side = random.nextBoolean() ? gallery.dir.getClockWise() : gallery.dir.getCounterClockWise();
		int at = 6 + SUPPORT_EVERY * random.nextInt(Math.max(1, (gallery.length - 8) / SUPPORT_EVERY));
		int out = gallery.half() + 1;
		return new End(gallery.x + gallery.dir.getStepX() * at + side.getStepX() * out, gallery.y,
			gallery.z + gallery.dir.getStepZ() * at + side.getStepZ() * out, side, depth, gallery);
	}

	private static boolean fits(Part part, Part from, List<Part> parts, Predicate<BoundingBox> allowed) {
		BoundingBox box = part.box();
		if (!allowed.test(box)) {
			return false;
		}
		BoundingBox wide = box.inflatedBy(APART);
		for (Part other : parts) {
			// The part it leads on from touches it, but mustn't overlap it.
			boolean own = from != null && other.x == from.x && other.y == from.y && other.z == from.z && other.kind == from.kind && other.dir == from.dir;
			if (other.box().intersects(own ? box : wide)) {
				return false;
			}
		}
		return true;
	}

	/** Nothing of the deep's own is in the way: special caverns, villages, showcases. */
	public static boolean clear(BoundingBox box) {
		int pad = 10;
		int x0 = box.minX() - pad, y0 = box.minY() - pad, z0 = box.minZ() - pad, x1 = box.maxX() + pad, y1 = box.maxY() + pad, z1 = box.maxZ() + pad;
		if (CavernZones.anyNear(x0, y0, z0, x1, y1, z1) || !ShardZones.near(x0, y0, z0, x1, y1, z1).isEmpty()
			|| !LatticeZones.near(x0, y0, z0, x1, y1, z1).isEmpty() || !MirrorZones.near(x0, y0, z0, x1, y1, z1).isEmpty()
			|| Showcase.overlaps(x0, y0, z0, x1, y1, z1) || Showcase.overlapsTunnel(x0, y0, z0, x1, y1, z1)) {
			return false;
		}
		CavernField field = CavernField.current();
		if (field != null) {
			for (CavernField.Cavern cavern : field.cavernsIn(x0, y0, z0, x1, y1, z1)) {
				if (CaveVillageStructure.hasVillage(cavern)) {
					return false;
				}
			}
		}
		return true;
	}

	/** The box round all the parts, with their walls and the ground under their trestles. */
	public static BoundingBox around(List<Part> parts) {
		BoundingBox all = null;
		for (Part part : parts) {
			BoundingBox box = part.box();
			BoundingBox grown = new BoundingBox(box.minX() - 1, box.minY() - TRESTLE, box.minZ() - 1, box.maxX() + 1, box.maxY() + 1, box.maxZ() + 1);
			if (all == null) {
				all = grown;
			} else {
				all.encapsulate(grown);
			}
		}
		return all;
	}

	// Building ------------------------------------------------------------------------------------

	/** Builds what falls within {@code clip} (a chunk's share). */
	public static void build(WorldGenLevel level, BoundingBox clip, List<Part> parts) {
		List<Part> near = new ArrayList<>();
		for (Part part : parts) {
			if (part.box().inflatedBy(1).intersects(clip)) {
				near.add(part);
			}
		}
		if (near.isEmpty()) {
			return;
		}
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		// Walls that would leak or fall, then the space itself, then what's in it: so joined parts open into each other.
		for (Part part : near) {
			each(part, clip, 1, (x, y, z, along, side, up) -> {
				BlockState state = level.getBlockState(pos.set(x, y, z));
				if (!state.getFluidState().isEmpty() || state.getBlock() instanceof FallingBlock) {
					level.setBlock(pos, Blocks.COBBLED_DEEPSLATE.defaultBlockState(), QUIET);
				}
			});
		}
		for (Part part : near) {
			each(part, clip, 0, (x, y, z, along, side, up) -> {
				if (up >= 0 && inside(part, x, y, z, along, side, up)) {
					level.setBlock(pos.set(x, y, z), Blocks.AIR.defaultBlockState(), QUIET);
				}
			});
		}
		for (Part part : near) {
			each(part, clip, 1, (x, y, z, along, side, up) -> {
				int half = part.kind == ROOM ? ROOM_HALF : part.half();
				if (up == -1 && Math.abs(side) <= half && along >= (part.kind == ROOM ? -half : 0) && along < (part.kind == ROOM ? half + 1 : part.length)) {
					floor(level, part, x, y, z, along, side, pos);
				}
			});
		}
		for (Part part : near) {
			if (part.kind == ROOM) {
				room(level, clip, part, parts, pos);
			} else if (part.kind == GALLERY) {
				gallery(level, clip, part, pos);
			} else if ((part.flags & LIT) != 0) {
				// One lantern from the roof halfway down, if there's a roof there.
				BlockPos lantern = at(part, part.length / 2, 0, GALLERY_HIGH - part.length / 2);
				if (clip.isInside(lantern) && level.getBlockState(pos.setWithOffset(lantern, Direction.UP)).isSolid()) {
					put(level, clip, lantern, Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, true));
				}
			}
		}
	}

	private interface Cell {
		void at(int x, int y, int z, int along, int side, int up);
	}

	/** Each block of a part within the clip, grown by {@code grow}, with where it is in the part; {@code up} is from the floor there. */
	private static void each(Part part, BoundingBox clip, int grow, Cell cell) {
		BoundingBox box = part.box();
		int dx = part.dir.getStepX();
		int dz = part.dir.getStepZ();
		int low = part.kind == STAIRS ? grow + 1 : grow;
		for (int x = Math.max(clip.minX(), box.minX() - grow); x <= Math.min(clip.maxX(), box.maxX() + grow); x++) {
			for (int z = Math.max(clip.minZ(), box.minZ() - grow); z <= Math.min(clip.maxZ(), box.maxZ() + grow); z++) {
				int along = (x - part.x) * dx + (z - part.z) * dz;
				int side = -(x - part.x) * dz + (z - part.z) * dx;
				int floor = part.y - (part.kind == STAIRS ? Math.clamp(along, 0, part.length) : 0);
				for (int y = Math.max(clip.minY(), box.minY() - low); y <= Math.min(clip.maxY(), box.maxY() + grow); y++) {
					cell.at(x, y, z, along, side, y - floor);
				}
			}
		}
	}

	private static double roll(Part part, int x, int y, int z, int salt) {
		return Hashing.unit(Hashing.hash(part.seed * 31L + salt, x, y, z));
	}

	private static boolean inside(Part part, int x, int y, int z, int along, int side, int up) {
		if (part.kind == ROOM) {
			boolean corner = Math.abs(along) == ROOM_HALF && Math.abs(side) == ROOM_HALF;
			boolean edge = Math.abs(along) == ROOM_HALF || Math.abs(side) == ROOM_HALF;
			return up < ROOM_HIGH && !corner && (up < ROOM_HIGH - 1 || !edge || roll(part, x, y, z, 1) < 0.3);
		}
		if (part.kind == STAIRS) {
			return up < GALLERY_HIGH + 1 && Math.abs(side) <= HALF - 1;
		}
		if (up >= part.high() || (up == part.high() - 1 && Math.abs(side) == part.half() && roll(part, x, y, z, 1) < 0.5)) {
			return false;
		}
		// The roof has come down at a blocked end.
		int left = part.length - 1 - along;
		return (part.flags & BLOCKED) == 0 || left > 3 || up > (3 - left) + roll(part, x, 0, z, 2) * 2.0 - 0.5;
	}

	private static void floor(WorldGenLevel level, Part part, int x, int y, int z, int along, int side, BlockPos.MutableBlockPos pos) {
		if (part.kind == STAIRS) {
			if (Math.abs(side) <= HALF - 1) {
				level.setBlock(pos.set(x, y, z), Blocks.COBBLED_DEEPSLATE_STAIRS.defaultBlockState().setValue(StairBlock.FACING, part.dir.getOpposite()), QUIET);
				if (!level.getBlockState(pos.set(x, y - 1, z)).isSolid()) {
					level.setBlock(pos, Blocks.COBBLED_DEEPSLATE.defaultBlockState(), QUIET);
				}
			}
			return;
		}
		BlockState there = level.getBlockState(pos.set(x, y, z));
		double roll = roll(part, x, y, z, 3);
		if (!there.isSolid()) {
			// Over open space: planks, some gone (never along the middle).
			boolean edge = Math.abs(side) == (part.kind == ROOM ? ROOM_HALF : part.half());
			if (side == 0 || roll > (edge ? 0.22 : 0.07)) {
				level.setBlock(pos, Blocks.DARK_OAK_PLANKS.defaultBlockState(), QUIET);
			}
		} else if (roll < 0.16) {
			level.setBlock(pos, Blocks.COBBLED_DEEPSLATE.defaultBlockState(), QUIET);
		} else if (roll < 0.22) {
			level.setBlock(pos, Blocks.DARK_OAK_PLANKS.defaultBlockState(), QUIET);
		} else if (roll < 0.27) {
			level.setBlock(pos, Blocks.COARSE_DIRT.defaultBlockState(), QUIET);
		}
	}

	private static BlockPos at(Part part, int along, int side, int up) {
		int dx = part.dir.getStepX();
		int dz = part.dir.getStepZ();
		return new BlockPos(part.x + dx * along - dz * side, part.y + up, part.z + dz * along + dx * side);
	}

	/** Sets a block if it's in the clip and there's nothing there. */
	private static boolean put(WorldGenLevel level, BoundingBox clip, BlockPos pos, BlockState state) {
		if (!clip.isInside(pos) || !level.getBlockState(pos).isAir()) {
			return false;
		}
		level.setBlock(pos, state, QUIET);
		return true;
	}

	private static BlockState log(Direction.Axis axis) {
		return Blocks.DARK_OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, axis);
	}

	/** A post under a support, down to the ground of an open cavern, if there is any near enough. */
	private static void trestle(WorldGenLevel level, BoundingBox clip, BlockPos top, BlockPos.MutableBlockPos pos) {
		if (!clip.isInside(top)) {
			return;
		}
		int y = top.getY() - 2;
		int end = Math.max(level.getMinY() + 1, y - TRESTLE + 2);
		int ground = Integer.MIN_VALUE;
		for (int at = y; at >= end; at--) {
			if (level.getBlockState(pos.set(top.getX(), at, top.getZ())).isSolid()) {
				ground = at;
				break;
			}
		}
		for (int at = y; at > ground && ground != Integer.MIN_VALUE; at--) {
			level.setBlock(pos.set(top.getX(), at, top.getZ()), log(Direction.Axis.Y), QUIET);
		}
	}

	private static void gallery(WorldGenLevel level, BoundingBox clip, Part part, BlockPos.MutableBlockPos pos) {
		Direction.Axis across = part.dir.getClockWise().getAxis();
		int open = (part.flags & BLOCKED) != 0 ? part.length - 4 : part.length;
		int half = part.half();
		int posts = part.high() - 1;
		for (int along = SUPPORT_EVERY / 2; along < open; along += SUPPORT_EVERY) {
			double state = roll(part, along, 0, 0, 5);
			for (int side = -half; side <= half; side += 2 * half) {
				// One in ten has lost a post, or most of one.
				int high = state < 0.05 && side < 0 ? 0 : state > 0.95 && side > 0 ? 1 : posts;
				trestle(level, clip, at(part, along, side, 0), pos);
				for (int up = 0; up < high; up++) {
					put(level, clip, at(part, along, side, up), log(Direction.Axis.Y));
				}
			}
			for (int side = -half; side <= half; side++) {
				BlockPos beam = at(part, along, side, posts);
				if (clip.isInside(beam) && (state < 0.92 || side <= 0)) {
					level.setBlock(beam, Blocks.STRIPPED_DARK_OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, across), QUIET);
				}
			}
			if ((part.flags & LIT) != 0 && along % LANTERN_EVERY == SUPPORT_EVERY / 2) {
				put(level, clip, at(part, along, 0, posts - 1), Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, true));
			}
		}
		boolean spiders = (part.flags & SPIDERS) != 0;
		int middle = part.length / 2;
		if (spiders) {
			BlockPos spawner = at(part, middle, 0, 0);
			if (clip.isInside(spawner)) {
				level.setBlock(spawner, Blocks.SPAWNER.defaultBlockState(), QUIET);
				if (level.getBlockEntity(spawner) instanceof SpawnerBlockEntity block) {
					block.setEntityId(EntityTypes.CAVE_SPIDER, RandomSource.create(part.seed));
				}
			}
		}
		if ((part.flags & RAILS) != 0) {
			BlockState rail = Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, part.dir.getAxis() == Direction.Axis.X ? RailShape.EAST_WEST : RailShape.NORTH_SOUTH);
			for (int along = 0; along < open; along++) {
				// Missing in stretches, and here and there.
				if (roll(part, along / 5, 0, 0, 10) < 0.25 || roll(part, along, 0, 0, 11) < 0.1) {
					continue;
				}
				BlockPos at = at(part, along, 0, 0);
				if (clip.isInside(at) && level.getBlockState(pos.setWithOffset(at, Direction.DOWN)).isSolid()) {
					put(level, clip, at, rail);
				}
			}
		}
		each(part, clip, 0, (x, y, z, along, side, up) -> {
			boolean edge = up == part.high() - 1 || Math.abs(side) == half;
			double chance = spiders && Math.abs(along - middle) <= 5 ? 0.42 : edge ? 0.035 : 0.0;
			if (roll(part, x, y, z, 12) < chance) {
				put(level, clip, new BlockPos(x, y, z), Blocks.COBWEB.defaultBlockState());
			}
		});
	}

	private static void room(WorldGenLevel level, BoundingBox clip, Part part, List<Part> parts, BlockPos.MutableBlockPos pos) {
		int in = ROOM_HALF - 1;
		int top = ROOM_HIGH - 1;
		for (int a = -in; a <= in; a += 2 * in) {
			for (int b = -in; b <= in; b += 2 * in) {
				trestle(level, clip, at(part, a, b, 0), pos);
				for (int up = 0; up < top; up++) {
					put(level, clip, at(part, a, b, up), log(Direction.Axis.Y));
				}
			}
		}
		for (int i = -in; i <= in; i++) {
			for (int edge = -in; edge <= in; edge += 2 * in) {
				BlockPos one = at(part, i, edge, top);
				BlockPos two = at(part, edge, i, top);
				BlockState beam = Blocks.STRIPPED_DARK_OAK_LOG.defaultBlockState();
				if (clip.isInside(one)) {
					level.setBlock(one, beam.setValue(RotatedPillarBlock.AXIS, part.dir.getAxis()), QUIET);
				}
				if (clip.isInside(two)) {
					level.setBlock(two, beam.setValue(RotatedPillarBlock.AXIS, part.dir.getClockWise().getAxis()), QUIET);
				}
			}
		}
		// A lantern on a chain from the middle of the roof.
		if ((part.flags & LIT) != 0) {
			put(level, clip, at(part, 0, 0, top), Blocks.IRON_CHAIN.defaultBlockState());
			put(level, clip, at(part, 0, 0, top - 1), Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, true));
		}
		// What it was for: a heap of ore, a workshop, or a store.
		double use = roll(part, 0, 0, 0, 6);
		if (use < 0.35) {
			for (int a = -2; a <= 1; a++) {
				for (int b = -2; b <= 1; b++) {
					double heap = roll(part, a, b, 0, 7);
					int high = Math.abs(a * 2 + 1) + Math.abs(b * 2 + 1) <= 2 ? 2 : heap < 0.6 ? 1 : 0;
					for (int up = 0; up < high; up++) {
						double kind = roll(part, a, b, up, 8);
						put(level, clip, at(part, a, b, up), (kind < 0.55 ? Blocks.COBBLED_DEEPSLATE : kind < 0.72 ? Blocks.DEEPSLATE_COAL_ORE
							: kind < 0.88 ? Blocks.DEEPSLATE_IRON_ORE : kind < 0.97 ? Blocks.DEEPSLATE_GOLD_ORE : Blocks.DEEPSLATE_DIAMOND_ORE).defaultBlockState());
					}
				}
			}
		}
		// Things to use and take, in a row along a wall with nothing opening through it.
		Direction wall = blankWall(level, part, parts, pos);
		if (wall != null) {
			Direction out = wall.getOpposite();
			BlockState furnace = Blocks.FURNACE.defaultBlockState().setValue(FurnaceBlock.FACING, out);
			BlockState chest = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, out);
			BlockState barrel = Blocks.BARREL.defaultBlockState().setValue(BarrelBlock.FACING, Direction.UP);
			BlockState onSide = Blocks.BARREL.defaultBlockState().setValue(BarrelBlock.FACING, out);
			if (use < 0.35) {
				stock(level, clip, part, against(part, wall, 1, 0), chest, true);
				stock(level, clip, part, against(part, wall, 2, 0), barrel, false);
			} else if (use < 0.62) {
				stock(level, clip, part, against(part, wall, -2, 0), Blocks.SMITHING_TABLE.defaultBlockState(), false);
				stock(level, clip, part, against(part, wall, -1, 0), Blocks.CRAFTING_TABLE.defaultBlockState(), false);
				stock(level, clip, part, against(part, wall, 0, 0), furnace, false);
				stock(level, clip, part, against(part, wall, 1, 0), furnace, false);
				stock(level, clip, part, against(part, wall, 2, 0), barrel, true);
			} else if (use < 0.88) {
				stock(level, clip, part, against(part, wall, -2, 0), barrel, false);
				stock(level, clip, part, against(part, wall, -1, 0), chest, true);
				stock(level, clip, part, against(part, wall, 1, 0), barrel, true);
				stock(level, clip, part, against(part, wall, 2, 0), barrel, false);
				stock(level, clip, part, against(part, wall, 2, 1), onSide, false);
			} else {
				// What's left of a store that copper golems kept.
				stock(level, clip, part, against(part, wall, -2, 0), Blocks.COPPER_CHEST.weathering().oxidized().defaultBlockState().setValue(ChestBlock.FACING, out), true);
				stock(level, clip, part, against(part, wall, 0, 0), Blocks.COPPER_GOLEM_STATUE.weathering().oxidized().defaultBlockState()
					.setValue(CopperGolemStatueBlock.FACING, out).setValue(CopperGolemStatueBlock.POSE, CopperGolemStatueBlock.Pose.SITTING), false);
				stock(level, clip, part, against(part, wall, 2, 0), chest, true);
			}
		}
		each(part, clip, 0, (x, y, z, along, side, up) -> {
			if (up >= top - 1 && Math.max(Math.abs(along), Math.abs(side)) >= in && roll(part, x, y, z, 12) < 0.12) {
				put(level, clip, new BlockPos(x, y, z), Blocks.COBWEB.defaultBlockState());
			}
		});
	}

	/** A place at the foot of a room's wall: {@code across} from the middle of it, {@code up} from the floor. */
	private static BlockPos against(Part part, Direction wall, int across, int up) {
		Direction along = wall.getClockWise();
		return new BlockPos(part.x + wall.getStepX() * ROOM_HALF + along.getStepX() * across, part.y + up,
			part.z + wall.getStepZ() * ROOM_HALF + along.getStepZ() * across);
	}

	/** A wall of a room that no other part opens through and no cavern has cut into, or null. The same one for every chunk. */
	private static Direction blankWall(WorldGenLevel level, Part room, List<Part> parts, BlockPos.MutableBlockPos pos) {
		int first = (int) (roll(room, 0, 0, 0, 9) * 4.0);
		for (int i = 0; i < 4; i++) {
			Direction wall = Direction.from2DDataValue((first + i) % 4);
			BlockPos one = against(room, wall, -ROOM_HALF, 0).relative(wall);
			BlockPos two = against(room, wall, ROOM_HALF, 3).relative(wall);
			BoundingBox behind = BoundingBox.fromCorners(one, two);
			boolean blank = true;
			for (Part other : parts) {
				if (other != room && other.box().intersects(behind)) {
					blank = false;
					break;
				}
			}
			for (int across = -2; across <= 2 && blank; across++) {
				for (int up = -1; up <= 1 && blank; up++) {
					pos.set(against(room, wall, across, up));
					if (up >= 0) {
						pos.move(wall);
					}
					blank = level.getBlockState(pos).isSolid();
				}
			}
			if (blank) {
				return wall;
			}
		}
		return null;
	}

	private static void stock(WorldGenLevel level, BoundingBox clip, Part part, BlockPos pos, BlockState state, boolean loot) {
		if (put(level, clip, pos, state) && (loot || state.is(Blocks.BARREL))) {
			RandomizableContainer.setBlockEntityLootTable(level, RandomSource.create(Hashing.hash(part.seed, pos.getX(), pos.getY(), pos.getZ())), pos, loot ? LOOT : SUPPLIES);
		}
	}
}
