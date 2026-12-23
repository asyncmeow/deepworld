package dev.deepworld.worldgen;

import dev.deepworld.world.MinerVillagers;
import dev.deepworld.world.MinerVillagers.Role;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CaveVines;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;

import java.util.ArrayList;
import java.util.List;

/**
 * A cave village in a {@link CaveGallery}: eight to ten houses dug into the gallery's walls, each a room in the rock behind
 * a front of planks with a door, windows and a lantern, a few of them up a flight of steps and some two rooms deep; a
 * plaza with a bell and a well in the middle, a tree farm at one end and a wheat field at the other, a path past every
 * door, and lanterns on chains. Its people are {@link MinerVillagers}. Laid out from the gallery alone, so each chunk places
 * its own part.
 */
final class GalleryVillage extends DugVillage {
	/** How far off the middle the path runs past the field and the trees. */
	private static final int PATH_ASIDE = 7;

	/** One house: where along the gallery, which wall, how far up, how deep, and who lives there (one per room). */
	private record House(int s, int sign, int raised, int depth, List<Role> people) {
	}

	private final CaveGallery gallery;
	/** By depth: paler further down, where the villagers are smaller too. */
	private final Look look;
	private final boolean breadth;
	private final List<House> houses = new ArrayList<>();
	/** The sides the path keeps to past the field and past the trees. */
	private final int fieldPath;
	private final int treePath;

	GalleryVillage(WorldGenLevel level, BoundingBox chunkBB, CaveGallery gallery, boolean breadth) {
		super(level, chunkBB, gallery.seed);
		this.gallery = gallery;
		this.breadth = breadth;
		double depth = DeepFluids.depthProgress(gallery.cy);
		this.look = depth < 0.22 ? SPRUCE : depth < 0.58 ? DARK_OAK : BIRCH;
		RandomSource random = RandomSource.create(gallery.seed ^ 0x6A11E57L);
		this.fieldPath = random.nextBoolean() ? 1 : -1;
		this.treePath = random.nextBoolean() ? 1 : -1;
		this.layOut(random);
	}

	private void layOut(RandomSource random) {
		// Three each side of the plaza, then up to four on the path's side of the two farms.
		List<int[]> sites = new ArrayList<>(List.of(new int[]{-10, 1}, new int[]{-10, -1}, new int[]{0, 1}, new int[]{0, -1}, new int[]{10, 1}, new int[]{10, -1}));
		List<int[]> far = new ArrayList<>(List.of(new int[]{20, this.fieldPath}, new int[]{30, this.fieldPath}, new int[]{-20, this.treePath}, new int[]{-30, this.treePath}));
		// One or two fewer than that: there can't be more houses than roles to live in them.
		for (int drop = 1 + random.nextInt(2); drop > 0; drop--) {
			far.remove(random.nextInt(far.size()));
		}
		int central = sites.size();
		sites.addAll(far);
		int[] raised = new int[sites.size()];
		for (int i = 0; i < 3; i++) {
			raised[random.nextInt(central)] = RAISED;
		}
		List<Role> roles = new ArrayList<>(List.of(Role.values()));
		for (int i = roles.size() - 1; i > 0; i--) {
			roles.add(roles.remove(random.nextInt(i + 1)));
		}
		// Everyone has a room: at least two houses have a second, more where there are fewer houses.
		int doubles = Math.max(2, roles.size() - sites.size());
		int spare = roles.size() - sites.size();
		int start = random.nextInt(sites.size());
		int next = sites.size();
		for (int i = 0; i < sites.size(); i++) {
			boolean two = Math.floorMod(i * 3 + start, sites.size()) < doubles;
			List<Role> people = new ArrayList<>(List.of(roles.get(i)));
			if (two && spare > 0) {
				people.add(roles.get(next++));
				spare--;
			}
			this.houses.add(new House(sites.get(i)[0], sites.get(i)[1], raised[i], two ? TWO_ROOMS : ROOM, people));
		}
		// If the steps above didn't hit enough houses (sizes sharing a factor with 3), put the rest up in the last ones.
		for (int i = this.houses.size() - 1; i >= 0 && spare > 0; i--) {
			House house = this.houses.get(i);
			if (house.people.size() == 1) {
				List<Role> people = new ArrayList<>(house.people);
				people.add(roles.get(next++));
				this.houses.set(i, new House(house.s, house.sign, house.raised, TWO_ROOMS, people));
				spare--;
			}
		}
	}

	/** The boxes the houses fill, with their walls, steps and the space in front. */
	static List<BoundingBox> houseBoxes(CaveGallery gallery) {
		GalleryVillage village = new GalleryVillage(null, null, gallery, false);
		List<BoundingBox> boxes = new ArrayList<>();
		for (House house : village.houses) {
			Plot plot = village.plot(house);
			boxes.add(BoundingBox.fromCorners(plot.at(-4, -RAISED - 3, -7), plot.at(house.raised > 0 ? 7 : 4, 6, house.depth + 2)));
		}
		return boxes;
	}

	void build() {
		this.carve();
		this.path();
		this.plaza();
		BlockPos field = this.gallery.at(CaveGallery.CHAMBER, (int) Math.round(this.gallery.bend(CaveGallery.CHAMBER)), 0);
		CaveVillagePiece.wheatField(this.level, this.chunkBB, this.look.log().defaultBlockState(), field.getX(), this.gallery.floor(field.getX(), field.getZ()), field.getZ(),
			Hashing.hash(this.gallery.seed, 1, 2, 3));
		BlockPos trees = this.gallery.at(-CaveGallery.CHAMBER, (int) Math.round(this.gallery.bend(-CaveGallery.CHAMBER)), 0);
		TreeFarm.build(this.level, this.chunkBB, trees.atY(this.gallery.floor(trees.getX(), trees.getZ())), this.gallery.dir,
			this.treePath > 0 ? this.gallery.side : this.gallery.side.getOpposite(), 3, this.gallery.seed, this.look.trees());
		for (House house : this.houses) {
			this.house(house);
		}
		this.lights();
		this.lightDark();
	}

	// The cave ----------------------------------------------------------------------------------

	/**
	 * Opens the gallery in the rock, with a solid floor where other caves run under it, and a skin of rock against fluids and falling
	 * blocks. Dry caves that meet it stay joined to it: they're how a village away from a hole is found.
	 */
	private void carve() {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		CaveGallery cave = this.gallery;
		BoundingBox box = this.bounds();
		for (int x = Math.max(this.chunkBB.minX(), box.minX()); x <= Math.min(this.chunkBB.maxX(), box.maxX()); x++) {
			for (int z = Math.max(this.chunkBB.minZ(), box.minZ()); z <= Math.min(this.chunkBB.maxZ(), box.maxZ()); z++) {
				// Magma burns the golems that walk over it, in the caves that join this one too.
				for (int y = box.minY(); y <= box.maxY(); y++) {
					if (this.level.getBlockState(pos.set(x, y, z)).is(Blocks.MAGMA_BLOCK)) {
						this.level.setBlock(pos, Blocks.NETHERRACK.defaultBlockState(), 2);
					}
				}
				int floor = cave.floor(x, z);
				boolean over = cave.open(x, floor + 1, z);
				for (int y = floor - 4; y <= box.maxY(); y++) {
					double distance = cave.distance(x, y, z);
					pos.set(x, y, z);
					if (distance < 1.0) {
						if (!this.level.getBlockState(pos).isAir()) {
							this.level.setBlock(pos, AIR, 2);
						}
					} else if (over && y <= floor) {
						this.solid(pos);
					} else if (distance < 1.45) {
						BlockState state = this.level.getBlockState(pos);
						if (!state.getFluidState().isEmpty() || state.getBlock() instanceof FallingBlock) {
							this.level.setBlock(pos, ROCK, 2);
						}
					}
				}
			}
		}
	}

	private BoundingBox bounds() {
		CavernField.Cavern cavern = this.gallery.cavern();
		return new BoundingBox(cavern.minX(), cavern.minY(), cavern.minZ(), cavern.maxX(), cavern.maxY(), cavern.maxZ());
	}

	/** Where the path runs, across: down the middle, and round one side of each farm. */
	private int pathAt(int s) {
		double aside = smooth((12.0 - Math.abs(s - CaveGallery.CHAMBER)) / 5.0) * this.fieldPath
			+ smooth((12.0 - Math.abs(s + CaveGallery.CHAMBER)) / 5.0) * this.treePath;
		return (int) Math.round(this.gallery.bend(s) + aside * PATH_ASIDE);
	}

	private void pave(int s, int q) {
		BlockPos at = this.gallery.at(s, q, 0);
		int y = this.gallery.floor(at.getX(), at.getZ());
		if (!this.gallery.open(at.getX(), y + 1, at.getZ())) {
			return;
		}
		this.set(at.atY(y), this.paving(at.getX(), y, at.getZ()));
	}

	private void path() {
		int last = this.pathAt(-CaveGallery.HALF);
		for (int s = -CaveGallery.HALF; s <= CaveGallery.HALF; s++) {
			int q = this.pathAt(s);
			for (int across = Math.min(q, last) - 1; across <= Math.max(q, last) + 1; across++) {
				// Frayed edges.
				boolean edge = across < Math.min(q, last) || across > Math.max(q, last);
				if (!edge || this.roll(s, across, 7) < 0.7) {
					this.pave(s, across);
				}
			}
			last = q;
		}
		for (House house : this.houses) {
			int from = this.gallery.wall(house.s, house.sign);
			// Raised houses' steps come down six blocks along from their fronts.
			int s = house.raised > 0 ? house.s + 6 : house.s;
			int to = this.pathAt(s);
			for (int q = from; q != to + house.sign && Math.abs(q - to) < 24; q -= house.sign) {
				this.pave(s, q);
			}
		}
	}

	private void plaza() {
		CaveGallery cave = this.gallery;
		for (int s = -6; s <= 6; s++) {
			for (int q = -6; q <= 6; q++) {
				BlockPos at = cave.at(s, q, 0);
				int y = cave.floor(at.getX(), at.getZ());
				if (s * s + q * q <= 38) {
					this.set(at.atY(y), this.roll(at.getX(), y, at.getZ()) < 0.8 ? this.look.paving() : this.look.stone());
				}
			}
		}
		// The bell, on a post by the path.
		BlockPos bell = this.ground(2, 3);
		this.set(bell.above(), this.look.stone());
		this.set(bell.above(2), Blocks.BELL.defaultBlockState());
		// The well: a stone rim, water, and a roof on two posts with a lantern under it.
		BlockPos well = this.ground(-4, -4);
		for (int ds = -1; ds <= 1; ds++) {
			for (int dq = -1; dq <= 1; dq++) {
				BlockPos at = well.offset(cave.dir.getStepX() * ds + cave.side.getStepX() * dq, 0, cave.dir.getStepZ() * ds + cave.side.getStepZ() * dq);
				this.set(at.below(2), this.look.stone());
				this.set(at.below(), this.look.stone());
				this.set(at, this.look.stone());
				if (ds != 0 || dq != 0) {
					this.set(at.above(), this.look.stone());
				}
				if (ds != 0 && dq == 0) {
					this.set(at.above(2), this.look.fence().defaultBlockState());
					this.set(at.above(3), this.look.fence().defaultBlockState());
				}
				this.set(at.above(4), this.look.slab().defaultBlockState());
			}
		}
		this.set(well, Blocks.WATER.defaultBlockState());
		this.set(well.below(), Blocks.WATER.defaultBlockState());
		this.set(well.above(), Blocks.WATER.defaultBlockState());
		this.set(well.above(3), hanging());
		for (int[] post : new int[][]{{-5, 5}, {5, 5}, {5, -5}}) {
			this.lampPost(this.ground(post[0], post[1]), this.look);
		}
	}

	private BlockPos ground(int s, int q) {
		BlockPos at = this.gallery.at(s, q, 0);
		return at.atY(this.gallery.floor(at.getX(), at.getZ()));
	}

	/** Whether the ceiling already lights the place a lantern would hang, and near enough to do its work (glass strata over sea lanterns). */
	static boolean glows(WorldGenLevel level, BlockPos column, int floor, int lantern, int ceiling) {
		if (ceiling - floor > 13 && ceiling - lantern > 6) {
			return false;
		}
		int bright = 0;
		for (BlockPos pos : BlockPos.betweenClosed(column.atY(ceiling).offset(-2, 0, -2), column.atY(ceiling + 3).offset(2, 0, 2))) {
			if (level.getBlockState(pos).getLightEmission() >= 14 && ++bright >= 4) {
				return true;
			}
		}
		return false;
	}

	/** More lanterns wherever there's still a floor dark enough for monsters, in the gallery or a house. */
	private void lightDark() {
		BoundingBox all = this.bounds();
		// Those of the chunks next to this one, which may not be there yet.
		List<BlockPos> planned = new ArrayList<>();
		for (int s = -CaveGallery.HALF; s <= CaveGallery.HALF; s += 6) {
			BlockPos at = this.lanternAt(s);
			if (!this.chunkBB.isInside(at)) {
				planned.add(at);
			}
		}
		List<BoundingBox> homes = houseBoxes(this.gallery);
		int hung = 0;
		for (int cx = Math.max(all.minX(), this.chunkBB.minX()) >> 4; cx <= Math.min(all.maxX(), this.chunkBB.maxX()) >> 4; cx++) {
			for (int cz = Math.max(all.minZ(), this.chunkBB.minZ()) >> 4; cz <= Math.min(all.maxZ(), this.chunkBB.maxZ()) >> 4; cz++) {
				hung += VillageLights.light(this.level, all, new ChunkPos(cx, cz), planned,
					pos -> this.byGallery(pos) || homes.stream().anyMatch(home -> home.isInside(pos))).size();
			}
		}
		if (hung > 0) {
			dev.deepworld.DeepWorld.LOGGER.debug("Deep World: hung {} more lanterns in the cave village at {}, {}, {}", hung, this.gallery.cx, this.gallery.cy, this.gallery.cz);
		}
	}

	/** In the gallery, or a few blocks into a cave that joins it. */
	private boolean byGallery(BlockPos pos) {
		for (int dx = -DOORSTEP; dx <= DOORSTEP; dx += DOORSTEP / 2) {
			for (int dz = -DOORSTEP; dz <= DOORSTEP; dz += DOORSTEP / 2) {
				if (this.gallery.open(pos.offset(dx, 1, dz))) {
					return true;
				}
			}
		}
		return false;
	}

	private static final int DOORSTEP = 6;

	/** Where the lantern over the path hangs at {@code s}. Over the farms only the edges are free. */
	private BlockPos lanternAt(int s) {
		int q = this.pathAt(s) + (Math.floorMod(s, 12) == 0 ? 1 : -1);
		BlockPos at = this.gallery.at(s, q, 0);
		return at.atY(Math.min(this.gallery.ceiling(at.getX(), at.getZ()) - 2, this.gallery.floor(at.getX(), at.getZ()) + 5));
	}

	/** Lanterns on chains down the gallery (but where its ceiling glows), and glow berries from its ceiling. */
	private void lights() {
		for (int s = -CaveGallery.HALF; s <= CaveGallery.HALF; s += 6) {
			BlockPos at = this.lanternAt(s);
			int floor = this.gallery.floor(at.getX(), at.getZ());
			int ceiling = this.gallery.ceiling(at.getX(), at.getZ());
			int lantern = at.getY();
			// Each column's own chunk hangs its lantern: from others the ceiling is too far off to look at.
			if (lantern < floor + 3 || !this.chunkBB.isInside(at.atY(lantern)) || glows(this.level, at, floor, lantern, ceiling)) {
				continue;
			}
			this.solid(at.atY(ceiling));
			for (int y = ceiling - 1; y > lantern; y--) {
				this.set(at.atY(y), Blocks.IRON_CHAIN.defaultBlockState());
			}
			this.set(at.atY(lantern), hanging());
		}
		RandomSource random = RandomSource.create(this.gallery.seed ^ 0xBE221E5L);
		for (int i = 0; i < 44; i++) {
			int s = random.nextInt(2 * CaveGallery.HALF) - CaveGallery.HALF;
			int q = (int) Math.round(this.gallery.bend(s)) + random.nextInt(17) - 8;
			int length = 1 + random.nextInt(4);
			boolean berries = random.nextInt(3) != 0;
			BlockPos at = this.gallery.at(s, q, 0);
			int floor = this.gallery.floor(at.getX(), at.getZ());
			int ceiling = this.gallery.ceiling(at.getX(), at.getZ());
			length = Math.min(length, ceiling - floor - 5);
			for (int step = 1; step <= length; step++) {
				BlockPos pos = at.atY(ceiling - step);
				if (!this.chunkBB.isInside(pos) || !this.level.getBlockState(pos).isAir() || step == 1 && !this.level.getBlockState(pos.above()).isSolid()) {
					break;
				}
				this.set(pos, (step == length ? Blocks.CAVE_VINES : Blocks.CAVE_VINES_PLANT).defaultBlockState().setValue(CaveVines.BERRIES, berries));
			}
		}
	}

	// Houses ------------------------------------------------------------------------------------

	@Override
	boolean open(BlockPos pos) {
		return this.gallery.open(pos);
	}

	private Plot plot(House house) {
		CaveGallery cave = this.gallery;
		int wall = cave.wall(house.s, house.sign);
		BlockPos front = cave.at(house.s, wall - house.sign, 0);
		int ground = cave.floor(front.getX(), front.getZ());
		if (house.raised > 0) {
			// From the ground at the foot of its steps, which can be lower than by its front.
			for (int down = 2; down <= 3; down++) {
				BlockPos foot = cave.at(house.s + 7, wall - house.sign * down, 0);
				ground = Math.min(ground, cave.floor(foot.getX(), foot.getZ()));
			}
		}
		return new Plot(cave.at(house.s, wall, ground + house.raised), house.sign > 0 ? cave.side : cave.side.getOpposite(), cave.dir,
			house.raised, house.depth, 3, 3, this.look);
	}

	private void house(House house) {
		Plot plot = this.plot(house);
		this.dig(plot);
		if (house.depth == TWO_ROOMS) {
			this.partition(plot);
			this.backRoom(plot, house.people);
		}
		this.frontRoom(plot, house.people.getFirst(), house.depth == ROOM);
		for (int i = 0; i < house.people.size(); i++) {
			this.villager(plot.at(0, 1, i == 0 ? 2 : ROOM + 3), house.people.get(i));
		}
	}

	/** {@code wall}: whether the middle of the back wall is free (with a second room behind, it's the doorway). */
	private void frontRoom(Plot plot, Role role, boolean wall) {
		plot.put(0, 3, 2, hanging());
		this.bed(plot, -2, ROOM);
		plot.facingOut(2, 1, ROOM, station(role));
		switch (role) {
			case SPEED_LIBRARIAN, ORE_LIBRARIAN, MENDING_LIBRARIAN -> {
				plot.put(2, 1, 2, Blocks.BOOKSHELF);
				plot.put(2, 2, 2, Blocks.BOOKSHELF);
				plot.put(2, 1, 3, Blocks.BOOKSHELF);
				plot.put(2, 2, 3, Blocks.BOOKSHELF);
				if (wall) {
					plot.put(0, 1, ROOM, Blocks.BOOKSHELF);
					plot.put(0, 2, ROOM, Blocks.BOOKSHELF);
				}
			}
			case TOOLSMITH -> {
				plot.put(2, 1, 3, Blocks.CRAFTING_TABLE);
				this.chest(plot.at(2, 1, 1), plot.along.getOpposite(), BuiltInLootTables.VILLAGE_TOOLSMITH);
			}
			// Somewhere to put the librarians' books on a tool.
			case ARMORER -> plot.put(2, 1, 2, Blocks.CHIPPED_ANVIL.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, plot.in));
			case MASON -> {
				plot.put(2, 1, 2, Blocks.POLISHED_DEEPSLATE);
				plot.put(2, 2, 2, Blocks.CHISELED_DEEPSLATE);
				plot.put(2, 1, 1, Blocks.POLISHED_TUFF);
			}
			case CLERIC -> plot.put(2, 1, 2, Blocks.REDSTONE_BLOCK);
			case FARMER -> {
				plot.put(2, 1, 1, Blocks.HAY_BLOCK);
				plot.put(2, 1, 2, Blocks.HAY_BLOCK);
				plot.put(2, 2, 2, Blocks.HAY_BLOCK);
			}
			case FLETCHER -> plot.put(2, 1, 2, Blocks.TARGET);
		}
	}

	private void backRoom(Plot plot, List<Role> people) {
		plot.put(0, 3, ROOM + 3, hanging());
		this.bed(plot, -2, TWO_ROOMS);
		if (people.size() > 1) {
			plot.facingOut(2, 1, TWO_ROOMS, station(people.get(1)));
		} else {
			plot.put(2, 1, TWO_ROOMS, Blocks.CRAFTING_TABLE);
		}
		this.chest(plot.at(0, 1, TWO_ROOMS), plot.out(), this.look == SPRUCE ? BuiltInLootTables.VILLAGE_TAIGA_HOUSE : BuiltInLootTables.VILLAGE_PLAINS_HOUSE);
	}

	private static Block station(Role role) {
		return switch (role) {
			case SPEED_LIBRARIAN, ORE_LIBRARIAN, MENDING_LIBRARIAN -> Blocks.LECTERN;
			case TOOLSMITH -> Blocks.SMITHING_TABLE;
			case ARMORER -> Blocks.BLAST_FURNACE;
			case MASON -> Blocks.STONECUTTER;
			case CLERIC -> Blocks.BREWING_STAND;
			case FARMER -> Blocks.COMPOSTER;
			case FLETCHER -> Blocks.FLETCHING_TABLE;
		};
	}

	/** Someone at home, placed once, by the chunk holding the spot. */
	private void villager(BlockPos at, Role role) {
		if (!this.chunkBB.isInside(at)) {
			return;
		}
		Villager villager = EntityTypes.VILLAGER.create(this.level.getLevel(), EntitySpawnReason.STRUCTURE);
		if (villager == null) {
			return;
		}
		villager.snapTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, (float) (this.roll(at.getX(), at.getY(), at.getZ()) * 360.0), 0.0F);
		villager.setPersistenceRequired();
		var scale = villager.getAttribute(Attributes.SCALE);
		if (scale != null) {
			scale.setBaseValue(this.look.villagerScale());
		}
		MinerVillagers.outfit(villager, role, this.level.registryAccess(), this.breadth);
		this.level.addFreshEntityWithPassengers(villager);
	}
}
