package dev.deepworld.worldgen;

import dev.deepworld.DeepWorld;
import dev.deepworld.world.DeepWorldState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * The dungeon with the world's one netherite upgrade template: the highest ordinary dungeon that digging the first hole
 * breaks into, or if none does, one built into the hole's side. The hole's caves leave it alone ({@link #kept}).
 */
public final class HoleDungeon implements AnchorSystem.Anchored {
	public static final String ID = "hole_dungeon";
	/** Dungeons looked at: below the band, above the hole's village. */
	private static final int TOP = -80;
	private static final int BOTTOM = -470;
	/** About where one is built if there's none, and how far from there a spot is looked for. */
	private static final int BUILT_Y = -290;
	private static final int BUILT_RANGE = 90;
	/** The inside of a dungeon reaches 2 or 3 blocks from its spawner; the wall is the next block. */
	private static final int HALF = 3;
	private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

	private record Found(BlockPos spawner, List<BlockPos> chests) {
	}

	@Override
	public String id() {
		return ID;
	}

	@Override
	public int depth() {
		return BUILT_Y;
	}

	@Override
	public int triggerAbove() {
		// From the first digging near the surface, so it's settled before the hole's caves and any copying.
		return 420;
	}

	@Override
	public boolean requiresHole() {
		return true;
	}

	@Override
	public boolean isPlaced(DeepWorldState state) {
		return !NetheriteTemplate.missing(state);
	}

	@Override
	public Collection<Long> footprint(ServerLevel overworld, ChunkPos hole) {
		return AnchorSystem.squareAround(hole, 1);
	}

	/** What the hole's caves mustn't carve: the dungeon with its walls. Null if there isn't one yet. */
	static BoundingBox kept(ServerLevel level) {
		List<Long> placed = DeepWorldState.get(level.getServer().overworld()).anchorPlacements(ID);
		return placed.isEmpty() ? null : room(BlockPos.of(placed.getFirst()));
	}

	private static BoundingBox room(BlockPos spawner) {
		return new BoundingBox(spawner.getX() - HALF - 1, spawner.getY() - 1, spawner.getZ() - HALF - 1,
			spawner.getX() + HALF + 1, spawner.getY() + 4, spawner.getZ() + HALF + 1);
	}

	@Override
	public BlockPos place(ServerLevel overworld, ServerLevel shadow, ChunkPos hole, RandomSource random) {
		List<Found> found = find(shadow, hole);
		DeepWorld.LOGGER.info("Deep World: dungeons crossing hole {}: {}", hole, found.stream().map(f -> f.spawner.toShortString()).toList());
		if (!NetheriteTemplate.missing(overworld)) {
			return null;
		}
		for (Found dungeon : found) {
			// One already copied may have been looted, and copying it again would put its loot back.
			if (!filled(overworld, dungeon.spawner) && putTemplate(overworld, shadow, hole, dungeon, random)) {
				return dungeon.spawner;
			}
		}
		Found built = build(overworld, shadow, hole, random);
		if (built == null || !putTemplate(overworld, shadow, hole, built, random)) {
			DeepWorld.LOGGER.warn("Deep World: no room for a dungeon by hole {}", hole);
			return null;
		}
		DeepWorld.LOGGER.info("Deep World: built a dungeon at {} (hole {})", built.spawner.toShortString(), hole);
		return built.spawner;
	}

	private static boolean filled(ServerLevel overworld, BlockPos spawner) {
		BoundingBox room = room(spawner);
		return AnchorSystem.anyFilled(overworld, room.minX(), room.minY(), room.minZ(), room.maxX(), room.maxY(), room.maxZ());
	}

	private static boolean putTemplate(ServerLevel overworld, ServerLevel shadow, ChunkPos hole, Found dungeon, RandomSource random) {
		// Chests outside the shaft first, so digging it doesn't break the one with the template.
		List<BlockPos> chests = new ArrayList<>(dungeon.chests);
		chests.sort(Comparator.comparingInt(pos -> outside(hole, pos) > 0 ? 0 : 1));
		for (BlockPos chest : chests) {
			boolean[] put = new boolean[1];
			FillManager.runUntracked(() -> put[0] = NetheriteTemplate.put(overworld, shadow, chest, random));
			if (put[0]) {
				BoundingBox room = room(dungeon.spawner);
				FillManager.refill(overworld, room.minX(), room.minY(), room.minZ(), room.maxX(), room.maxY(), room.maxZ());
				return true;
			}
		}
		return false;
	}

	/** Blocks from the hole's shaft (its chunk), 0 inside it. */
	private static int outside(ChunkPos hole, BlockPos pos) {
		int dx = Math.max(0, Math.max(hole.getMinBlockX() - pos.getX(), pos.getX() - hole.getMaxBlockX()));
		int dz = Math.max(0, Math.max(hole.getMinBlockZ() - pos.getZ(), pos.getZ() - hole.getMaxBlockZ()));
		return Math.max(dx, dz);
	}

	/** Ordinary dungeons with a chest whose room or wall the shaft cuts, highest first. */
	private static List<Found> find(ServerLevel shadow, ChunkPos hole) {
		List<Found> found = new ArrayList<>();
		for (int cx = hole.x() - 1; cx <= hole.x() + 1; cx++) {
			for (int cz = hole.z() - 1; cz <= hole.z() + 1; cz++) {
				for (BlockEntity entity : List.copyOf(shadow.getChunk(cx, cz).getBlockEntities().values())) {
					BlockPos pos = entity.getBlockPos();
					if (!(entity instanceof SpawnerBlockEntity) || pos.getY() > TOP || pos.getY() < BOTTOM || outside(hole, pos) > HALF) {
						continue;
					}
					List<BlockPos> chests = new ArrayList<>();
					for (BlockPos at : BlockPos.betweenClosed(pos.offset(-HALF, 0, -HALF), pos.offset(HALF, 0, HALF))) {
						// Not a mineshaft's or stronghold's spawner.
						if (shadow.getBlockEntity(at) instanceof RandomizableContainer chest && chest.getLootTable() == BuiltInLootTables.SIMPLE_DUNGEON) {
							chests.add(at.immutable());
						}
					}
					if (!chests.isEmpty()) {
						found.add(new Found(pos.immutable(), chests));
					}
				}
			}
		}
		found.sort(Comparator.comparingInt(f -> -f.spawner.getY()));
		return found;
	}

	/** Builds a dungeon like vanilla's into the hole's side, its near edge a block or two inside the shaft. */
	private static Found build(ServerLevel overworld, ServerLevel shadow, ChunkPos hole, RandomSource random) {
		BlockPos spawner = null;
		// Solid rock not copied yet; then anywhere not copied; then anywhere.
		for (int pass = 0; pass < 3 && spawner == null; pass++) {
			for (int away = 0; away <= BUILT_RANGE && spawner == null; away += 5) {
				for (int y : new int[]{BUILT_Y + away, BUILT_Y - away}) {
					List<Direction> sides = new ArrayList<>(List.of(HoleWallTunnel.SIDES));
					Collections.shuffle(sides, new java.util.Random(random.nextLong()));
					for (Direction side : sides) {
						int along = random.nextInt(9) - 4;
						BlockPos at = HoleWallTunnel.out(hole, side, 10, y).relative(side.getClockWise(), along);
						if ((pass == 2 || !filled(overworld, at)) && (pass > 0 || solid(shadow, at))) {
							spawner = at;
							break;
						}
					}
					if (spawner != null) {
						break;
					}
				}
			}
		}
		if (spawner == null) {
			return null;
		}
		BlockPos centre = spawner;
		List<BlockPos> chests = new ArrayList<>();
		FillManager.runUntracked(() -> {
			for (BlockPos pos : BlockPos.betweenClosed(centre.offset(-HALF - 1, -1, -HALF - 1), centre.offset(HALF + 1, 3, HALF + 1))) {
				int dx = Math.abs(pos.getX() - centre.getX());
				int dz = Math.abs(pos.getZ() - centre.getZ());
				boolean floor = pos.getY() == centre.getY() - 1;
				BlockState state = Blocks.AIR.defaultBlockState();
				if (floor || dx > HALF || dz > HALF) {
					state = (floor && random.nextInt(4) != 0 ? Blocks.MOSSY_COBBLESTONE : Blocks.COBBLESTONE).defaultBlockState();
				}
				shadow.setBlock(pos, state, QUIET);
			}
			// Two chests against the walls, outside the shaft.
			for (int tries = 0; tries < 200 && chests.size() < 2; tries++) {
				BlockPos pos = centre.offset(random.nextInt(2 * HALF + 1) - HALF, 0, random.nextInt(2 * HALF + 1) - HALF);
				boolean corner = Math.abs(pos.getX() - centre.getX()) == HALF && Math.abs(pos.getZ() - centre.getZ()) == HALF;
				boolean wall = Math.abs(pos.getX() - centre.getX()) == HALF || Math.abs(pos.getZ() - centre.getZ()) == HALF;
				if (!wall || corner || outside(hole, pos) == 0 || chests.stream().anyMatch(chest -> chest.distManhattan(pos) < 3)) {
					continue;
				}
				shadow.setBlock(pos, StructurePiece.reorient(shadow, pos, Blocks.CHEST.defaultBlockState()), QUIET);
				RandomizableContainer.setBlockEntityLootTable(shadow, random, pos, BuiltInLootTables.SIMPLE_DUNGEON);
				chests.add(pos);
			}
			shadow.setBlock(centre, Blocks.SPAWNER.defaultBlockState(), QUIET);
			if (shadow.getBlockEntity(centre) instanceof SpawnerBlockEntity block) {
				// Vanilla's odds.
				block.setEntityId(switch (random.nextInt(4)) {
					case 0 -> EntityTypes.SKELETON;
					case 1 -> EntityTypes.SPIDER;
					default -> EntityTypes.ZOMBIE;
				}, random);
			}
		});
		return new Found(centre, chests);
	}

	private static boolean solid(ServerLevel shadow, BlockPos spawner) {
		BoundingBox room = room(spawner);
		for (BlockPos pos : BlockPos.betweenClosed(room.minX(), room.minY(), room.minZ(), room.maxX(), room.maxY(), room.maxZ())) {
			if (!shadow.getBlockState(pos).isSolid()) {
				return false;
			}
		}
		return true;
	}
}
