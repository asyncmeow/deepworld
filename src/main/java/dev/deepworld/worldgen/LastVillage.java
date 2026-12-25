package dev.deepworld.worldgen;

import dev.deepworld.world.DeepWorldState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/**
 * The Last Village (once per server, beside the first hole someone gets deep in): about 40
 * people in houses dug into the walls of a big chamber and the galleries round it, near the
 * floor, on the side of the hole away from its showcase, joined to the hole wall by a winding
 * cave passage. The caves ({@link TownShape}) are carved and the village ({@link TownBuilder})
 * built into the shadow a chunk at a time ({@link ShadowBuild}).
 */
public final class LastVillage implements AnchorSystem.Anchored {
	public static final String ID = "last_village";
	private static final int CENTRE_Y = -1998;
	private static final double RADIUS = 100.0;
	/** How far the town reaches from its middle, for the copy reach (FillManager). */
	static final int REACH = 140;
	private static final double RADIUS_UP = 34.0;
	private static final double RADIUS_DOWN = 10.0;
	/** Hole centre to cavern centre: clear of the hole even where the wall noise pushes the cavern out. */
	private static final int DISTANCE = 152;
	/** Fluids this far above the cavern's sealed shell are turned to rock too. */
	private static final int SEAL_ABOVE = 48;
	private static final int QUIET = net.minecraft.world.level.block.Block.UPDATE_CLIENTS | net.minecraft.world.level.block.Block.UPDATE_KNOWN_SHAPE;

	@Override
	public String id() {
		return ID;
	}

	@Override
	public int depth() {
		return CENTRE_Y;
	}

	@Override
	public int triggerAbove() {
		return 500;
	}

	@Override
	public boolean requiresHole() {
		return true;
	}

	@Override
	public boolean isPlaced(DeepWorldState state) {
		return state.isLastVillagePlaced();
	}

	private static Direction side(ChunkPos hole) {
		// The side facing away from the hole's showcase.
		Showcase showcase = Showcase.of(hole);
		double awayX = hole.getMiddleBlockX() - showcase.centreX();
		double awayZ = hole.getMiddleBlockZ() - showcase.centreZ();
		List<Direction> sides = new ArrayList<>(List.of(HoleWallTunnel.SIDES));
		sides.sort(Comparator.comparingDouble(candidate -> -(candidate.getStepX() * awayX + candidate.getStepZ() * awayZ)));
		return sides.getFirst();
	}

	static CavernField.Cavern cavern(ChunkPos hole) {
		BlockPos centre = HoleWallTunnel.out(hole, side(hole), DISTANCE, CENTRE_Y);
		double reach = TownShape.REACH / RADIUS;
		// Y: ten blocks of shell below the floor, and the dome with a dozen above.
		return new CavernField.Cavern(centre.getX(), centre.getY(), centre.getZ(), RADIUS, RADIUS_UP, RADIUS_DOWN, RADIUS,
			null, Integer.MIN_VALUE, 0.0,
			(int) Math.floor(centre.getX() - RADIUS * reach), (int) Math.ceil(centre.getX() + RADIUS * reach),
			(int) Math.floor(centre.getY() - RADIUS_DOWN) - 10, (int) Math.ceil(centre.getY() + RADIUS_UP * 1.15) + 12,
			(int) Math.floor(centre.getZ() - RADIUS * reach), (int) Math.ceil(centre.getZ() + RADIUS * reach));
	}

	@Override
	public Collection<Long> footprint(ServerLevel overworld, ChunkPos hole) {
		CavernField.Cavern cavern = cavern(hole);
		List<Long> chunks = new ArrayList<>();
		for (int cx = cavern.minX() >> 4; cx <= cavern.maxX() >> 4; cx++) {
			for (int cz = cavern.minZ() >> 4; cz <= cavern.maxZ() >> 4; cz++) {
				chunks.add(ChunkPos.pack(cx, cz));
			}
		}
		// And the passage to the hole.
		Direction side = side(hole);
		for (int d = 0; d <= DISTANCE; d += 8) {
			BlockPos at = HoleWallTunnel.out(hole, side, d, CENTRE_Y);
			chunks.add(ChunkPos.pack(at.getX() >> 4, at.getZ() >> 4));
		}
		return chunks;
	}

	@Override
	public BlockPos place(ServerLevel overworld, ServerLevel shadow, ChunkPos hole, RandomSource random) {
		return CavernField.current() == null ? null : build(overworld, shadow, hole);
	}

	/** Builds it, or what's left of it. The same every time for the same hole. */
	static BlockPos build(ServerLevel overworld, ServerLevel shadow, ChunkPos hole) {
		CavernField.Cavern cavern = cavern(hole);
		Direction side = side(hole);
		long seed = Hashing.hash(overworld.getSeed(), cavern.cx(), cavern.cy(), cavern.cz());
		Direction entry = side.getOpposite();
		TownShape shape = new TownShape(cavern, seed, entry);
		int plazaY = shape.plazaFloor();
		BlockPos centre = new BlockPos(cavern.cx(), plazaY + 1, cavern.cz());

		List<ChunkPos> chunks = new ArrayList<>();
		for (int cx = cavern.minX() >> 4; cx <= cavern.maxX() >> 4; cx++) {
			for (int cz = cavern.minZ() >> 4; cz <= cavern.maxZ() >> 4; cz++) {
				chunks.add(new ChunkPos(cx, cz));
			}
		}
		// Middle first, so the plaza is there soonest.
		chunks.sort(Comparator.comparingInt(c -> Math.abs(c.x() - (cavern.cx() >> 4)) + Math.abs(c.z() - (cavern.cz() >> 4))));
		ShadowBuild.startKept(overworld, ID, hole, "the Last Village", chunks, cavern.minY(), cavern.maxY() + SEAL_ABOVE,
			chunk -> buildChunk(shadow, shape, cavern, entry, seed, chunk),
			() -> {
				BlockPos edge = HoleWallTunnel.out(hole, side, DISTANCE - TownShape.JUNCTION - 5, plazaY);
				int floorY = shape.floor(edge.getX(), edge.getZ());
				fixChunkEdges(shadow, overworld, cavern, chunks);
				var passage = HoleWallTunnel.carve(shadow, hole, side, edge.atY(floorY), floorY);
				FillManager.refill(overworld, passage.minX() - 1, passage.minY() - 1, passage.minZ() - 1,
					passage.maxX() + 1, passage.maxY() + 1, passage.maxZ() + 1);
				light(shadow, shape, cavern, chunks, () -> ShadowBuild.finished(overworld, ID, hole));
			});
		DeepWorldState.get(overworld).setLastVillage(centre);
		return centre;
	}

	/**
	 * The town is built one chunk at a time without neighbour updates, so fences, walls, panes and bars on a chunk's
	 * edge never joined the ones across it (gaps animals walk out of). Once every chunk is built, works out their
	 * shapes again from their neighbours along every chunk edge, and re-copies what changed.
	 */
	private static void fixChunkEdges(ServerLevel shadow, ServerLevel overworld, CavernField.Cavern cavern, List<ChunkPos> chunks) {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		int fixed = 0;
		for (ChunkPos chunk : chunks) {
			int changed = 0;
			for (int i = 0; i < 16; i++) {
				int[][] edge = {{chunk.getMinBlockX(), chunk.getMinBlockZ() + i}, {chunk.getMaxBlockX(), chunk.getMinBlockZ() + i},
					{chunk.getMinBlockX() + i, chunk.getMinBlockZ()}, {chunk.getMinBlockX() + i, chunk.getMaxBlockZ()}};
				for (int[] at : edge) {
					for (int y = cavern.minY(); y <= cavern.maxY(); y++) {
						BlockState state = shadow.getBlockState(pos.set(at[0], y, at[1]));
						if (!(state.getBlock() instanceof net.minecraft.world.level.block.CrossCollisionBlock
							|| state.getBlock() instanceof net.minecraft.world.level.block.WallBlock)) {
							continue;
						}
						BlockState joined = net.minecraft.world.level.block.Block.updateFromNeighbourShapes(state, shadow, pos);
						if (joined != state) {
							shadow.setBlock(pos, joined, QUIET);
							changed++;
						}
					}
				}
			}
			if (changed > 0) {
				fixed += changed;
				FillManager.refill(overworld, chunk.getMinBlockX(), cavern.minY(), chunk.getMinBlockZ(), chunk.getMaxBlockX(), cavern.maxY(), chunk.getMaxBlockZ());
			}
		}
		dev.deepworld.DeepWorld.LOGGER.info("Deep World: joined {} fences and walls across chunk edges in the Last Village", fixed);
	}

	/**
	 * One chunk's share: carve its part of the caves, make everything else in the village's block of rock solid (every gap
	 * and fluid, so no other cave opens into it), turn every fluid up to {@link #SEAL_ABOVE} blocks above that into rock (no
	 * lava falls), then build its part of the village. A cave village or city that reaches into that rock is left as it is,
	 * unless it's right by the village's own caves: filled in, it would bury everyone in it.
	 */
	private static void buildChunk(ServerLevel shadow, TownShape shape, CavernField.Cavern cavern, Direction entry, long seed, ChunkPos chunk) {
		BlockState rock = Blocks.DEEPSLATE.defaultBlockState();
		BlockState air = Blocks.AIR.defaultBlockState();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		List<CavernField.Cavern> neighbours = new ArrayList<>();
		CavernField field = CavernField.current();
		// Cave villages keep off this site (CavernField), but one can be here from before the hole was.
		if (field != null && hasCaveVillage(shadow, chunk)) {
			for (CavernField.Cavern other : field.cavernsIn(chunk.getMinBlockX(), cavern.minY(), chunk.getMinBlockZ(),
				chunk.getMaxBlockX(), cavern.maxY() + SEAL_ABOVE, chunk.getMaxBlockZ(), false)) {
				if (CaveVillageStructure.hasVillage(other)) {
					neighbours.add(other);
				}
			}
		}
		for (int x = chunk.getMinBlockX(); x <= chunk.getMaxBlockX(); x++) {
			for (int z = chunk.getMinBlockZ(); z <= chunk.getMaxBlockZ(); z++) {
				if (!shape.inside(x, z)) {
					continue;
				}
				int own = neighbours.isEmpty() ? 0 : ownTop(shape, cavern, x, z);
				for (int y = cavern.minY(); y <= cavern.maxY() + SEAL_ABOVE; y++) {
					pos.set(x, y, z);
					BlockState state = shadow.getBlockState(pos);
					if (!neighbours.isEmpty() && y > own && inAny(neighbours, x, y, z)) {
						continue;
					}
					// No neighbour updates: they'd pop clusters and drop gravel as the rock round them changes.
					if (shape.open(x, y, z)) {
						if (!state.isAir()) {
							shadow.setBlock(pos, air, QUIET);
						}
					} else if (!state.getFluidState().isEmpty()
						|| (y <= cavern.maxY() && (!state.isSolid() || state.getBlock() instanceof net.minecraft.world.level.block.FallingBlock))) {
						shadow.setBlock(pos, rock, QUIET);
					} else if (state.is(Blocks.MAGMA_BLOCK)) {
						// It burns the golems that walk over it.
						shadow.setBlock(pos, Blocks.NETHERRACK.defaultBlockState(), QUIET);
					}
				}
			}
		}
		BoundingBox chunkBox = new BoundingBox(chunk.getMinBlockX(), cavern.minY() - 16, chunk.getMinBlockZ(),
			chunk.getMaxBlockX(), cavern.maxY() + 8, chunk.getMaxBlockZ());
		new TownBuilder(shadow, chunkBox, shape, entry, seed).build();
	}

	private static boolean hasCaveVillage(ServerLevel shadow, ChunkPos chunk) {
		return shadow.getChunk(chunk.x(), chunk.z()).getAllReferences().entrySet().stream()
			.anyMatch(entry -> entry.getKey() instanceof CaveVillageStructure && !entry.getValue().isEmpty());
	}

	/** Lanterns wherever the finished village still has a floor dark enough for monsters. */
	private static void light(ServerLevel shadow, TownShape shape, CavernField.Cavern cavern, List<ChunkPos> chunks, Runnable whenDone) {
		BoundingBox all = new BoundingBox(cavern.minX(), cavern.minY(), cavern.minZ(), cavern.maxX(), cavern.maxY(), cavern.maxZ());
		int[] hung = {0};
		ShadowBuild.startLooking("the Last Village's lights", chunks, cavern.minY(), cavern.maxY(), chunk -> {
			// Nothing but the village is open in its block of rock, up to a neighbour over it.
			int more = VillageLights.light(shadow, all, chunk, List.of(),
				pos -> shape.inside(pos.getX(), pos.getZ()) && pos.getY() <= ownTop(shape, cavern, pos.getX(), pos.getZ())).size();
			hung[0] += more;
			return more > 0;
		}, () -> {
			dev.deepworld.DeepWorld.LOGGER.info("Deep World: hung {} more lanterns in the Last Village's dark places", hung[0]);
			whenDone.run();
		});
	}

	/** How far round and over its own caves the village needs the rock to itself, for its houses. */
	private static final int OWN_ROUND = 12;
	private static final int OWN_OVER = 6;

	/** The highest the village's own space reaches at a column: over its caves near there, or nothing if there are none. */
	private static int ownTop(TownShape shape, CavernField.Cavern cavern, int x, int z) {
		int top = cavern.minY() - 1;
		for (int dx = -OWN_ROUND; dx <= OWN_ROUND; dx += OWN_ROUND / 2) {
			for (int dz = -OWN_ROUND; dz <= OWN_ROUND; dz += OWN_ROUND / 2) {
				if (shape.open(x + dx, z + dz)) {
					top = Math.max(top, shape.ceiling(x + dx, z + dz) + OWN_OVER);
				}
			}
		}
		return top;
	}

	private static boolean inAny(List<CavernField.Cavern> caverns, int x, int y, int z) {
		for (CavernField.Cavern cavern : caverns) {
			if (x >= cavern.minX() && x <= cavern.maxX() && y >= cavern.minY() && y <= cavern.maxY() && z >= cavern.minZ() && z <= cavern.maxZ()) {
				return true;
			}
		}
		return false;
	}
}
