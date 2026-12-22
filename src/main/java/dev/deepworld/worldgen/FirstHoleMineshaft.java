package dev.deepworld.worldgen;

import dev.deepworld.DeepWorld;
import dev.deepworld.world.DeepWorldState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RedstoneWireBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.RedstoneSide;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Foreshadowing, once per server: when the first hole is detected, a full-size vanilla
 * mineshaft is placed beside it, 20 to 40 blocks below the dig front, with its start room
 * rebuilt as a deepslate-brick room with dead redstone (its corridors leading off it, as in
 * vanilla) and joined to the hole by a short hallway, so digging down cuts into it.
 *
 * <p>The area is already generated, so it's placed into existing terrain: several candidate
 * layouts are generated, and for each, pieces that would touch anything a player has seen or
 * changed are dropped whole (in chunks players have been near: any open space or changed
 * block inside the piece; elsewhere: only changed blocks), then only pieces still connected
 * to the room are kept. The candidate keeping the most pieces is placed, as a real mineshaft.
 */
public final class FirstHoleMineshaft {
	private static final int CANDIDATES = 12;
	/** Rock between the hole's wall and the room's wall (the hallway's length), in order of preference. */
	private static final int[] ROOM_GAPS = {12, 8, 16, 20};
	private static final int MIN_PIECE_Y = -55;

	private FirstHoleMineshaft() {
	}

	/** Called when a hole is first registered. Places the mineshaft if this is the server's first. */
	public static void onHole(ServerLevel level, ChunkPos hole) {
		DeepWorldState state = DeepWorldState.get(level);
		if (state.isFirstHoleMineshaftPlaced() || level.dimension() != Level.OVERWORLD) {
			return;
		}
		boolean placed = place(level, hole, digFront(level, hole));
		// Marked either way: one attempt per server, at its first hole.
		state.setFirstHoleMineshaftPlaced(true);
		if (!placed) {
			DeepWorld.LOGGER.info("Deep World: no room for the first-hole mineshaft near {}", hole);
		}
	}

	/** Lowest player near the hole, or a few blocks under the surface if nobody is there. */
	private static int digFront(ServerLevel level, ChunkPos hole) {
		int front = level.getHeight(Heightmap.Types.WORLD_SURFACE, hole.getMiddleBlockX(), hole.getMiddleBlockZ()) - 6;
		for (var player : level.players()) {
			ChunkPos at = player.chunkPosition();
			if (Math.abs(at.x() - hole.x()) <= 1 && Math.abs(at.z() - hole.z()) <= 1) {
				front = Math.min(front, player.getBlockY());
			}
		}
		return front;
	}

	public static boolean place(ServerLevel level, ChunkPos hole, int digFrontY) {
		var registry = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
		Holder<Structure> mineshaft = registry.getOrThrow(BuiltinStructures.MINESHAFT);
		DeepWorldState state = DeepWorldState.get(level);
		RandomSource random = RandomSource.create(level.getSeed() ^ hole.pack());

		List<StructurePiece> best = null;
		Direction bestSide = null;
		for (int attempt = 0; attempt < CANDIDATES; attempt++) {
			double angle = Math.PI * 2.0 * attempt / CANDIDATES + random.nextDouble() * 0.4;
			int dirX = (int) Math.round(Math.cos(angle) * 3);
			int dirZ = (int) Math.round(Math.sin(angle) * 3);
			ChunkPos source = new ChunkPos(hole.x() + dirX, hole.z() + dirZ);
			int targetY = Math.max(MIN_PIECE_Y + 2, digFrontY - 20 - random.nextInt(21));
			// Overlapping the hole's footprint only works where that part of the hole isn't dug yet
			// (it fails when the hole is already open at that depth, e.g. after exposebedrock).
			// Then the room goes flush against the hole wall, or one block back from it.
			for (int gap : ROOM_GAPS) {
			StructureStart start = mineshaft.value().generate(
				mineshaft, level.dimension(), level.registryAccess(), level.getChunkSource().getGenerator(),
				level.getChunkSource().getGenerator().getBiomeSource(), level.getChunkSource().randomState().createClimateSampler(net.minecraft.world.level.levelgen.densityfunction.SamplerContext.EMPTY_UNCACHED),
				level.getChunkSource().randomState(), level.getServer().getStructureTemplateManager(),
				level.getSeed() + 7919L * attempt, source, level, biome -> true
			);
			if (start == null || start.getPieces().isEmpty()) {
				break;
			}
			List<StructurePiece> pieces = new ArrayList<>(start.getPieces());
			StructurePiece room = pieces.getFirst();
			// Move the layout so the room sits near the hole, 20-40 below the dig front.
			BoundingBox roomBox = room.getBoundingBox();
			// The room sits on the hole's middle line along the nearer axis, a hallway's length away.
			Direction side = Math.abs(dirX) >= Math.abs(dirZ)
				? (dirX >= 0 ? Direction.EAST : Direction.WEST) : (dirZ >= 0 ? Direction.SOUTH : Direction.NORTH);
			int half = side.getAxis() == Direction.Axis.X ? roomBox.getXSpan() / 2 : roomBox.getZSpan() / 2;
			int wantCentreX = hole.getMiddleBlockX() + side.getStepX() * (8 + half + gap);
			int wantCentreZ = hole.getMiddleBlockZ() + side.getStepZ() * (8 + half + gap);
			BlockPos centre = roomBox.getCenter();
			int dx = wantCentreX - centre.getX();
			int dy = targetY - roomBox.minY();
			int dz = wantCentreZ - centre.getZ();
			for (StructurePiece piece : pieces) {
				piece.move(dx, dy, dz);
			}
			List<StructurePiece> kept = filter(level, state, pieces, hole);
			if (!kept.isEmpty() && !hallwayAllowed(level, state, hole, side, kept.getFirst().getBoundingBox())) {
				kept = List.of();
			}
			if (best == null || kept.size() > best.size()) {
				best = kept;
				bestSide = side;
			}
			if (!kept.isEmpty()) {
				break;
			}
			}
		}
		if (best == null || best.isEmpty()) {
			return false;
		}
		placePieces(level, mineshaft, best, hole, bestSide);
		Direction hallSide = bestSide;
		BoundingBox roomBox = best.getFirst().getBoundingBox();
		FillManager.runUntracked(() -> carveHallway(level, hole, hallSide, roomBox));
		state.addAnchorPlacement(HoleInfo.MINESHAFT_ID, best.getFirst().getBoundingBox().getCenter().asLong());
		DeepWorld.LOGGER.info("Deep World: placed the first-hole mineshaft beside {} ({} pieces, room at {})",
			hole, best.size(), best.getFirst().getBoundingBox().getCenter().toShortString());
		return true;
	}

	/** Drops pieces that would touch seen or changed terrain, then keeps those connected to the room. */
	private static List<StructurePiece> filter(ServerLevel level, DeepWorldState state, List<StructurePiece> pieces, ChunkPos hole) {
		List<StructurePiece> allowed = new ArrayList<>();
		boolean roomAllowed = false;
		for (int i = 0; i < pieces.size(); i++) {
			StructurePiece piece = pieces.get(i);
			if (allowedAt(level, state, piece.getBoundingBox(), i == 0, hole)) {
				allowed.add(piece);
				if (i == 0) {
					roomAllowed = true;
				}
			}
		}
		if (!roomAllowed) {
			return List.of();
		}
		// Connected to the room through touching bounding boxes.
		List<StructurePiece> kept = new ArrayList<>();
		boolean[] reached = new boolean[allowed.size()];
		ArrayDeque<Integer> queue = new ArrayDeque<>();
		reached[0] = true;
		queue.add(0);
		while (!queue.isEmpty()) {
			int index = queue.poll();
			kept.add(allowed.get(index));
			BoundingBox box = allowed.get(index).getBoundingBox().inflatedBy(1);
			for (int other = 0; other < allowed.size(); other++) {
				if (!reached[other] && box.intersects(allowed.get(other).getBoundingBox())) {
					reached[other] = true;
					queue.add(other);
				}
			}
		}
		return kept;
	}

	private static boolean allowedAt(ServerLevel level, DeepWorldState state, BoundingBox box, boolean isRoom, ChunkPos hole) {
		if (box.minY() < MIN_PIECE_Y || box.maxY() > level.getMaxY()) {
			return false;
		}
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int cx = box.minX() >> 4; cx <= box.maxX() >> 4; cx++) {
			for (int cz = box.minZ() >> 4; cz <= box.maxZ() >> 4; cz++) {
				// Only the room may enter the hole's own chunk.
				if (!isRoom && cx == hole.x() && cz == hole.z()) {
					return false;
				}
				// Only into chunks that are already loaded: loading or generating more here would
				// stall the server (a full mineshaft spans many chunks).
				LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
				if (chunk == null) {
					return false;
				}
				boolean seen = chunk.getInhabitedTime() > 0;
				int x0 = Math.max(box.minX(), cx * 16);
				int x1 = Math.min(box.maxX(), cx * 16 + 15);
				int z0 = Math.max(box.minZ(), cz * 16);
				int z1 = Math.min(box.maxZ(), cz * 16 + 15);
				for (int x = x0; x <= x1; x++) {
					for (int z = z0; z <= z1; z++) {
						for (int y = box.minY(); y <= box.maxY(); y++) {
							pos.set(x, y, z);
							if (state.isChanged(pos)) {
								return false;
							}
							if (seen) {
								BlockState current = chunk.getBlockState(pos);
								if (current.isAir() || !current.getFluidState().isEmpty()) {
									return false;
								}
							}
						}
					}
				}
			}
		}
		return true;
	}

	/** The hallway's footprint: from the room's near wall to the hole's wall, 3 wide. */
	private static BoundingBox hallwayBox(ChunkPos hole, Direction side, BoundingBox room) {
		int floor = room.minY();
		if (side.getAxis() == Direction.Axis.X) {
			int wall = side == Direction.EAST ? hole.getMaxBlockX() + 1 : hole.getMinBlockX() - 1;
			int near = side == Direction.EAST ? room.minX() : room.maxX();
			return new BoundingBox(Math.min(wall, near), floor, hole.getMiddleBlockZ() - 1,
				Math.max(wall, near), floor + 4, hole.getMiddleBlockZ() + 1);
		}
		int wall = side == Direction.SOUTH ? hole.getMaxBlockZ() + 1 : hole.getMinBlockZ() - 1;
		int near = side == Direction.SOUTH ? room.minZ() : room.maxZ();
		return new BoundingBox(hole.getMiddleBlockX() - 1, floor, Math.min(wall, near),
			hole.getMiddleBlockX() + 1, floor + 4, Math.max(wall, near));
	}

	private static boolean hallwayAllowed(ServerLevel level, DeepWorldState state, ChunkPos hole, Direction side, BoundingBox room) {
		return allowedAt(level, state, hallwayBox(hole, side, room), true, hole);
	}

	/**
	 * A mineshaft-style hallway from the room's door to the hole's wall, ending two blocks
	 * inside the hole's footprint (so digging down opens it): 3 wide, 3 high, plank floor,
	 * timber frames every 4 blocks, cobwebs, and a little dead track.
	 */
	private static void carveHallway(ServerLevel level, ChunkPos hole, Direction side, BoundingBox room) {
		BoundingBox hall = hallwayBox(hole, side, room);
		boolean alongX = side.getAxis() == Direction.Axis.X;
		int from = alongX ? (side == Direction.EAST ? room.minX() : room.maxX()) : (side == Direction.SOUTH ? room.minZ() : room.maxZ());
		int step = -side.getAxisDirection().getStep();
		int end = (alongX ? hole.getMiddleBlockX() : hole.getMiddleBlockZ()) + side.getAxisDirection().getStep() * 6;
		int midX = hole.getMiddleBlockX();
		int midZ = hole.getMiddleBlockZ();
		int floor = hall.minY();
		RandomSource random = RandomSource.create(level.getSeed() ^ hole.pack() ^ 0x5EA11L);
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		BlockState air = Blocks.AIR.defaultBlockState();
		int index = 0;
		for (int along = from; along != end + step; along += step, index++) {
			// The room's own wall stops short: the first two blocks are its doorway (carved through the wall).
			for (int across = -1; across <= 1; across++) {
				int x = alongX ? along : midX + across;
				int z = alongX ? midZ + across : along;
				BlockState below = level.getBlockState(pos.set(x, floor, z));
				if (!below.isSolid() || !below.getFluidState().isEmpty()) {
					level.setBlock(pos, Blocks.OAK_PLANKS.defaultBlockState(), 2);
				}
				for (int up = 1; up <= 3; up++) {
					level.setBlock(pos.set(x, floor + up, z), air, 2);
				}
				// Seal fluids out of the sides and ceiling.
				for (int up = 0; up <= 4; up++) {
					for (int edge : new int[]{-2, 2}) {
						int sx = alongX ? along : midX + edge;
						int sz = alongX ? midZ + edge : along;
						if (!level.getFluidState(pos.set(sx, floor + up, sz)).isEmpty()) {
							level.setBlock(pos, Blocks.COBBLED_DEEPSLATE.defaultBlockState(), 2);
						}
					}
				}
				if (!level.getFluidState(pos.set(x, floor + 4, z)).isEmpty()) {
					level.setBlock(pos, Blocks.COBBLED_DEEPSLATE.defaultBlockState(), 2);
				}
			}
			// A timber frame every 4 blocks: posts at both sides, a beam across the top.
			if (index % 4 == 2 && index > 1) {
				for (int up = 1; up <= 2; up++) {
					for (int edge : new int[]{-1, 1}) {
						pos.set(alongX ? along : midX + edge, floor + up, alongX ? midZ + edge : along);
						level.setBlock(pos, Blocks.OAK_FENCE.defaultBlockState(), 2);
					}
				}
				for (int across = -1; across <= 1; across++) {
					pos.set(alongX ? along : midX + across, floor + 3, alongX ? midZ + across : along);
					level.setBlock(pos, Blocks.OAK_PLANKS.defaultBlockState(), 2);
				}
			} else if (random.nextInt(7) == 0) {
				pos.set(alongX ? along : midX + random.nextInt(3) - 1, floor + 3, alongX ? midZ + random.nextInt(3) - 1 : along);
				if (level.getBlockState(pos).isAir()) {
					level.setBlock(pos, Blocks.COBWEB.defaultBlockState(), 2);
				}
			}
			// Dead track down the middle, with gaps.
			if (random.nextInt(3) != 0) {
				pos.set(alongX ? along : midX, floor + 1, alongX ? midZ : along);
				if (level.getBlockState(pos).isAir()) {
					level.setBlock(pos, Blocks.RAIL.defaultBlockState().setValue(
						net.minecraft.world.level.block.RailBlock.SHAPE,
						alongX ? net.minecraft.world.level.block.state.properties.RailShape.EAST_WEST
							: net.minecraft.world.level.block.state.properties.RailShape.NORTH_SOUTH), 2);
				}
			}
		}
	}

	private static void placePieces(ServerLevel level, Holder<Structure> mineshaft, List<StructurePiece> pieces, ChunkPos hole, Direction side) {
		// The start is recorded in the room's chunk (loaded, unlike the layout's own source chunk perhaps).
		ChunkPos source = ChunkPos.containing(pieces.getFirst().getBoundingBox().getCenter());
		StructureStart start = new StructureStart(mineshaft.value(), source, 0, new PiecesContainer(pieces));
		RandomSource random = RandomSource.create(level.getSeed() ^ source.pack() ^ 0x2545F4914F6CDD1DL);
		// Only the chunks the kept pieces touch (all loaded, see allowedAt).
		java.util.Set<Long> touched = new java.util.LinkedHashSet<>();
		for (StructurePiece piece : pieces) {
			BoundingBox box = piece.getBoundingBox();
			for (int cx = box.minX() >> 4; cx <= box.maxX() >> 4; cx++) {
				for (int cz = box.minZ() >> 4; cz <= box.maxZ() >> 4; cz++) {
					touched.add(ChunkPos.pack(cx, cz));
				}
			}
		}
		FillManager.runUntracked(() -> {
			for (long key : touched) {
				ChunkPos chunkPos = ChunkPos.unpack(key);
				LevelChunk chunk = level.getChunkSource().getChunkNow(chunkPos.x(), chunkPos.z());
				if (chunk == null) {
					continue;
				}
				BoundingBox chunkBox = new BoundingBox(chunkPos.getMinBlockX(), level.getMinY(), chunkPos.getMinBlockZ(),
					chunkPos.getMaxBlockX(), level.getMaxY(), chunkPos.getMaxBlockZ());
				start.placeInChunk(level, level.structureManager(), level.getChunkSource().getGenerator(), random, chunkBox, chunkPos);
				chunk.addReferenceForStructure(mineshaft.value(), source.pack());
				chunk.markUnsaved();
			}
			LevelChunk sourceChunk = level.getChunk(source.x(), source.z());
			sourceChunk.setStartForStructure(mineshaft.value(), start);
			sourceChunk.markUnsaved();
			// Doorways first, so the room's furniture fits round them.
			List<Doorway> doorways = doorways(level, pieces);
			LongOpenHashSet clear = clearColumns(pieces.getFirst().getBoundingBox(), doorways, hole, side);
			buildSealedRoom(level, pieces.getFirst().getBoundingBox(), random, clear);
			openDoorways(level, doorways);
		});
	}

	/**
	 * Rebuilds the mineshaft's start room as a disused deepslate-brick storage room (the
	 * corridors' doorways are opened afterwards, {@link #openDoorways}): barrels and chests along the
	 * walls holding badly damaged tools and redstone parts, a workbench and a dead row of
	 * redstone components, unlit lamps, scorch marks and cobwebs.
	 */
	private static void buildSealedRoom(ServerLevel level, BoundingBox box, RandomSource random, LongOpenHashSet clear) {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		int floor = box.minY();
		// The vanilla room's full height: corridors can leave it high up its walls, as in vanilla.
		int top = box.maxY();
		for (int x = box.minX(); x <= box.maxX(); x++) {
			for (int z = box.minZ(); z <= box.maxZ(); z++) {
				for (int y = floor; y <= top; y++) {
					boolean shell = x == box.minX() || x == box.maxX() || z == box.minZ() || z == box.maxZ() || y == floor || y == top;
					BlockState state;
					if (!shell) {
						state = Blocks.AIR.defaultBlockState();
					} else if (y == floor) {
						int roll = random.nextInt(14);
						// Scorch marks on the floor.
						state = roll == 0 ? Blocks.BLACKSTONE.defaultBlockState()
							: roll == 1 ? Blocks.SOUL_SOIL.defaultBlockState()
							: roll < 4 ? Blocks.CRACKED_DEEPSLATE_TILES.defaultBlockState()
							: Blocks.DEEPSLATE_TILES.defaultBlockState();
					} else {
						int roll = random.nextInt(12);
						state = roll == 0 ? Blocks.POLISHED_BLACKSTONE.defaultBlockState()
							: roll < 4 ? Blocks.CRACKED_DEEPSLATE_BRICKS.defaultBlockState()
							: Blocks.DEEPSLATE_BRICKS.defaultBlockState();
					}
					level.setBlock(pos.set(x, y, z), state, NO_SPILL);
				}
			}
		}
		// Unlit lamps in the ceiling.
		BlockState lamp = Blocks.REDSTONE_LAMP.defaultBlockState().setValue(RedstoneLampBlock.LIT, false);
		for (int x = box.minX() + 2; x < box.maxX() - 1; x += 3) {
			level.setBlock(pos.set(x, top, (box.minZ() + box.maxZ()) / 2), lamp, 2);
		}
		// Storage along both long walls: barrels and chests, some knocked over (barrels on their side).
		int y = floor + 1;
		for (int x = box.minX() + 1; x <= box.maxX() - 1; x++) {
			for (int z : new int[]{box.minZ() + 1, box.maxZ() - 1}) {
				if (random.nextInt(3) == 0 || clear.contains(ChunkPos.pack(x, z))) {
					continue;
				}
				pos.set(x, y, z);
				if (random.nextInt(4) == 0) {
					level.setBlock(pos, Blocks.CHEST.defaultBlockState(), 2);
					fillContainer(level, pos.immutable(), random, 3 + random.nextInt(5));
				} else {
					Direction facing = Direction.Plane.HORIZONTAL.getRandomDirection(random);
					level.setBlock(pos, Blocks.BARREL.defaultBlockState()
						.setValue(net.minecraft.world.level.block.BarrelBlock.FACING, random.nextInt(3) == 0 ? facing : Direction.UP), 2);
					// Most barrels still hold a few leftovers; some were emptied.
					if (random.nextInt(4) != 0) {
						fillContainer(level, pos.immutable(), random, 1 + random.nextInt(4));
					}
					if (random.nextBoolean()) {
						level.setBlock(pos.above(), Blocks.BARREL.defaultBlockState(), 2);
						if (random.nextInt(4) != 0) {
							fillContainer(level, pos.above(), random, 1 + random.nextInt(4));
						}
					}
				}
			}
		}
		int containers = 0;
		int stocked = 0;
		List<BlockPos> storage = new ArrayList<>();
		for (int cx = box.minX(); cx <= box.maxX(); cx++) {
			for (int cz = box.minZ(); cz <= box.maxZ(); cz++) {
				for (int cy = y; cy <= y + 1; cy++) {
					if (level.getBlockEntity(pos.set(cx, cy, cz)) instanceof net.minecraft.world.Container container) {
						containers++;
						storage.add(pos.immutable());
						if (!container.isEmpty()) {
							stocked++;
						}
					}
				}
			}
		}
		DeepWorld.LOGGER.info("Deep World: first-hole storage room has {} chests and barrels, {} with items", containers, stocked);
		// A workbench and a dead row of redstone parts across the middle.
		int midZ = (box.minZ() + box.maxZ()) / 2;
		int x = box.minX() + 2;
		if (!clear.contains(ChunkPos.pack(x, midZ))) {
			level.setBlock(pos.set(x, y, midZ), Blocks.CRAFTING_TABLE.defaultBlockState(), 2);
		}
		Block[] parts = {Blocks.PISTON, Blocks.STICKY_PISTON, Blocks.OBSERVER, Blocks.COMPARATOR, Blocks.REPEATER, Blocks.HOPPER, Blocks.DROPPER};
		for (x = box.minX() + 4; x <= box.maxX() - 3; x++) {
			if (random.nextInt(4) != 0 && !clear.contains(ChunkPos.pack(x, midZ))) {
				level.setBlock(pos.set(x, y, midZ), parts[random.nextInt(parts.length)].defaultBlockState(), 2);
			}
		}
		// (Not where a stacked barrel stands: replacing one would lose what's in it.)
		if (level.getBlockState(pos.set(box.maxX() - 1, y + 1, box.minZ() + 1)).isAir()
			&& !clear.contains(ChunkPos.pack(box.maxX() - 1, box.minZ() + 1))) {
			level.setBlock(pos, Blocks.LEVER.defaultBlockState().setValue(net.minecraft.world.level.block.LeverBlock.FACING, Direction.WEST)
				.setValue(net.minecraft.world.level.block.LeverBlock.FACE, net.minecraft.world.level.block.state.properties.AttachFace.WALL), 2);
		}
		// Coal left in a corner, and cobwebs in the corners and along the ceiling.
		if (!clear.contains(ChunkPos.pack(box.minX() + 1, box.maxZ() - 2))) {
			level.setBlock(pos.set(box.minX() + 1, y, box.maxZ() - 2), Blocks.COAL_BLOCK.defaultBlockState(), 2);
		}
		for (int cx = box.minX() + 1; cx <= box.maxX() - 1; cx++) {
			for (int cz = box.minZ() + 1; cz <= box.maxZ() - 1; cz++) {
				boolean corner = (cx == box.minX() + 1 || cx == box.maxX() - 1) && (cz == box.minZ() + 1 || cz == box.maxZ() - 1);
				pos.set(cx, top - 1, cz);
				if ((corner || random.nextInt(6) == 0) && level.getBlockState(pos).isAir()) {
					level.setBlock(pos, Blocks.COBWEB.defaultBlockState(), 2);
				}
				pos.set(cx, y, cz);
				if (corner && level.getBlockState(pos).isAir()) {
					level.setBlock(pos, Blocks.COBWEB.defaultBlockState(), 2);
				}
			}
		}
	}

	/** Replaces a block without dropping it or, for a chest or barrel, what's in it. */
	private static final int NO_SPILL = Block.UPDATE_CLIENTS | Block.UPDATE_SUPPRESS_DROPS | Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS;

	/** A block of the room's wall with an open corridor outside it, and the block just inside it. */
	private record Doorway(BlockPos wall, BlockPos inner) {
	}

	/** Where the mineshaft's corridors meet the room: every wall block with an open corridor block right outside it. */
	private static List<Doorway> doorways(ServerLevel level, List<StructurePiece> pieces) {
		BoundingBox room = pieces.getFirst().getBoundingBox();
		List<Doorway> found = new ArrayList<>();
		BlockPos.MutableBlockPos outside = new BlockPos.MutableBlockPos();
		for (int y = room.minY() + 1; y < room.maxY(); y++) {
			for (int x = room.minX(); x <= room.maxX(); x++) {
				for (int z = room.minZ(); z <= room.maxZ(); z++) {
					boolean edgeX = x == room.minX() || x == room.maxX();
					boolean edgeZ = z == room.minZ() || z == room.maxZ();
					if (edgeX == edgeZ) {
						// Inside, or a corner.
						continue;
					}
					Direction out = edgeX ? (x == room.minX() ? Direction.WEST : Direction.EAST)
						: (z == room.minZ() ? Direction.NORTH : Direction.SOUTH);
					BlockPos wall = new BlockPos(x, y, z);
					outside.setWithOffset(wall, out);
					if (level.getBlockState(outside).isAir() && inCorridor(pieces, outside)) {
						found.add(new Doorway(wall, wall.relative(out.getOpposite())));
					}
				}
			}
		}
		return found;
	}

	/** Columns of the room's floor (packed x, z) to keep free of furniture: inside each low doorway, and inside the hallway's. */
	private static LongOpenHashSet clearColumns(BoundingBox room, List<Doorway> doorways, ChunkPos hole, Direction side) {
		LongOpenHashSet clear = new LongOpenHashSet();
		for (Doorway doorway : doorways) {
			// A corridor high up the wall leaves room for a stacked barrel under it.
			if (doorway.wall().getY() <= room.minY() + 3) {
				clear.add(ChunkPos.pack(doorway.inner().getX(), doorway.inner().getZ()));
			}
		}
		// The hallway comes in through the wall nearest the hole, 3 wide on the hole's middle line.
		for (int in = 1; in <= 2; in++) {
			for (int across = -1; across <= 1; across++) {
				int x = side == Direction.EAST ? room.minX() + in : side == Direction.WEST ? room.maxX() - in : hole.getMiddleBlockX() + across;
				int z = side == Direction.SOUTH ? room.minZ() + in : side == Direction.NORTH ? room.maxZ() - in : hole.getMiddleBlockZ() + across;
				clear.add(ChunkPos.pack(x, z));
			}
		}
		return clear;
	}

	/**
	 * Opens the room's walls where the mineshaft's corridors meet them, as vanilla's start room does: the doorways' wall
	 * blocks become air, and anything standing just inside is cleared (never storage: {@link #clearColumns}).
	 */
	private static void openDoorways(ServerLevel level, List<Doorway> doorways) {
		for (Doorway doorway : doorways) {
			level.setBlock(doorway.wall(), Blocks.AIR.defaultBlockState(), NO_SPILL);
			if (!level.getBlockState(doorway.inner()).isAir() && level.getBlockEntity(doorway.inner()) == null) {
				level.setBlock(doorway.inner(), Blocks.AIR.defaultBlockState(), NO_SPILL);
			}
		}
		DeepWorld.LOGGER.info("Deep World: first-hole mineshaft room opened {} wall blocks onto its corridors", doorways.size());
	}

	private static boolean inCorridor(List<StructurePiece> pieces, BlockPos pos) {
		for (int i = 1; i < pieces.size(); i++) {
			if (pieces.get(i).getBoundingBox().isInside(pos)) {
				return true;
			}
		}
		return false;
	}

	/** Badly damaged tools and leftover redstone parts, in a chest or barrel. */
	private static void fillContainer(ServerLevel level, BlockPos pos, RandomSource random, int items) {
		if (!(level.getBlockEntity(pos) instanceof net.minecraft.world.Container chest)) {
			return;
		}
		net.minecraft.world.item.Item[] tools = {
			net.minecraft.world.item.Items.IRON_PICKAXE, net.minecraft.world.item.Items.STONE_PICKAXE, net.minecraft.world.item.Items.IRON_SHOVEL,
			net.minecraft.world.item.Items.STONE_SHOVEL, net.minecraft.world.item.Items.IRON_AXE, net.minecraft.world.item.Items.STONE_AXE,
			net.minecraft.world.item.Items.SHEARS
		};
		net.minecraft.world.item.Item[] redstone = {
			net.minecraft.world.item.Items.REDSTONE, net.minecraft.world.item.Items.REPEATER, net.minecraft.world.item.Items.COMPARATOR,
			net.minecraft.world.item.Items.PISTON, net.minecraft.world.item.Items.OBSERVER, net.minecraft.world.item.Items.RAIL,
			net.minecraft.world.item.Items.POWERED_RAIL, net.minecraft.world.item.Items.REDSTONE_TORCH
		};
		for (int i = 0; i < items; i++) {
			net.minecraft.world.item.ItemStack stack;
			if (random.nextBoolean()) {
				stack = new net.minecraft.world.item.ItemStack(tools[random.nextInt(tools.length)]);
				// Nearly broken.
				stack.setDamageValue(stack.getMaxDamage() - 1 - random.nextInt(4));
			} else {
				net.minecraft.world.item.Item item = redstone[random.nextInt(redstone.length)];
				stack = new net.minecraft.world.item.ItemStack(item, 1 + random.nextInt(item == net.minecraft.world.item.Items.REDSTONE ? 12 : 3));
			}
			chest.setItem(random.nextInt(chest.getContainerSize()), stack);
		}
		chest.setChanged();
	}
}
