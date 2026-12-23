package dev.deepworld.worldgen;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.AnvilBlock;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CandleBlock;
import net.minecraft.world.level.block.CaveVines;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.GrindstoneBlock;
import net.minecraft.world.level.block.LayeredCauldronBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.WallBannerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.level.storage.loot.LootTable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The Last Village in its caves ({@link TownShape}), built one chunk's share at a time (everything is laid out from the seed, so
 * all chunks agree), in the cave villages' style ({@link DugVillage}).
 *
 * <p>The big chamber has the bell and well in the middle, eight halls dug into the foot of its walls (library, temple, meeting
 * hall, smithy, butcher, two workshops, storage), and houses along the two terraces above them, joined by steps and by bridges
 * where the galleries cut through. More houses line the galleries. Where the galleries meet are the markets, a wheat field and
 * the way in from the hole; at the loop's corners the tree farm, the fields, the pens and the mushrooms. A bell hangs in every
 * part: villagers only look for a meeting point within 48 blocks, and a bell takes at most 32 of them.
 */
final class TownBuilder extends DugVillage {
	private enum Hall {
		LIBRARY, TEMPLE, MEETING, SMITHY, BUTCHER, MASONS, WEAVERS, STORAGE
	}

	private enum Corner {
		TREES, WHEAT, PENS, MUSHROOMS
	}

	private static final Look MANGROVE = new Look(Blocks.MANGROVE_PLANKS, Blocks.MANGROVE_LOG, Blocks.MANGROVE_SLAB, Blocks.MANGROVE_STAIRS,
		Blocks.MANGROVE_FENCE, Blocks.MANGROVE_DOOR, Blocks.MUD_BRICKS.defaultBlockState(), Blocks.PACKED_MUD.defaultBlockState(),
		DyeColor.RED, TreeFarm.Species.SPRUCE, 1.0F);
	private static final Look[] LOOKS = {SPRUCE, DARK_OAK, MANGROVE, BIRCH};

	/** What people work at in their homes, and the job each gives. */
	private static final Block[] HOME_STATIONS = {Blocks.COMPOSTER, Blocks.BARREL, Blocks.FLETCHING_TABLE, Blocks.LOOM, Blocks.STONECUTTER, Blocks.CAULDRON};
	private static final List<ResourceKey<VillagerProfession>> HOME_JOBS = List.of(VillagerProfession.FARMER, VillagerProfession.FISHERMAN,
		VillagerProfession.FLETCHER, VillagerProfession.SHEPHERD, VillagerProfession.MASON, VillagerProfession.LEATHERWORKER);

	/** Homes on the first and second terraces, along the galleries out of the middle, and round the loop; two people in this many. */
	private static final int[] HOMES = {7, 5, 5, 7};
	private static final int SHARED = 2;

	/** The halls: how far from the middle of their side, half their width, and their height. */
	private static final int HALL_ASIDE = 16;
	private static final int HALL_HALF = 5;
	private static final int HALL_TALL = 4;
	/** The steps up to the terraces, from the middle of their side, and the bridges, from the middle of the chamber. */
	private static final int STEPS_ASIDE = 26;
	private static final int[] BRIDGES = {TownShape.PLAZA + 3, TownShape.PLAZA + TownShape.TERRACE + 3};
	private static final int PLAZA_RADIUS = 9;

	/** One home, whether it's up on a terrace, and the jobs of who lives there. */
	private record Home(Plot plot, boolean terrace, int[] jobs) {
	}

	private final TownShape shape;
	private final long seed;
	private final List<Plot> halls = new ArrayList<>();
	private final List<Hall> hallKinds = new ArrayList<>(List.of(Hall.values()));
	private final List<Corner> corners = new ArrayList<>(List.of(Corner.values()));
	private final List<Home> homes = new ArrayList<>();
	private final Direction entry;
	/** Which of the other three junctions has the wheat field; the others have markets. */
	private final int wheatJunction;
	/** Columns of steps and bridges, kept clear of railings. */
	private final LongOpenHashSet ways = new LongOpenHashSet();

	TownBuilder(WorldGenLevel level, BoundingBox chunkBB, TownShape shape, Direction entry, long seed) {
		super(level, chunkBB, seed);
		this.shape = shape;
		this.seed = seed;
		this.entry = entry;
		RandomSource random = RandomSource.create(seed ^ 0x7031L);
		this.wheatJunction = 1 + random.nextInt(3);
		shuffle(this.hallKinds, random);
		shuffle(this.corners, random);
		this.layOut(random);
	}

	private static void shuffle(List<?> list, RandomSource random) {
		for (int i = list.size() - 1; i > 0; i--) {
			Collections.swap(list, i, random.nextInt(i + 1));
		}
	}

	private void layOut(RandomSource random) {
		int base = this.shape.plazaFloor();
		for (int i = 0; i < 4; i++) {
			Direction side = TownShape.side(i);
			for (int sign = -1; sign <= 1; sign += 2) {
				Look look = LOOKS[random.nextInt(3)];
				Hall kind = this.hallKinds.get(this.halls.size());
				if (kind == Hall.TEMPLE) {
					look = BIRCH;
				} else if (kind == Hall.LIBRARY || kind == Hall.SMITHY) {
					look = DARK_OAK;
				}
				BlockPos door = this.wall(this.shape.at(side, TownShape.PLAZA - 9, sign * HALL_ASIDE), side, base).atY(base);
				this.halls.add(new Plot(door, side, side.getClockWise(), 0, TWO_ROOMS, HALL_HALF, HALL_TALL, look));
			}
		}
		// Where homes could go, in the order of HOMES: {side, across, sign or way in, along}.
		List<List<Plot>> sites = List.of(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
		for (int i = 0; i < 4; i++) {
			Direction side = TownShape.side(i);
			Direction next = side.getClockWise();
			for (int across : new int[]{-21, -12, 12, 21}) {
				for (int terrace = 1; terrace <= 2; terrace++) {
					int y = base + terrace * TownShape.STEP;
					BlockPos from = this.shape.at(side, TownShape.PLAZA + (terrace - 1) * TownShape.TERRACE + 3, across);
					sites.get(terrace - 1).add(this.plot(from, side, next, 0, y, random));
				}
			}
			for (int sign = -1; sign <= 1; sign += 2) {
				sites.get(2).add(this.plot(this.shape.at(side, 54, 0), sign > 0 ? next : next.getOpposite(), side, 0, Integer.MIN_VALUE, random));
				if (i == this.shape.closedSide && sign == this.shape.closedWay) {
					continue;
				}
				for (int along : new int[]{26, 42}) {
					for (int way = -1; way <= 1; way += 2) {
						sites.get(3).add(this.plot(this.shape.at(side, TownShape.LOOP, sign * along), way > 0 ? side : side.getOpposite(),
							random.nextBoolean() ? next : next.getOpposite(), random.nextInt(5) < 2 ? RAISED : 0, Integer.MIN_VALUE, random));
					}
				}
			}
		}
		int job = random.nextInt(HOME_STATIONS.length);
		int shared = SHARED;
		for (int group = 0; group < sites.size(); group++) {
			List<Plot> plots = sites.get(group);
			shuffle(plots, random);
			int left = HOMES[group];
			for (Plot plot : plots) {
				if (left == 0) {
					break;
				}
				left--;
				boolean two = plot.depth == TWO_ROOMS && shared > 0;
				if (two) {
					shared--;
				}
				this.homes.add(new Home(plot, group < 2, two ? new int[]{job % 6, (job + 1) % 6} : new int[]{job % 6}));
				job += two ? 2 : 1;
			}
		}
	}

	/** From an open column, the first rock in this direction, at head height over {@code y} (or over the floor there). */
	private BlockPos wall(BlockPos from, Direction in, int y) {
		BlockPos at = from;
		for (int i = 0; i < 16; i++) {
			int floor = y == Integer.MIN_VALUE ? this.shape.floor(at.getX(), at.getZ()) : y;
			if (!this.shape.open(at.getX(), floor + 2, at.getZ())) {
				return at;
			}
			at = at.relative(in);
		}
		return at;
	}

	/** A home's plot, dug in from the wall found from {@code from}; its floor at {@code y}, or that of the cave in front. */
	private Plot plot(BlockPos from, Direction in, Direction along, int raised, int y, RandomSource random) {
		BlockPos wall = this.wall(from, in, y);
		int ground = y;
		if (y == Integer.MIN_VALUE) {
			BlockPos front = wall.relative(in.getOpposite());
			ground = this.shape.floor(front.getX(), front.getZ());
			if (raised > 0) {
				// From the ground at the foot of its steps, which can be lower than by its front.
				for (int out = 2; out <= 3; out++) {
					BlockPos foot = wall.relative(in.getOpposite(), out).relative(along, 7);
					ground = Math.min(ground, this.shape.floor(foot.getX(), foot.getZ()));
				}
			}
		}
		return new Plot(wall.atY(ground + raised), in, along, raised, random.nextInt(2) == 0 ? TWO_ROOMS : ROOM, 3, 3, LOOKS[random.nextInt(LOOKS.length)]);
	}

	void build() {
		this.paths();
		this.plaza();
		for (int i = 0; i < 4; i++) {
			this.junction(i);
			this.corner(i);
		}
		// From the top down: the upper houses' footings go through the halls' rock.
		List<Home> down = new ArrayList<>(this.homes);
		down.sort((a, b) -> b.plot.door.getY() - a.plot.door.getY());
		for (Home home : down) {
			this.home(home);
		}
		for (int i = 0; i < this.halls.size(); i++) {
			this.hall(this.halls.get(i), this.hallKinds.get(i));
		}
		this.terraces();
		this.lights();
	}

	@Override
	boolean open(BlockPos pos) {
		return this.shape.open(pos);
	}

	/** The top solid block of the floor at a point of the plan. */
	private BlockPos ground(Direction side, double out, double along) {
		return this.ground(this.shape.at(side, out, along));
	}

	private BlockPos ground(BlockPos column) {
		return column.atY(this.shape.floor(column.getX(), column.getZ()));
	}

	// Paths and the plaza -----------------------------------------------------------------------

	private void pave(BlockPos column) {
		BlockPos at = this.ground(column);
		if (this.shape.open(at.above())) {
			this.set(at, this.paving(at.getX(), at.getY(), at.getZ()));
		}
	}

	/** A path three wide between two points of the plan, with frayed edges. */
	private void trail(Direction side, double out, double along, double toOut, double toAlong) {
		double length = Math.hypot(toOut - out, toAlong - along);
		int steps = (int) Math.ceil(length * 1.6);
		for (int i = 0; i <= steps; i++) {
			double t = steps == 0 ? 0.0 : (double) i / steps;
			BlockPos middle = this.shape.at(side, out + (toOut - out) * t, along + (toAlong - along) * t);
			for (int dx = -1; dx <= 1; dx++) {
				for (int dz = -1; dz <= 1; dz++) {
					BlockPos at = middle.offset(dx, 0, dz);
					if (dx == 0 && dz == 0 || this.roll(at.getX(), 7, at.getZ()) < 0.7) {
						this.pave(at);
					}
				}
			}
		}
	}

	private void paths() {
		for (int i = 0; i < 4; i++) {
			Direction side = TownShape.side(i);
			this.trail(side, PLAZA_RADIUS, 0, TownShape.LOOP, 0);
			this.trail(side, TownShape.PLAZA - 7, -21, TownShape.PLAZA - 7, 21);
			for (int way = -1; way <= 1; way += 2) {
				if (i != this.shape.closedSide || way != this.shape.closedWay) {
					this.trail(side, TownShape.LOOP, 0, TownShape.LOOP, way * TownShape.LOOP);
				}
			}
		}
		for (Home home : this.homes) {
			// The terraces are too narrow for paths.
			if (!home.terrace) {
				this.doorPath(home.plot);
			}
		}
		for (Plot hall : this.halls) {
			this.doorPath(hall);
		}
	}

	/** From a door (or the foot of its steps) out to the path past it. */
	private void doorPath(Plot plot) {
		int a = plot.raised > 0 ? 7 : 0;
		int level = plot.door.getY() - plot.raised;
		for (int b = -1; b >= -6; b--) {
			for (int side = 0; side <= 1; side++) {
				BlockPos at = plot.at(a + side, 0, b);
				if (Math.abs(this.shape.floor(at.getX(), at.getZ()) - level) <= 4) {
					this.pave(at);
				}
			}
		}
	}

	private void plaza() {
		int y = this.shape.plazaFloor();
		BlockPos middle = this.shape.at(0.0, 0.0).atY(y);
		for (int dx = -PLAZA_RADIUS; dx <= PLAZA_RADIUS; dx++) {
			for (int dz = -PLAZA_RADIUS; dz <= PLAZA_RADIUS; dz++) {
				int d2 = dx * dx + dz * dz;
				if (d2 > PLAZA_RADIUS * PLAZA_RADIUS + 4) {
					continue;
				}
				BlockPos at = middle.offset(dx, 0, dz);
				this.set(at, d2 > 60 ? Blocks.POLISHED_DEEPSLATE.defaultBlockState()
					: dx == 0 || dz == 0 || Math.abs(dx) == Math.abs(dz) ? Blocks.CHISELED_STONE_BRICKS.defaultBlockState()
					: this.roll(at.getX(), y, at.getZ()) < 0.2 ? Blocks.CRACKED_STONE_BRICKS.defaultBlockState() : Blocks.STONE_BRICKS.defaultBlockState());
			}
		}
		this.set(middle.above(), Blocks.STRIPPED_SPRUCE_LOG.defaultBlockState());
		this.set(middle.above(2), Blocks.STRIPPED_SPRUCE_LOG.defaultBlockState());
		this.set(middle.above(3), Blocks.BELL.defaultBlockState());
		// The well: a stone rim round water, and a roof on two posts with a lantern under it.
		BlockPos well = middle.offset(5, 0, 0);
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				BlockPos at = well.offset(dx, 0, dz);
				if (dx != 0 || dz != 0) {
					this.set(at, Blocks.COBBLED_DEEPSLATE.defaultBlockState());
					this.set(at.above(), Blocks.COBBLED_DEEPSLATE.defaultBlockState());
				}
				this.set(at.above(4), Blocks.SPRUCE_SLAB.defaultBlockState());
			}
		}
		for (int post = -1; post <= 1; post += 2) {
			this.set(well.offset(0, 2, post), Blocks.SPRUCE_FENCE.defaultBlockState());
			this.set(well.offset(0, 3, post), Blocks.SPRUCE_FENCE.defaultBlockState());
		}
		this.set(well, Blocks.WATER.defaultBlockState());
		this.set(well.below(), Blocks.WATER.defaultBlockState());
		this.set(well.above(), Blocks.WATER.defaultBlockState());
		this.set(well.above(3), hanging());
		for (int i = 0; i < 4; i++) {
			Direction side = TownShape.side(i);
			this.lampPost(this.ground(side, 7, 5), SPRUCE);
			this.lampPost(this.ground(side, 18, -4), SPRUCE);
			this.lampPost(this.ground(side, 18, 12), SPRUCE);
		}
	}

	private void bellPost(BlockPos ground) {
		this.set(ground, Blocks.STONE_BRICKS.defaultBlockState());
		this.set(ground.above(), Blocks.STRIPPED_SPRUCE_LOG.defaultBlockState());
		this.set(ground.above(2), Blocks.BELL.defaultBlockState());
	}

	// Where galleries meet ----------------------------------------------------------------------

	private void junction(int i) {
		Direction side = TownShape.side(i);
		this.bellPost(this.ground(side, 70, 5));
		this.lampPost(this.ground(side, 71, -7), SPRUCE);
		int turn = Math.floorMod(i - this.entry.get2DDataValue(), 4);
		if (turn == 0) {
			// The way in from the hole.
			this.lampPost(this.ground(side, 78, 5), SPRUCE);
			this.trail(side, TownShape.LOOP, 0, 82, 0);
			return;
		}
		BlockPos middle = this.ground(side, 76, 0);
		if (turn == this.wheatJunction) {
			this.wheat(middle);
		} else {
			this.trail(side, TownShape.LOOP, 0, 73, 0);
			this.market(new Plot(middle, side, side.getClockWise(), 0, 0, 0, 0, SPRUCE));
		}
	}

	private void corner(int i) {
		Direction side = TownShape.side(i);
		Direction next = side.getClockWise();
		this.bellPost(this.ground(side, 70, 70));
		BlockPos first = this.ground(side, 81, 72);
		BlockPos second = this.ground(side, 72, 81);
		switch (this.corners.get(i)) {
			case TREES -> {
				this.trail(side, TownShape.LOOP, TownShape.LOOP, 77, 71);
				TreeFarm.build(this.level, this.chunkBB, this.ground(side, 77, 77), side, next.getOpposite(), 4,
					Hashing.hash(this.seed, i, 0, 5), TreeFarm.Species.SPRUCE, TreeFarm.Species.DARK_OAK);
			}
			case WHEAT -> {
				this.wheat(first);
				this.wheat(second);
			}
			case PENS -> {
				this.trail(side, TownShape.LOOP, TownShape.LOOP, 81, 66);
				this.trail(side, TownShape.LOOP, TownShape.LOOP, 66, 81);
				this.pen(new Plot(first, next, side, 0, 0, 0, 0, SPRUCE));
				this.pen(new Plot(second, side, next, 0, 0, 0, 0, SPRUCE));
			}
			case MUSHROOMS -> {
				this.mushroomFarm(first.getX(), first.getY(), first.getZ(), Hashing.hash(this.seed, i, 1, 6));
				this.mushroomFarm(second.getX(), second.getY(), second.getZ(), Hashing.hash(this.seed, i, 2, 6));
			}
		}
	}

	private void wheat(BlockPos middle) {
		CaveVillagePiece.wheatField(this.level, this.chunkBB, Blocks.SPRUCE_LOG.defaultBlockState(), middle.getX(), middle.getY(), middle.getZ(),
			Hashing.hash(this.seed, middle.getX(), 0, middle.getZ()));
	}

	/** Two open stalls under wool roofs, with counters and goods. */
	private void market(Plot plot) {
		DyeColor[] colours = {DyeColor.RED, DyeColor.YELLOW, DyeColor.BLUE, DyeColor.GREEN, DyeColor.ORANGE};
		Block[] goods = {Blocks.PUMPKIN, Blocks.MELON, Blocks.HAY_BLOCK, Blocks.BROWN_MUSHROOM_BLOCK};
		for (int a = -4; a <= 4; a++) {
			for (int b = -2; b <= 2; b++) {
				plot.put(a, 0, b, Blocks.STONE_BRICKS);
				for (int up = 1; up <= 4; up++) {
					plot.put(a, up, b, AIR);
				}
			}
		}
		for (int stall = -1; stall <= 1; stall += 2) {
			BlockPos pick = plot.at(stall * 2, 0, 0);
			DyeColor colour = colours[(int) (this.roll(pick.getX(), 1, pick.getZ()) * colours.length)];
			for (int out = 1; out <= 4; out++) {
				int a = stall * out;
				boolean post = out == 1 || out == 4;
				for (int b = -2; b <= 2; b++) {
					if (post && Math.abs(b) == 2) {
						plot.put(a, 1, b, Blocks.SPRUCE_FENCE);
						plot.put(a, 2, b, Blocks.SPRUCE_FENCE);
					}
					plot.put(a, 3, b, Blocks.WOOL_SLAB.pick(colour));
				}
				if (!post) {
					this.barrel(plot.at(a, 1, -1), BuiltInLootTables.VILLAGE_PLAINS_HOUSE);
					BlockPos good = plot.at(a, 1, 1);
					this.set(good, goods[(int) (this.roll(good.getX(), 2, good.getZ()) * goods.length)].defaultBlockState());
				}
			}
			plot.put(stall * 2, 2, 0, hanging());
		}
	}

	private void barrel(BlockPos pos, ResourceKey<LootTable> loot) {
		this.loot(pos, Blocks.BARREL.defaultBlockState().setValue(BarrelBlock.FACING, Direction.UP), loot);
	}

	/** A 9x9 fenced pen, its gate on the side facing out of the plot, with hay, a trough and animals. */
	private void pen(Plot plot) {
		for (int a = -4; a <= 4; a++) {
			for (int b = -4; b <= 4; b++) {
				BlockPos floor = plot.at(a, 0, b);
				this.set(floor, this.roll(floor.getX(), 3, floor.getZ()) < 0.6 ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.MOSS_BLOCK.defaultBlockState());
				boolean edge = Math.abs(a) == 4 || Math.abs(b) == 4;
				this.set(floor.above(), a == 0 && b == -4 ? Blocks.SPRUCE_FENCE_GATE.defaultBlockState().setValue(FenceGateBlock.FACING, plot.out())
					: edge ? Blocks.SPRUCE_FENCE.defaultBlockState() : AIR);
				this.set(floor.above(2), AIR);
				this.set(floor.above(3), AIR);
			}
		}
		plot.put(-4, 2, -4, Blocks.LANTERN);
		plot.put(4, 2, 4, Blocks.LANTERN);
		plot.put(-3, 1, 3, Blocks.HAY_BLOCK);
		plot.put(3, 1, 3, Blocks.WATER_CAULDRON.defaultBlockState().setValue(LayeredCauldronBlock.LEVEL, 3));
		List<EntityType<? extends Mob>> kinds = List.of(EntityTypes.SHEEP, EntityTypes.COW, EntityTypes.CHICKEN, EntityTypes.PIG);
		int kind = (int) (this.roll(plot.door.getX(), 4, plot.door.getZ()) * 4);
		for (int[] spot : new int[][]{{-1, 0}, {1, 1}, {0, -2}, {2, -1}}) {
			this.animal(plot.at(spot[0], 1, spot[1]), kinds.get(spot[0] < 1 ? kind : (kind + 1) % 4));
		}
	}

	private void mushroomFarm(int mx, int my, int mz, long farmSeed) {
		RandomSource random = RandomSource.create(farmSeed);
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int dx = -3; dx <= 3; dx++) {
			for (int dz = -2; dz <= 2; dz++) {
				pos.set(mx + dx, my, mz + dz);
				CaveVillagePiece.foundation(this.level, this.chunkBB, pos, Blocks.COBBLED_DEEPSLATE.defaultBlockState());
				boolean floor = random.nextBoolean();
				boolean red = random.nextBoolean();
				this.set(pos, floor ? Blocks.MYCELIUM.defaultBlockState() : Blocks.PODZOL.defaultBlockState());
				this.set(pos.set(mx + dx, my + 1, mz + dz), red ? Blocks.RED_MUSHROOM.defaultBlockState() : Blocks.BROWN_MUSHROOM.defaultBlockState());
				for (int up = 2; up <= 3; up++) {
					this.set(pos.set(mx + dx, my + up, mz + dz), AIR);
				}
			}
		}
	}

	// Terraces ----------------------------------------------------------------------------------

	/** Steps up to each terrace, bridges over the galleries that cut them, and a railing along every drop. */
	private void terraces() {
		int base = this.shape.plazaFloor();
		for (int i = 0; i < 4; i++) {
			Direction side = TownShape.side(i);
			this.steps(side, STEPS_ASIDE, base, 16);
			if (i % 2 == 0) {
				this.steps(side, -STEPS_ASIDE, base + TownShape.STEP, 28);
				this.bellPost(this.ground(side, TownShape.CHAMBER - 4, 17));
			}
			for (int terrace = 1; terrace <= 2; terrace++) {
				this.bridge(side, BRIDGES[terrace - 1], base + terrace * TownShape.STEP);
			}
		}
		for (int x = Math.max(this.chunkBB.minX(), this.shape.at(-50, 0).getX()); x <= Math.min(this.chunkBB.maxX(), this.shape.at(50, 0).getX()); x++) {
			for (int z = Math.max(this.chunkBB.minZ(), this.shape.at(0, -50).getZ()); z <= Math.min(this.chunkBB.maxZ(), this.shape.at(0, 50).getZ()); z++) {
				int floor = this.shape.floor(x, z);
				if (!this.shape.open(x, z) || floor < base + TownShape.STEP || this.ways.contains(ChunkPos.pack(x, z))) {
					continue;
				}
				boolean drop = false;
				// Corners too, or the railing breaks wherever the edge turns.
				for (int dx = -1; dx <= 1; dx++) {
					for (int dz = -1; dz <= 1; dz++) {
						drop |= this.shape.open(x + dx, z + dz) && this.shape.floor(x + dx, z + dz) <= floor - 3;
					}
				}
				BlockPos rail = new BlockPos(x, floor + 1, z);
				if (drop && this.level.getBlockState(rail).isAir()) {
					this.set(rail, Blocks.SPRUCE_FENCE.defaultBlockState());
					if (this.roll(x, 8, z) < 0.12) {
						this.set(rail.above(), Blocks.LANTERN.defaultBlockState());
					}
				}
			}
		}
	}

	/** Seven steps up into the edge of a terrace, three wide, with a landing behind the last, looking for that edge from {@code from} blocks out. */
	private void steps(Direction side, int aside, int y, int from) {
		int edge = from;
		while (edge < TownShape.CHAMBER && this.ground(side, edge, aside).getY() < y + TownShape.STEP) {
			edge++;
		}
		BlockState stair = Blocks.DEEPSLATE_BRICK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, side);
		for (int i = 0; i <= TownShape.STEP + 1; i++) {
			for (int w = -1; w <= 1; w++) {
				BlockPos column = this.shape.at(side, edge - 4 + i, aside + w);
				this.ways.add(ChunkPos.pack(column.getX(), column.getZ()));
				int top = y + Math.min(i, TownShape.STEP);
				if (i > 0) {
					this.set(column.atY(top), i <= TownShape.STEP ? stair : Blocks.DEEPSLATE_BRICKS.defaultBlockState());
					for (int below = top - 1; below >= y; below--) {
						this.set(column.atY(below), Blocks.DEEPSLATE_BRICKS.defaultBlockState());
					}
				}
				for (int up = 1; up <= 4; up++) {
					this.set(column.atY(top + up), AIR);
				}
			}
		}
	}

	/** Planks three wide with railings, across the gap a gallery makes in a terrace. */
	private void bridge(Direction side, int out, int y) {
		for (int along = -10; along <= 10; along++) {
			for (int w = -1; w <= 1; w++) {
				BlockPos column = this.shape.at(side, out + w, along);
				boolean gap = this.shape.floor(column.getX(), column.getZ()) < y;
				if (w == 0 || gap) {
					this.ways.add(ChunkPos.pack(column.getX(), column.getZ()));
				}
				if (gap) {
					this.set(column.atY(y), Blocks.SPRUCE_PLANKS.defaultBlockState());
					if (w != 0) {
						this.set(column.atY(y + 1), Blocks.SPRUCE_FENCE.defaultBlockState());
						if (along == 0) {
							this.set(column.atY(y + 2), Blocks.LANTERN.defaultBlockState());
						}
					}
				}
			}
		}
	}

	// Homes and halls ---------------------------------------------------------------------------

	private void home(Home home) {
		Plot plot = home.plot;
		this.dig(plot);
		plot.put(0, 3, 2, hanging());
		this.bed(plot, -2, ROOM);
		this.station(plot, 2, ROOM, home.jobs[0]);
		BlockPos door = plot.door;
		switch ((int) (this.roll(door.getX(), door.getY(), door.getZ()) * 4)) {
			case 0 -> {
				plot.put(2, 1, 2, Blocks.BOOKSHELF);
				plot.put(2, 2, 2, Blocks.POTTED_RED_MUSHROOM);
			}
			case 1 -> plot.put(2, 1, 2, Blocks.CRAFTING_TABLE);
			case 2 -> plot.put(2, 1, 2, Blocks.HAY_BLOCK);
			default -> {
				plot.put(2, 1, 2, plot.look.fence());
				plot.put(2, 2, 2, Blocks.CARPET.pick(plot.look.bed()));
			}
		}
		this.villager(plot.at(0, 1, 2), HOME_JOBS.get(home.jobs[0]));
		if (plot.depth < TWO_ROOMS) {
			this.chest(plot.at(0, 1, ROOM), plot.out(), BuiltInLootTables.VILLAGE_PLAINS_HOUSE);
			return;
		}
		this.partition(plot);
		plot.put(0, 3, ROOM + 3, hanging());
		this.bed(plot, -2, TWO_ROOMS);
		this.chest(plot.at(0, 1, TWO_ROOMS), plot.out(), BuiltInLootTables.VILLAGE_TAIGA_HOUSE);
		if (home.jobs.length > 1) {
			this.station(plot, 2, TWO_ROOMS, home.jobs[1]);
			this.villager(plot.at(0, 1, ROOM + 3), HOME_JOBS.get(home.jobs[1]));
		} else {
			plot.facingOut(2, 1, TWO_ROOMS, Blocks.FURNACE);
		}
	}

	private void station(Plot plot, int a, int b, int job) {
		if (HOME_STATIONS[job] == Blocks.BARREL) {
			this.barrel(plot.at(a, 1, b), BuiltInLootTables.VILLAGE_FISHER);
		} else {
			plot.facingOut(a, 1, b, HOME_STATIONS[job]);
		}
	}

	/** The room is nine wide (a from -4 to 4), eight deep and four high. Beds go in the back corners. */
	private void hall(Plot plot, Hall kind) {
		this.dig(plot);
		plot.put(0, 4, 3, hanging());
		plot.put(0, 4, 7, hanging());
		int back = TWO_ROOMS;
		if (kind != Hall.STORAGE) {
			this.bed(plot, -4, back);
		}
		switch (kind) {
			case LIBRARY -> {
				this.bed(plot, 4, back);
				for (int b = 1; b <= 5; b++) {
					for (int up = 1; up <= 3; up++) {
						plot.put(-4, up, b, Blocks.BOOKSHELF);
						plot.put(4, up, b, Blocks.BOOKSHELF);
					}
					for (int a = -1; a <= 1; a++) {
						plot.put(a, 1, b + 1, Blocks.CARPET.pick(DyeColor.RED));
					}
				}
				plot.facingOut(-2, 1, back, Blocks.LECTERN);
				plot.facingOut(2, 1, back, Blocks.LECTERN);
				this.chest(plot.at(0, 1, back), plot.out(), BuiltInLootTables.VILLAGE_CARTOGRAPHER);
				this.villager(plot.at(-1, 1, 6), VillagerProfession.LIBRARIAN);
				this.villager(plot.at(1, 1, 6), VillagerProfession.LIBRARIAN);
			}
			case TEMPLE -> {
				for (int a = -1; a <= 1; a++) {
					plot.put(a, 1, back, Blocks.POLISHED_DEEPSLATE);
					plot.put(a, 2, back, a == 0 ? Blocks.BREWING_STAND.defaultBlockState()
						: Blocks.CANDLE.defaultBlockState().setValue(CandleBlock.CANDLES, 4).setValue(CandleBlock.LIT, true));
				}
				for (int b = 2; b <= 5; b++) {
					plot.put(0, 1, b, Blocks.CARPET.pick(DyeColor.PURPLE));
				}
				for (int b = 3; b <= 5; b += 2) {
					for (int a = 2; a <= 3; a++) {
						BlockState pew = plot.look.stairs().defaultBlockState().setValue(StairBlock.FACING, plot.out());
						plot.put(a, 1, b, pew);
						plot.put(-a, 1, b, pew);
					}
				}
				this.chest(plot.at(4, 1, back), plot.out(), BuiltInLootTables.VILLAGE_TEMPLE);
				this.villager(plot.at(0, 1, 6), VillagerProfession.CLERIC);
			}
			case MEETING -> {
				this.bed(plot, 4, back);
				DyeColor[] colours = {DyeColor.RED, DyeColor.BLUE, DyeColor.YELLOW, DyeColor.GREEN};
				for (int b = 3; b <= 6; b++) {
					plot.put(0, 1, b, plot.look.fence());
					plot.put(0, 2, b, Blocks.CARPET.pick(DyeColor.WHITE));
					plot.put(-1, 1, b, plot.look.stairs().defaultBlockState().setValue(StairBlock.FACING, plot.along.getOpposite()));
					plot.put(1, 1, b, plot.look.stairs().defaultBlockState().setValue(StairBlock.FACING, plot.along));
				}
				for (int i = 0; i < 4; i++) {
					plot.put(-3 + i * 2, 3, back, Blocks.WALL_BANNER.pick(colours[i]).defaultBlockState().setValue(WallBannerBlock.FACING, plot.out()));
				}
				this.barrel(plot.at(0, 1, back), BuiltInLootTables.VILLAGE_PLAINS_HOUSE);
				this.villager(plot.at(-3, 1, 4), null);
				this.villager(plot.at(3, 1, 4), VillagerProfession.NITWIT);
			}
			case SMITHY -> {
				this.bed(plot, 4, back);
				this.bed(plot, -4, 4);
				plot.facingOut(-2, 1, back, Blocks.BLAST_FURNACE);
				plot.put(-1, 1, back, Blocks.LAVA_CAULDRON);
				plot.facingOut(0, 1, back, Blocks.FURNACE);
				plot.put(1, 1, back, Blocks.SMITHING_TABLE);
				plot.put(2, 1, back, Blocks.GRINDSTONE.defaultBlockState().setValue(GrindstoneBlock.FACE, AttachFace.FLOOR).setValue(GrindstoneBlock.FACING, plot.out()));
				plot.put(2, 1, 4, Blocks.ANVIL.defaultBlockState().setValue(AnvilBlock.FACING, plot.in));
				this.chest(plot.at(4, 1, 2), plot.along.getOpposite(), BuiltInLootTables.VILLAGE_WEAPONSMITH);
				this.chest(plot.at(4, 1, 5), plot.along.getOpposite(), BuiltInLootTables.VILLAGE_TOOLSMITH);
				this.villager(plot.at(-1, 1, 6), VillagerProfession.ARMORER);
				this.villager(plot.at(0, 1, 4), VillagerProfession.TOOLSMITH);
				this.villager(plot.at(1, 1, 6), VillagerProfession.WEAPONSMITH);
			}
			case BUTCHER -> {
				plot.facingOut(1, 1, back, Blocks.SMOKER);
				plot.facingOut(2, 1, back, Blocks.SMOKER);
				plot.put(4, 1, back, Blocks.HAY_BLOCK);
				plot.put(4, 1, back - 1, Blocks.HAY_BLOCK);
				plot.put(4, 2, back, Blocks.HAY_BLOCK);
				for (int a = 1; a <= 4; a++) {
					plot.put(a, 1, 4, Blocks.SMOOTH_STONE);
				}
				this.chest(plot.at(-2, 1, back), plot.out(), BuiltInLootTables.VILLAGE_BUTCHER);
				this.villager(plot.at(1, 1, 6), VillagerProfession.BUTCHER);
			}
			case MASONS -> {
				this.bed(plot, 4, back);
				plot.facingOut(-2, 1, back, Blocks.STONECUTTER);
				plot.put(2, 1, back, Blocks.FLETCHING_TABLE);
				plot.put(-4, 1, 2, Blocks.POLISHED_DEEPSLATE);
				plot.put(-4, 2, 2, Blocks.CHISELED_DEEPSLATE);
				plot.put(-4, 1, 3, Blocks.POLISHED_TUFF);
				plot.put(4, 1, 2, Blocks.TARGET);
				plot.put(4, 2, 2, Blocks.TARGET);
				this.chest(plot.at(0, 1, back), plot.out(), BuiltInLootTables.VILLAGE_MASON);
				this.villager(plot.at(-1, 1, 5), VillagerProfession.MASON);
				this.villager(plot.at(1, 1, 5), VillagerProfession.FLETCHER);
			}
			case WEAVERS -> {
				this.bed(plot, 4, back);
				plot.facingOut(-2, 1, back, Blocks.LOOM);
				plot.put(2, 1, back, Blocks.CAULDRON);
				plot.put(-4, 1, 2, Blocks.WOOL.pick(DyeColor.WHITE));
				plot.put(-4, 2, 2, Blocks.WOOL.pick(DyeColor.BROWN));
				plot.put(-4, 1, 3, Blocks.WOOL.pick(DyeColor.GRAY));
				for (int a = -1; a <= 1; a++) {
					for (int b = 3; b <= 5; b++) {
						plot.put(a, 1, b, Blocks.CARPET.pick(plot.look.bed()));
					}
				}
				this.chest(plot.at(0, 1, back), plot.out(), BuiltInLootTables.VILLAGE_SHEPHERD);
				this.villager(plot.at(-1, 1, 5), VillagerProfession.SHEPHERD);
				this.villager(plot.at(1, 1, 5), VillagerProfession.LEATHERWORKER);
			}
			case STORAGE -> {
				for (int a = -4; a <= 4; a += 2) {
					this.barrel(plot.at(a, 1, back), BuiltInLootTables.VILLAGE_TAIGA_HOUSE);
				}
				this.barrel(plot.at(-4, 2, back), BuiltInLootTables.VILLAGE_TAIGA_HOUSE);
				plot.put(-4, 1, 3, Blocks.HAY_BLOCK);
				plot.put(-4, 1, 4, Blocks.HAY_BLOCK);
				plot.put(-4, 2, 3, Blocks.HAY_BLOCK);
				this.chest(plot.at(4, 1, 3), plot.along.getOpposite(), BuiltInLootTables.VILLAGE_PLAINS_HOUSE);
				this.chest(plot.at(4, 1, 5), plot.along.getOpposite(), BuiltInLootTables.VILLAGE_TAIGA_HOUSE);
			}
		}
	}

	/** A villager standing here (placed once, by the chunk holding the spot), with this profession kept for good. */
	private void villager(BlockPos at, ResourceKey<VillagerProfession> profession) {
		if (!this.chunkBB.isInside(at)) {
			return;
		}
		Villager villager = EntityTypes.VILLAGER.create(this.level.getLevel(), EntitySpawnReason.STRUCTURE);
		if (villager == null) {
			return;
		}
		villager.snapTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, (float) (this.roll(at.getX(), at.getY(), at.getZ()) * 360.0), 0.0F);
		villager.setPersistenceRequired();
		if (profession != null) {
			villager.setVillagerData(villager.getVillagerData().withProfession(this.level.registryAccess(), profession));
			// Some experience, so they keep the job even before they find their workstation.
			villager.setVillagerXp(1);
		}
		this.level.addFreshEntityWithPassengers(villager);
	}

	private void animal(BlockPos at, EntityType<? extends Mob> type) {
		if (!this.chunkBB.isInside(at)) {
			return;
		}
		Mob mob = type.create(this.level.getLevel(), EntitySpawnReason.STRUCTURE);
		if (mob == null) {
			return;
		}
		mob.snapTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, (float) (this.roll(at.getX(), at.getY(), at.getZ()) * 360.0), 0.0F);
		mob.setPersistenceRequired();
		this.level.addFreshEntityWithPassengers(mob);
	}

	// Light -------------------------------------------------------------------------------------

	/** Lanterns on chains down the galleries and all over the big chamber, and glow berries from the ceilings. */
	private void lights() {
		for (int i = 0; i < 4; i++) {
			Direction side = TownShape.side(i);
			for (int out = 47; out <= 62; out += 6) {
				this.lantern(this.shape.at(side, out, out % 2 == 0 ? 1 : -1), 5);
			}
			for (int way = -1; way <= 1; way += 2) {
				for (int along = 14; along <= 58; along += 7) {
					this.lantern(this.shape.at(side, TownShape.LOOP + (along % 2 == 0 ? 1 : -1), way * along), 5);
				}
			}
			this.lantern(this.shape.at(side, 77, -6), 6);
			for (int[] at : new int[][]{{69, 69}, {69, 79}, {79, 69}}) {
				this.lantern(this.shape.at(side, at[0], at[1]), 6);
			}
		}
		RandomSource random = RandomSource.create(this.seed ^ 0x1164753L);
		for (int i = 0; i < 40; i++) {
			this.lantern(this.shape.at(random.nextInt(61) - 30, random.nextInt(61) - 30), 10 + random.nextInt(10));
		}
		for (int i = 0; i < 420; i++) {
			BlockPos at = this.shape.at(random.nextInt(191) - 95, random.nextInt(191) - 95);
			int length = 1 + random.nextInt(6);
			boolean berries = random.nextInt(3) != 0;
			if (!this.shape.open(at.getX(), at.getZ())) {
				continue;
			}
			int ceiling = this.shape.ceiling(at.getX(), at.getZ());
			length = Math.min(length, ceiling - this.shape.floor(at.getX(), at.getZ()) - 5);
			for (int step = 1; step <= length; step++) {
				BlockPos pos = at.atY(ceiling - step);
				if (!this.chunkBB.isInside(pos) || !this.level.getBlockState(pos).isAir() || step == 1 && !this.level.getBlockState(pos.above()).isSolid()) {
					break;
				}
				this.set(pos, (step == length ? Blocks.CAVE_VINES : Blocks.CAVE_VINES_PLANT).defaultBlockState().setValue(CaveVines.BERRIES, berries));
			}
		}
	}

	/** A lantern on a chain from the ceiling, this far over the floor, if nothing's in the way. */
	private void lantern(BlockPos column, int height) {
		if (!this.shape.open(column.getX(), column.getZ()) || !this.chunkBB.isInside(column.atY(this.shape.plazaFloor()))) {
			return;
		}
		int floor = this.shape.floor(column.getX(), column.getZ());
		int ceiling = this.shape.ceiling(column.getX(), column.getZ());
		int lantern = Math.min(ceiling - 2, floor + height);
		if (lantern < floor + 3 || GalleryVillage.glows(this.level, column, floor, lantern, ceiling)) {
			return;
		}
		for (int y = lantern - 1; y < ceiling; y++) {
			if (!this.level.getBlockState(column.atY(y)).isAir()) {
				return;
			}
		}
		this.solid(column.atY(ceiling));
		for (int y = ceiling - 1; y > lantern; y--) {
			this.set(column.atY(y), Blocks.IRON_CHAIN.defaultBlockState());
		}
		this.set(column.atY(lantern), hanging());
	}
}
