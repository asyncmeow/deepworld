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
	static final int GALLERY = 0;
	static final int ROOM = 1;
	static final int STAIRS = 2;
	static final int RAILS = 1;
	static final int SPIDERS = 2;
	static final int BLOCKED = 4;
	/** A gallery reaches this far to each side of its middle, a room to each side of its. */
	private static final int HALF = 2;
	private static final int ROOM_HALF = 4;
	private static final int GALLERY_HIGH = 4;
	private static final int ROOM_HIGH = 6;
	/** Rock kept between parts that aren't joined. */
	private static final int APART = 3;
	private static final int SUPPORT_EVERY = 6;
	/** Trestles reach down this far for ground to stand on. */
	private static final int TRESTLE = 30;
	private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

	/**
	 * One part. A gallery or stairs starts at x, y, z (the lowest air at its middle) and runs {@code length} blocks along
	 * {@code dir}; stairs go down a block with each step. A room's x, y, z is the middle of its floor.
	 */
	public record Part(int kind, int x, int y, int z, Direction dir, int length, int flags, int seed) {
		public BoundingBox box() {
			if (this.kind == ROOM) {
				return new BoundingBox(this.x - ROOM_HALF, this.y, this.z - ROOM_HALF, this.x + ROOM_HALF, this.y + ROOM_HIGH - 1, this.z + ROOM_HALF);
			}
			int endX = this.x + this.dir.getStepX() * (this.length - 1);
			int endZ = this.z + this.dir.getStepZ() * (this.length - 1);
			int wideX = Math.abs(this.dir.getStepZ()) * HALF;
			int wideZ = Math.abs(this.dir.getStepX()) * HALF;
			int drop = this.kind == STAIRS ? this.length : 0;
			return new BoundingBox(Math.min(this.x, endX) - wideX, this.y - drop, Math.min(this.z, endZ) - wideZ,
				Math.max(this.x, endX) + wideX, this.y + GALLERY_HIGH - 1, Math.max(this.z, endZ) + wideZ);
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
		return plan(seed, start, dir, most, 38, allowed);
	}

	/** The biggest of several mines tried in a tight space, with shorter galleries. */
	static List<Part> planTight(long seed, BlockPos start, Direction dir, int most, Predicate<BoundingBox> allowed) {
		List<Part> best = List.of();
		for (int i = 0; i < 24 && best.size() < most; i++) {
			List<Part> parts = plan(Hashing.hash(seed, i, 0, 0), start, dir, most, 20, allowed);
			if (parts.size() > best.size()) {
				best = parts;
			}
		}
		return best;
	}

	private static List<Part> plan(long seed, BlockPos start, Direction dir, int most, int longest, Predicate<BoundingBox> allowed) {
		RandomSource random = RandomSource.create(seed);
		List<Part> parts = new ArrayList<>();
		List<End> ends = new ArrayList<>();
		ends.add(new End(start.getX(), start.getY(), start.getZ(), dir, 0, null));
		while (!ends.isEmpty() && parts.size() < most) {
			// Mostly the oldest end, so it spreads out evenly.
			End end = ends.remove(random.nextInt(Math.min(3, ends.size())));
			Part gallery = null;
			for (int length : new int[]{longest * 2 / 5 + random.nextInt(longest * 3 / 5), 12, 8}) {
				Part part = new Part(GALLERY, end.x, end.y, end.z, end.dir, length,
					(random.nextFloat() < 0.65F ? RAILS : 0) | (end.depth > 0 && length > 10 && random.nextFloat() < 0.12F ? SPIDERS : 0), random.nextInt());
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
				Direction side = random.nextBoolean() ? end.dir.getClockWise() : end.dir.getCounterClockWise();
				int at = 8 + SUPPORT_EVERY * random.nextInt((gallery.length - 12) / SUPPORT_EVERY + 1);
				ends.add(new End(end.x + end.dir.getStepX() * at + side.getStepX() * (HALF + 1), end.y,
					end.z + end.dir.getStepZ() * at + side.getStepZ() * (HALF + 1), side, end.depth + 1, gallery));
			}
			int x = end.x + end.dir.getStepX() * gallery.length;
			int z = end.z + end.dir.getStepZ() * gallery.length;
			float roll = random.nextFloat();
			boolean joined = false;
			if (roll < 0.62F || end.depth == 0) {
				Part room = new Part(ROOM, x + end.dir.getStepX() * ROOM_HALF, end.y, z + end.dir.getStepZ() * ROOM_HALF, end.dir, 0, 0, random.nextInt());
				if (fits(room, gallery, parts, allowed)) {
					parts.add(gallery);
					parts.add(room);
					joined = true;
					for (Direction way : new Direction[]{end.dir, end.dir.getClockWise(), end.dir.getCounterClockWise()}) {
						if (random.nextFloat() < 0.75F) {
							ends.add(new End(room.x + way.getStepX() * (ROOM_HALF + 1), end.y, room.z + way.getStepZ() * (ROOM_HALF + 1), way, end.depth + 1, room));
						}
					}
				}
			} else if (roll < 0.88F) {
				Part stairs = new Part(STAIRS, x, end.y, z, end.dir, 7 + random.nextInt(4), 0, random.nextInt());
				if (fits(stairs, gallery, parts, allowed)) {
					parts.add(gallery);
					parts.add(stairs);
					joined = true;
					ends.add(new End(x + end.dir.getStepX() * stairs.length, end.y - stairs.length, z + end.dir.getStepZ() * stairs.length, end.dir, end.depth + 1, stairs));
				}
			}
			if (!joined) {
				parts.add(new Part(GALLERY, gallery.x, gallery.y, gallery.z, gallery.dir, gallery.length, gallery.flags | BLOCKED, gallery.seed));
			}
		}
		return parts;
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
				int half = part.kind == ROOM ? ROOM_HALF : HALF;
				if (up == -1 && Math.abs(side) <= half && along >= (part.kind == ROOM ? -half : 0) && along < (part.kind == ROOM ? half + 1 : part.length)) {
					floor(level, part, x, y, z, along, side, pos);
				}
			});
		}
		for (Part part : near) {
			if (part.kind == ROOM) {
				room(level, clip, part, pos);
			} else if (part.kind == GALLERY) {
				gallery(level, clip, part, pos);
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
				int floor = part.y - (part.kind == STAIRS ? Math.clamp(along + 1, 0, part.length) : 0);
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
		if (up >= GALLERY_HIGH || (up == GALLERY_HIGH - 1 && Math.abs(side) == HALF && roll(part, x, y, z, 1) < 0.5)) {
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
			boolean edge = Math.abs(side) == HALF;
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
		for (int along = SUPPORT_EVERY / 2; along < open; along += SUPPORT_EVERY) {
			double state = roll(part, along, 0, 0, 5);
			for (int side = -HALF; side <= HALF; side += 2 * HALF) {
				// One in ten has lost a post, or most of one.
				int high = state < 0.05 && side < 0 ? 0 : state > 0.95 && side > 0 ? 1 : 3;
				trestle(level, clip, at(part, along, side, 0), pos);
				for (int up = 0; up < high; up++) {
					put(level, clip, at(part, along, side, up), log(Direction.Axis.Y));
				}
			}
			for (int side = -HALF; side <= HALF; side++) {
				BlockPos beam = at(part, along, side, 3);
				if (clip.isInside(beam) && (state < 0.92 || side <= 0)) {
					level.setBlock(beam, Blocks.STRIPPED_DARK_OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, across), QUIET);
				}
			}
			if (roll(part, along, 0, 0, 6) < 0.16) {
				put(level, clip, at(part, along, 0, 2), Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, true));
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
		// A chest against the wall between two supports.
		if (spiders || roll(part, 0, 0, 0, 7) < 0.45) {
			int along = Math.min(open - 2, 1 + SUPPORT_EVERY * (int) (1 + roll(part, 0, 0, 0, 8) * Math.max(1, (open - 8) / SUPPORT_EVERY)));
			int side = roll(part, 0, 0, 0, 9) < 0.5 ? -HALF : HALF;
			Direction in = side < 0 ? part.dir.getClockWise() : part.dir.getCounterClockWise();
			BlockPos chest = at(part, along, side, 0);
			if (clip.isInside(chest) && level.getBlockState(pos.setWithOffset(chest, Direction.DOWN)).isSolid()
				&& put(level, clip, chest, Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, in))) {
				RandomizableContainer.setBlockEntityLootTable(level, RandomSource.create(part.seed + 1L), chest, LOOT);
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
			boolean edge = up == GALLERY_HIGH - 1 || Math.abs(side) == HALF;
			double chance = spiders && Math.abs(along - middle) <= 5 ? 0.42 : edge ? 0.035 : 0.0;
			if (roll(part, x, y, z, 12) < chance) {
				put(level, clip, new BlockPos(x, y, z), Blocks.COBWEB.defaultBlockState());
			}
		});
	}

	private static void room(WorldGenLevel level, BoundingBox clip, Part part, BlockPos.MutableBlockPos pos) {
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
		if (roll(part, 0, 0, 0, 5) < 0.7) {
			put(level, clip, at(part, 0, 0, top), Blocks.IRON_CHAIN.defaultBlockState());
			put(level, clip, at(part, 0, 0, top - 1), Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, true));
		}
		// What it was for: a heap of ore, a workshop, or a store.
		double use = roll(part, 0, 0, 0, 6);
		int corner = in - 1;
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
		} else if (use < 0.65) {
			put(level, clip, at(part, corner, in, 0), Blocks.CRAFTING_TABLE.defaultBlockState());
			put(level, clip, at(part, corner - 1, in, 0), Blocks.FURNACE.defaultBlockState().setValue(FurnaceBlock.FACING, part.dir.getCounterClockWise()));
			put(level, clip, at(part, -corner, in, 0), Blocks.SMITHING_TABLE.defaultBlockState());
			barrel(level, clip, part, at(part, corner, -in, 0));
		} else if (use < 0.85) {
			barrel(level, clip, part, at(part, corner, in, 0));
			put(level, clip, at(part, corner - 1, in, 0), Blocks.BARREL.defaultBlockState().setValue(BarrelBlock.FACING, Direction.UP));
			put(level, clip, at(part, corner, in, 1), Blocks.BARREL.defaultBlockState().setValue(BarrelBlock.FACING, part.dir.getOpposite()));
			put(level, clip, at(part, -corner, -in, 0), Blocks.BARREL.defaultBlockState().setValue(BarrelBlock.FACING, Direction.UP));
		}
		each(part, clip, 0, (x, y, z, along, side, up) -> {
			if (up >= top - 1 && Math.max(Math.abs(along), Math.abs(side)) >= in && roll(part, x, y, z, 12) < 0.12) {
				put(level, clip, new BlockPos(x, y, z), Blocks.COBWEB.defaultBlockState());
			}
		});
	}

	private static void barrel(WorldGenLevel level, BoundingBox clip, Part part, BlockPos pos) {
		if (put(level, clip, pos, Blocks.BARREL.defaultBlockState().setValue(BarrelBlock.FACING, Direction.UP))) {
			RandomizableContainer.setBlockEntityLootTable(level, RandomSource.create(part.seed + 2L), pos, LOOT);
		}
	}
}
