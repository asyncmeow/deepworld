package dev.deepworld.worldgen;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;

/**
 * One deep village, of any kind: a cave village ({@link GalleryVillage}) or, here, a
 * sculk city. Everything is laid out from the cavern's geometry and a seed, so every chunk agrees on where things go, and each
 * chunk only places the blocks inside it.
 */
public final class CaveVillagePiece extends StructurePiece {
	private final CavernField.Cavern cavern;
	private final long seed;
	public CaveVillagePiece(CavernField.Cavern cavern, long seed) {
		super(DeepStructureTypes.CAVE_VILLAGE_PIECE, 0, box(cavern));
		this.cavern = cavern;
		this.seed = seed;
	}

	public CaveVillagePiece(CompoundTag tag) {
		super(DeepStructureTypes.CAVE_VILLAGE_PIECE, tag);
		int heading = tag.getIntOr("heading", -1);
		this.cavern = heading >= 0
			? new CaveGallery(tag.getIntOr("cx", 0), tag.getIntOr("cy", 0), tag.getIntOr("cz", 0),
				Direction.from2DDataValue(heading), tag.getLongOr("gallery", 0L)).cavern()
			: new CavernField.Cavern(
			tag.getIntOr("cx", 0), tag.getIntOr("cy", 0), tag.getIntOr("cz", 0),
			tag.getDoubleOr("rx", 30), tag.getDoubleOr("ryUp", 15), tag.getDoubleOr("ryDown", 10), tag.getDoubleOr("rz", 30),
			null, Integer.MIN_VALUE, 0.0,
			this.boundingBox.minX(), this.boundingBox.maxX(), this.boundingBox.minY(), this.boundingBox.maxY(),
			this.boundingBox.minZ(), this.boundingBox.maxZ()
		);
		this.seed = tag.getLongOr("seed", 0L);
	}

	private static BoundingBox box(CavernField.Cavern cavern) {
		return new BoundingBox(cavern.minX(), cavern.minY(), cavern.minZ(), cavern.maxX(), cavern.maxY(), cavern.maxZ());
	}

	@Override
	protected void addAdditionalSaveData(StructurePieceSerializationContext context, CompoundTag tag) {
		tag.putInt("cx", this.cavern.cx());
		tag.putInt("cy", this.cavern.cy());
		tag.putInt("cz", this.cavern.cz());
		tag.putDouble("rx", this.cavern.rx());
		tag.putDouble("ryUp", this.cavern.ryUp());
		tag.putDouble("ryDown", this.cavern.ryDown());
		tag.putDouble("rz", this.cavern.rz());
		tag.putLong("seed", this.seed);
		if (this.cavern.gallery() != null) {
			tag.putInt("heading", this.cavern.gallery().dir.get2DDataValue());
			tag.putLong("gallery", this.cavern.gallery().seed);
		}
	}

	/** Y of the solid block under the cavern at this column (from the cavern shape alone). */
	public static int floorAt(CavernField field, CavernField.Cavern cavern, int x, int z) {
		if (cavern.gallery() != null) {
			return cavern.gallery().floor(x, z);
		}
		for (int y = cavern.cy(); y > cavern.cy() - cavern.ryDown() * 1.6; y--) {
			if (field.distance(cavern, x, y, z) >= 1.0) {
				return y;
			}
		}
		return (int) Math.floor(cavern.cy() - cavern.ryDown());
	}

	/** A sculk city's materials. */
	private record Palette(BlockState planks, BlockState log, BlockState walls, BlockState floor, BlockState roof) {
	}

	private static final Palette CITY = new Palette(Blocks.DARK_OAK_PLANKS.defaultBlockState(), Blocks.DARK_OAK_LOG.defaultBlockState(),
		Blocks.DEEPSLATE_BRICKS.defaultBlockState(), Blocks.DEEPSLATE_TILES.defaultBlockState(), Blocks.DEEPSLATE_TILE_SLAB.defaultBlockState());

	@Override
	public void postProcess(WorldGenLevel level, StructureManager structureManager, ChunkGenerator generator, RandomSource random,
		BoundingBox chunkBB, ChunkPos chunkPos, BlockPos referencePos) {
		CavernField field = CavernField.current();
		if (field == null) {
			return;
		}
		if (this.cavern.gallery() != null) {
			// The book for the drill in a third of them (the one beside a hole always has it: HoleVillageAnchor).
			GalleryVillage village = new GalleryVillage(level, chunkBB, this.cavern.gallery(), Math.floorMod(this.cavern.gallery().seed >> 7, 3) == 0);
			if (level instanceof VillageGuard.Region region) {
				region.deepworld$buildVillage(village::build);
			} else {
				village.build();
			}
			return;
		}
		RandomSource layout = RandomSource.create(this.seed);
		if (CavernField.isCity(this.cavern)) {
			this.city(level, chunkBB, field, CITY, layout);
			return;
		}
	}

	static void set(WorldGenLevel level, BoundingBox chunkBB, BlockPos pos, BlockState state) {
		if (chunkBB.isInside(pos)) {
			level.setBlock(pos, state, 2);
		}
	}

	/** Solid rock under a block, filled in down to whatever is really there (in this column only). */
	static void foundation(WorldGenLevel level, BoundingBox chunkBB, BlockPos top, BlockState state) {
		if (!chunkBB.isInside(top)) {
			return;
		}
		BlockPos.MutableBlockPos pos = top.mutable();
		for (int i = 0; i < 12; i++) {
			pos.move(Direction.DOWN);
			BlockState below = level.getBlockState(pos);
			if (below.isSolid() && below.getFluidState().isEmpty()) {
				return;
			}
			level.setBlock(pos, state, 2);
		}
	}

	/**
	 * Solid ground under the village, up to the cavern's shape floor that the buildings stand on. The real floor can
	 * be far lower (other caves and pits cut into it), which left houses standing on short stilts high above it.
	 * Filled with the rock found under each column, so it reads as a raised shelf of the cave floor.
	 */
	private void levelGround(WorldGenLevel level, BoundingBox chunkBB, CavernField field, int cx, int cz, double radius) {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		BlockState fallback = Blocks.DEEPSLATE.defaultBlockState();
		int r = (int) Math.ceil(radius);
		for (int x = Math.max(chunkBB.minX(), cx - r); x <= Math.min(chunkBB.maxX(), cx + r); x++) {
			for (int z = Math.max(chunkBB.minZ(), cz - r); z <= Math.min(chunkBB.maxZ(), cz + r); z++) {
				double dx = x - cx;
				double dz = z - cz;
				if (dx * dx + dz * dz > radius * radius) {
					continue;
				}
				int top = floorAt(field, this.cavern, x, z);
				// Only where the cavern's own floor is (not under its walls).
				if (field.distance(this.cavern, x, top + 1, z) >= 1.0) {
					continue;
				}
				int bottom = top;
				BlockState rock = fallback;
				while (bottom > top - GROUND_DEPTH) {
					BlockState state = level.getBlockState(pos.set(x, bottom, z));
					if (state.isSolid() && state.getFluidState().isEmpty()) {
						rock = state.is(Blocks.POINTED_DRIPSTONE) || state.hasBlockEntity() ? fallback : state;
						break;
					}
					bottom--;
				}
				for (int y = bottom + 1; y <= top; y++) {
					level.setBlock(pos.set(x, y, z), rock, 2);
				}
			}
		}
	}

	/** How far down the ground under a village is filled in. */
	private static final int GROUND_DEPTH = 64;

	/** A ruined house of the sculk city. */
	private void house(WorldGenLevel level, BoundingBox chunkBB, Palette palette, int hx, int hy, int hz, Direction facing, long houseSeed) {
		RandomSource random = RandomSource.create(houseSeed);
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		// 5x5 footprint, walls 4 high, flat slab roof. Carves its own room out of the rock.
		// Holes in the roof and the upper walls, decided per block from its position.
		for (int dx = -2; dx <= 2; dx++) {
			for (int dz = -2; dz <= 2; dz++) {
				pos.set(hx + dx, hy, hz + dz);
				set(level, chunkBB, pos, palette.floor());
				foundation(level, chunkBB, pos, palette.walls());
				for (int up = 1; up <= 4; up++) {
					boolean wall = Math.abs(dx) == 2 || Math.abs(dz) == 2;
					boolean corner = Math.abs(dx) == 2 && Math.abs(dz) == 2;
					BlockState state = corner ? palette.log() : wall ? palette.planks() : Blocks.AIR.defaultBlockState();
					if (wall && !corner && up >= 2 && this.roll(hx + dx, hy + up, hz + dz) < 0.12 * up) {
						state = Blocks.AIR.defaultBlockState();
					}
					set(level, chunkBB, pos.set(hx + dx, hy + up, hz + dz), state);
				}
				if (this.roll(hx + dx, hy + 5, hz + dz) > 0.45) {
					set(level, chunkBB, pos.set(hx + dx, hy + 5, hz + dz), palette.roof());
				} else {
					set(level, chunkBB, pos.set(hx + dx, hy + 5, hz + dz), Blocks.AIR.defaultBlockState());
				}
			}
		}
		this.ruinedInterior(level, chunkBB, hx, hy, hz, facing, random);
	}

	/** Wheat lit by redstone lamps standing on redstone blocks hidden under the floor. */
	static void wheatField(WorldGenLevel level, BoundingBox chunkBB, BlockState edging, int fx, int fy, int fz, long fieldSeed) {
		RandomSource random = RandomSource.create(fieldSeed);
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		// Clear and lay the ground first, and plant last without neighbour updates: crops check
		// light whenever a neighbour changes, and nothing is lit yet, so they'd pop.
		int[] ages = new int[63];
		for (int i = 0; i < ages.length; i++) {
			ages[i] = random.nextInt(8);
		}
		for (int dx = -4; dx <= 4; dx++) {
			for (int dz = -3; dz <= 3; dz++) {
				pos.set(fx + dx, fy, fz + dz);
				boolean edge = Math.abs(dx) == 4 || Math.abs(dz) == 3;
				boolean water = dx == 0 && Math.abs(dz) < 3;
				foundation(level, chunkBB, pos, Blocks.COBBLED_DEEPSLATE.defaultBlockState());
				for (int up = 1; up <= 4; up++) {
					set(level, chunkBB, pos.set(fx + dx, fy + up, fz + dz), Blocks.AIR.defaultBlockState());
				}
				pos.set(fx + dx, fy, fz + dz);
				if (edge) {
					set(level, chunkBB, pos, edging);
				} else if (water) {
					set(level, chunkBB, pos, Blocks.WATER.defaultBlockState());
				} else {
					set(level, chunkBB, pos, Blocks.FARMLAND.defaultBlockState().setValue(net.minecraft.world.level.block.FarmlandBlock.MOISTURE, 7));
				}
			}
		}
		for (int dx = -3; dx <= 3; dx++) {
			for (int dz = -2; dz <= 2; dz++) {
				pos.set(fx + dx, fy + 1, fz + dz);
				if (dx != 0 && chunkBB.isInside(pos)) {
					level.setBlock(pos, Blocks.WHEAT.defaultBlockState().setValue(CropBlock.AGE, ages[(dx + 4) * 7 + dz + 3]),
						Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
				}
			}
		}
		for (int[] corner : new int[][]{{-4, -3}, {4, -3}, {-4, 3}, {4, 3}, {0, -3}, {0, 3}}) {
			BlockPos lamp = new BlockPos(fx + corner[0], fy + 1, fz + corner[1]);
			set(level, chunkBB, lamp.below(2), Blocks.REDSTONE_BLOCK.defaultBlockState());
			set(level, chunkBB, lamp.below(), Blocks.REDSTONE_BLOCK.defaultBlockState());
			set(level, chunkBB, lamp, Blocks.REDSTONE_LAMP.defaultBlockState().setValue(net.minecraft.world.level.block.RedstoneLampBlock.LIT, true));
		}
	}

	/** Deterministic 0..1 per block, the same whichever chunk asks. */
	private double roll(int x, int y, int z) {
		return Hashing.unit(Hashing.hash(this.seed, x, y, z));
	}


	// Sculk cities ------------------------------------------------------------------------------

	private static final net.minecraft.resources.ResourceKey<net.minecraft.world.level.storage.loot.LootTable> CITY_LOOT =
		net.minecraft.world.level.storage.loot.BuiltInLootTables.ANCIENT_CITY;

	/**
	 * A sculk city: a large cave village in a big deep-dark cavern, long abandoned. A wide
	 * plaza with a cracked bell, two rings of ruined houses (holed roofs and walls, no
	 * villagers, some chests with ancient city loot), dead fields, broken scaffolding towers,
	 * and sculk spread over everything, with catalysts, sensors and shriekers that can summon
	 * the warden.
	 */
	private void city(WorldGenLevel level, BoundingBox chunkBB, CavernField field, Palette palette, RandomSource layout) {
		int cx = this.cavern.cx();
		int cz = this.cavern.cz();
		int plazaY = floorAt(field, this.cavern, cx, cz);
		this.levelGround(level, chunkBB, field, cx, cz, Math.max(this.cavern.rx(), this.cavern.rz()) * 0.78 + 6.0);
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		// Plaza: radius 6, tiled, the bell on a log, soul lanterns on posts.
		for (int dx = -6; dx <= 6; dx++) {
			for (int dz = -6; dz <= 6; dz++) {
				if (dx * dx + dz * dz > 40) {
					continue;
				}
				pos.set(cx + dx, plazaY, cz + dz);
				set(level, chunkBB, pos, this.roll(cx + dx, plazaY, cz + dz) < 0.3
					? Blocks.CRACKED_DEEPSLATE_TILES.defaultBlockState() : palette.floor());
				foundation(level, chunkBB, pos, palette.walls());
				for (int up = 1; up <= 4; up++) {
					set(level, chunkBB, pos.set(cx + dx, plazaY + up, cz + dz), Blocks.AIR.defaultBlockState());
				}
			}
		}
		set(level, chunkBB, new BlockPos(cx, plazaY + 1, cz), Blocks.DEEPSLATE_BRICK_WALL.defaultBlockState());
		set(level, chunkBB, new BlockPos(cx, plazaY + 2, cz), Blocks.BELL.defaultBlockState());
		for (int[] post : new int[][]{{-5, 0}, {5, 0}, {0, -5}, {0, 5}}) {
			set(level, chunkBB, new BlockPos(cx + post[0], plazaY + 1, cz + post[1]), Blocks.DEEPSLATE_BRICK_WALL.defaultBlockState());
			set(level, chunkBB, new BlockPos(cx + post[0], plazaY + 2, cz + post[1]), Blocks.SOUL_LANTERN.defaultBlockState());
		}

		// Two rings of houses facing the plaza.
		double start = layout.nextDouble() * Math.PI * 2.0;
		int[] counts = {5 + layout.nextInt(2), 9 + layout.nextInt(3)};
		double[] rings = {0.42, 0.78};
		for (int ring = 0; ring < 2; ring++) {
			for (int i = 0; i < counts[ring]; i++) {
				double angle = start + ring * 0.3 + Math.PI * 2.0 * i / counts[ring];
				int hx = cx + (int) Math.round(Math.cos(angle) * this.cavern.rx() * rings[ring]);
				int hz = cz + (int) Math.round(Math.sin(angle) * this.cavern.rz() * rings[ring]);
				Direction facing = Direction.fromYRot(Math.toDegrees(angle) + 90.0);
				this.house(level, chunkBB, palette, hx, floorAt(field, this.cavern, hx, hz), hz, facing, layout.nextLong());
			}
		}
		// Dead fields between the rings.
		for (int f = 0; f < 3; f++) {
			double angle = start + Math.PI * 2.0 * f / 3 + Math.PI / 5;
			int fx = cx + (int) Math.round(Math.cos(angle) * this.cavern.rx() * 0.6);
			int fz = cz + (int) Math.round(Math.sin(angle) * this.cavern.rz() * 0.6);
			this.deadField(level, chunkBB, palette, fx, floorAt(field, this.cavern, fx, fz), fz);
		}
		this.brokenTowers(level, chunkBB, field, palette, start + Math.PI / 2, layout.nextLong());
		this.overgrow(level, chunkBB, field, layout.nextLong());
	}

	/** A ruined house's contents: maybe a bed, maybe a loot chest, cobwebs; no villager. */
	private void ruinedInterior(WorldGenLevel level, BoundingBox chunkBB, int hx, int hy, int hz, Direction facing, RandomSource random) {
		BlockPos door = new BlockPos(hx, hy + 1, hz).relative(facing, 2);
		set(level, chunkBB, door, Blocks.AIR.defaultBlockState());
		set(level, chunkBB, door.above(), Blocks.AIR.defaultBlockState());
		Direction back = facing.getOpposite();
		Direction side = facing.getClockWise();
		if (random.nextInt(3) == 0) {
			BlockPos foot = new BlockPos(hx, hy + 1, hz).relative(side, -1);
			BlockPos head = foot.relative(back);
			Block bed = Blocks.BED.pick(net.minecraft.world.item.DyeColor.GRAY);
			set(level, chunkBB, foot, bed.defaultBlockState().setValue(BedBlock.FACING, back).setValue(BedBlock.PART, BedPart.FOOT));
			set(level, chunkBB, head, bed.defaultBlockState().setValue(BedBlock.FACING, back).setValue(BedBlock.PART, BedPart.HEAD));
		}
		BlockPos corner = new BlockPos(hx, hy + 1, hz).relative(back, 1).relative(side, 1);
		if (random.nextInt(5) < 2) {
			if (chunkBB.isInside(corner)) {
				level.setBlock(corner, Blocks.CHEST.defaultBlockState()
					.setValue(net.minecraft.world.level.block.ChestBlock.FACING, facing), 2);
				net.minecraft.world.RandomizableContainer.setBlockEntityLootTable(level, random, corner, CITY_LOOT);
			} else {
				random.nextLong();
			}
		} else if (random.nextBoolean()) {
			set(level, chunkBB, corner, Blocks.COBWEB.defaultBlockState());
		}
		if (random.nextInt(3) == 0) {
			set(level, chunkBB, new BlockPos(hx, hy + 4, hz).relative(side, -1), Blocks.COBWEB.defaultBlockState());
		}
	}

	/** An old field: coarse dirt and rooted dirt where the farmland was, dead bushes, a dry channel. */
	private void deadField(WorldGenLevel level, BoundingBox chunkBB, Palette palette, int fx, int fy, int fz) {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int dx = -4; dx <= 4; dx++) {
			for (int dz = -3; dz <= 3; dz++) {
				pos.set(fx + dx, fy, fz + dz);
				boolean edge = Math.abs(dx) == 4 || Math.abs(dz) == 3;
				foundation(level, chunkBB, pos, palette.walls());
				double roll = this.roll(fx + dx, fy, fz + dz);
				if (edge) {
					set(level, chunkBB, pos, roll < 0.3 ? Blocks.AIR.defaultBlockState() : palette.log());
				} else if (dx == 0) {
					set(level, chunkBB, pos, Blocks.MUD.defaultBlockState());
				} else {
					set(level, chunkBB, pos, roll < 0.5 ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.ROOTED_DIRT.defaultBlockState());
					if (roll > 0.8) {
						set(level, chunkBB, pos.set(fx + dx, fy + 1, fz + dz), Blocks.DEAD_BUSH.defaultBlockState());
					}
				}
				for (int up = edge && roll >= 0.3 ? 1 : 2; up <= 4; up++) {
					set(level, chunkBB, pos.set(fx + dx, fy + up, fz + dz), Blocks.AIR.defaultBlockState());
				}
			}
		}
	}

	/** Scaffolding towers that have partly fallen, and the stubs of their bridge. */
	private void brokenTowers(WorldGenLevel level, BoundingBox chunkBB, CavernField field, Palette palette, double angle, long towerSeed) {
		RandomSource random = RandomSource.create(towerSeed);
		int[][] towers = new int[2][];
		int[] heights = new int[2];
		for (int t = 0; t < 2; t++) {
			double a = angle + Math.PI * t;
			int x = this.cavern.cx() + (int) Math.round(Math.cos(a) * this.cavern.rx() * 0.6);
			int z = this.cavern.cz() + (int) Math.round(Math.sin(a) * this.cavern.rz() * 0.6);
			int y = floorAt(field, this.cavern, x, z);
			towers[t] = new int[]{x, y, z};
			heights[t] = 4 + random.nextInt(9);
			for (int up = 1; up <= heights[t]; up++) {
				set(level, chunkBB, new BlockPos(x, y + up, z), Blocks.SCAFFOLDING.defaultBlockState());
			}
		}
		// Bridge stubs: the first and last few planks at the old bridge height, nothing between.
		int bridgeY = Math.max(towers[0][1], towers[1][1]) + 12;
		int steps = Math.max(Math.abs(towers[1][0] - towers[0][0]), Math.abs(towers[1][2] - towers[0][2]));
		for (int i = 1; i < steps; i++) {
			if (i > 3 && i < steps - 3) {
				continue;
			}
			int x = towers[0][0] + (towers[1][0] - towers[0][0]) * i / steps;
			int z = towers[0][2] + (towers[1][2] - towers[0][2]) * i / steps;
			int t = i <= 3 ? 0 : 1;
			if (heights[t] >= 12) {
				BlockPos pos = new BlockPos(x, bridgeY, z);
				if (chunkBB.isInside(pos) && level.getBlockState(pos).isAir()) {
					level.setBlock(pos, palette.roof(), 2);
				}
			}
		}
	}

	/**
	 * Sculk over the city: on exposed floor and wall blocks near the floor, a share become
	 * sculk, more toward the middle; some get sculk veins on their open faces; and scattered
	 * catalysts, sensors and shriekers (able to summon the warden) sit on the floor.
	 */
	private void overgrow(WorldGenLevel level, BoundingBox chunkBB, CavernField field, long overgrowSeed) {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		BlockPos.MutableBlockPos next = new BlockPos.MutableBlockPos();
		int minX = Math.max(chunkBB.minX(), (int) Math.floor(this.cavern.cx() - this.cavern.rx()));
		int maxX = Math.min(chunkBB.maxX(), (int) Math.ceil(this.cavern.cx() + this.cavern.rx()));
		int minZ = Math.max(chunkBB.minZ(), (int) Math.floor(this.cavern.cz() - this.cavern.rz()));
		int maxZ = Math.min(chunkBB.maxZ(), (int) Math.ceil(this.cavern.cz() + this.cavern.rz()));
		for (int x = minX; x <= maxX; x++) {
			for (int z = minZ; z <= maxZ; z++) {
				double dx = (x - this.cavern.cx()) / this.cavern.rx();
				double dz = (z - this.cavern.cz()) / this.cavern.rz();
				double fromMiddle = Math.sqrt(dx * dx + dz * dz);
				if (fromMiddle > 1.1) {
					continue;
				}
				double chance = 0.75 - 0.45 * fromMiddle;
				int floor = floorAt(field, this.cavern, x, z);
				for (int y = floor - 1; y <= floor + 6; y++) {
					pos.set(x, y, z);
					if (!chunkBB.isInside(pos)) {
						continue;
					}
					BlockState state = level.getBlockState(pos);
					if (!state.isSolid() || state.hasBlockEntity() || state.is(Blocks.BELL) || !state.getFluidState().isEmpty()) {
						continue;
					}
					boolean exposed = false;
					for (Direction direction : Direction.values()) {
						if (level.getBlockState(next.setWithOffset(pos, direction)).isAir()) {
							exposed = true;
							break;
						}
					}
					if (!exposed) {
						continue;
					}
					double roll = this.roll(x, y, z);
					if (roll < chance) {
						level.setBlock(pos, Blocks.SCULK.defaultBlockState(), 2);
					} else if (roll < chance + 0.1) {
						// Veins on the open faces of a block that stays.
						for (Direction direction : Direction.values()) {
							next.setWithOffset(pos, direction);
							if (chunkBB.isInside(next) && level.getBlockState(next).isAir()) {
								level.setBlock(next, Blocks.SCULK_VEIN.defaultBlockState()
									.setValue(net.minecraft.world.level.block.MultifaceBlock.getFaceProperty(direction.getOpposite()), true), 2);
							}
						}
					}
				}
				// Floor dressing on top of sculk.
				pos.set(x, floor, z);
				next.set(x, floor + 1, z);
				if (chunkBB.isInside(next) && level.getBlockState(pos).is(Blocks.SCULK) && level.getBlockState(next).isAir()) {
					double roll = Hashing.unit(Hashing.hash(overgrowSeed, x, floor, z));
					if (roll < 0.004) {
						level.setBlock(next, Blocks.SCULK_SHRIEKER.defaultBlockState()
							.setValue(net.minecraft.world.level.block.SculkShriekerBlock.CAN_SUMMON, true), 2);
					} else if (roll < 0.010) {
						level.setBlock(next, Blocks.SCULK_SENSOR.defaultBlockState(), 2);
					} else if (roll < 0.012) {
						level.setBlock(pos, Blocks.SCULK_CATALYST.defaultBlockState(), 2);
					}
				}
			}
		}
	}
}
