package dev.deepworld.worldgen;

import dev.deepworld.DeepWorld;
import dev.deepworld.world.DeepWorldState;
import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Queue;

/**
 * Automated worldgen checks for a hole dug straight down ({@code /deepworld hole test}).
 * For each test chunk: mark it as a hole before its area generates, wait for the shadow
 * area, then check:
 * <ol>
 * <li>Layers: every Y layer of the hole chunk from -65 to the floor is at least 30% non-air
 * (fluids count). Layers crossed by structures tagged {@code deepworld:crosses_hole} are
 * skipped and listed.</li>
 * <li>Showcase: with the hole chunk treated as dug, open space reachable from the shaft
 * between -2000 and -1500 (air and water; not lava), within the generated radius, includes
 * one huge connected space, and reaches well inside the hole's showcase ({@link Showcase}).</li>
 * <li>Floor: no air or fluid at the world's minimum Y in any generated chunk around the hole.</li>
 * </ol>
 */
public final class HoleTest {
	public static final TagKey<Structure> CROSSES_HOLE = TagKey.create(Registries.STRUCTURE, DeepWorld.id("crosses_hole"));
	private static final double MIN_LAYER_FILL = 0.30;
	private static final int CAVERN_MIN_Y = -2000;
	private static final int CAVERN_MAX_Y = -1500;
	/** "Huge": the reachable open space (not counting the shaft) has at least this volume... */
	private static final int HUGE_VOLUME = 150_000;
	/** ...and spans at least this far horizontally. */
	private static final int HUGE_SPAN = 150;
	/** Reachable blocks that must be well inside the showcase's main space. */
	private static final int SHOWCASE_BLOCKS = 20_000;
	private static final int RADIUS_CHUNKS = PregenManager.RADIUS_CHUNKS;
	private static final int SPACING_BLOCKS = 4096;

	private static final Queue<Run> RUNS = new ArrayDeque<>();
	private static Run active;

	private record Run(CommandSourceStack source, ChunkPos hole) {
	}

	private HoleTest() {
	}

	/** Queues tests for {@code count} chunks spaced far apart, starting near the source position. */
	public static void start(CommandSourceStack source, int count) {
		ServerLevel level = source.getLevel();
		ChunkPos origin = ChunkPos.containing(BlockPos.containing(source.getPosition()));
		DeepWorldState state = DeepWorldState.get(level);
		for (int i = 0; i < count; i++) {
			ChunkPos hole = new ChunkPos(origin.x() + (i + 1) * (SPACING_BLOCKS >> 4), origin.z() - (i % 2) * (SPACING_BLOCKS >> 5));
			state.addHole(hole.pack());
			PregenManager.anchor(state, hole);
			RUNS.add(new Run(source, hole));
		}
		source.sendSuccess(() -> DebugChat.auto("Hole test: queued " + count + " holes, " + SPACING_BLOCKS
			+ " blocks apart. Each waits for its shadow area to generate (about a minute)."), false);
	}

	public static void tick(ServerLevel level) {
		if (active == null) {
			active = RUNS.poll();
			if (active == null) {
				return;
			}
		}
		if (level.getGameTime() % 20L != 0L || !areaGenerated(level, active.hole)) {
			return;
		}
		Run run = active;
		active = null;
		try {
			report(run, evaluate(level, run.hole));
		} catch (RuntimeException e) {
			DeepWorld.LOGGER.error("Hole test failed to run at {}", run.hole, e);
			run.source.sendFailure(Component.literal("Hole test at " + run.hole + " crashed: " + e));
		}
	}

	private static boolean areaGenerated(ServerLevel level, ChunkPos hole) {
		DeepWorldState state = DeepWorldState.get(level);
		for (int dx = -RADIUS_CHUNKS; dx <= RADIUS_CHUNKS; dx++) {
			for (int dz = -RADIUS_CHUNKS; dz <= RADIUS_CHUNKS; dz++) {
				if (!state.isPregenerated(ChunkPos.pack(hole.x() + dx, hole.z() + dz))) {
					return false;
				}
			}
		}
		return true;
	}

	private record Result(ChunkPos hole, List<Integer> failedLayers, double lowestFill, int lowestLayer,
		List<String> excluded, long reachable, int spanX, int spanZ, long inShowcase, int openFloor, BlockPos firstOpenFloor) {
		boolean layersPass() {
			return this.failedLayers.isEmpty();
		}

		boolean cavernPass() {
			return this.reachable >= HUGE_VOLUME && Math.max(this.spanX, this.spanZ) >= HUGE_SPAN && this.inShowcase >= SHOWCASE_BLOCKS;
		}

		boolean floorPass() {
			return this.openFloor == 0;
		}
	}

	private static Result evaluate(ServerLevel overworld, ChunkPos hole) {
		ServerLevel shadow = overworld.getServer().getLevel(FillManager.SHADOW_DIMENSION);
		int size = (2 * RADIUS_CHUNKS + 1) * 16;
		int originX = (hole.x() - RADIUS_CHUNKS) * 16;
		int originZ = (hole.z() - RADIUS_CHUNKS) * 16;
		LevelChunk[] chunks = new LevelChunk[(2 * RADIUS_CHUNKS + 1) * (2 * RADIUS_CHUNKS + 1)];
		for (int dx = 0; dx <= 2 * RADIUS_CHUNKS; dx++) {
			for (int dz = 0; dz <= 2 * RADIUS_CHUNKS; dz++) {
				chunks[dx * (2 * RADIUS_CHUNKS + 1) + dz] = shadow.getChunk(hole.x() - RADIUS_CHUNKS + dx, hole.z() - RADIUS_CHUNKS + dz);
			}
		}
		LevelChunk holeChunk = chunks[RADIUS_CHUNKS * (2 * RADIUS_CHUNKS + 1) + RADIUS_CHUNKS];

		// 1. Layers, with structure exclusions.
		List<BoundingBoxNamed> crossing = crossingPieces(shadow, holeChunk);
		List<Integer> failed = new ArrayList<>();
		List<String> excluded = new ArrayList<>();
		double lowest = 1.0;
		int lowestLayer = 0;
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int y = -65; y >= shadow.getMinY(); y--) {
			String structure = crossingAt(crossing, holeChunk.getPos(), y);
			if (structure != null) {
				excluded.add(y + " (" + structure + ")");
				continue;
			}
			int filled = 0;
			for (int x = 0; x < 16; x++) {
				for (int z = 0; z < 16; z++) {
					if (!holeChunk.getBlockState(pos.set(hole.getMinBlockX() + x, y, hole.getMinBlockZ() + z)).isAir()) {
						filled++;
					}
				}
			}
			double fill = filled / 256.0;
			if (fill < lowest) {
				lowest = fill;
				lowestLayer = y;
			}
			if (fill < MIN_LAYER_FILL) {
				failed.add(y);
			}
		}

		// 2. Huge cavern: flood fill from the (dug) shaft through air and water.
		int height = CAVERN_MAX_Y - CAVERN_MIN_Y + 1;
		BitSet seen = new BitSet(size * size * height);
		IntArrayFIFOQueue queue = new IntArrayFIFOQueue();
		int shaftMinX = (hole.x() - (hole.x() - RADIUS_CHUNKS)) * 16;
		for (int x = shaftMinX; x < shaftMinX + 16; x++) {
			for (int z = shaftMinX; z < shaftMinX + 16; z++) {
				for (int y = 0; y < height; y++) {
					int index = (x * size + z) * height + y;
					seen.set(index);
					queue.enqueue(index);
				}
			}
		}
		long reachable = 0;
		long inShowcase = 0;
		Showcase showcase = Showcase.of(hole);
		Showcase.Column[] columns = new Showcase.Column[size * size];
		int minX = Integer.MAX_VALUE;
		int maxX = Integer.MIN_VALUE;
		int minZ = Integer.MAX_VALUE;
		int maxZ = Integer.MIN_VALUE;
		int[][] steps = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
		while (!queue.isEmpty()) {
			int index = queue.dequeueInt();
			int y = index % height;
			int xz = index / height;
			int x = xz / size;
			int z = xz % size;
			boolean inShaft = x >= shaftMinX && x < shaftMinX + 16 && z >= shaftMinX && z < shaftMinX + 16;
			if (!inShaft) {
				reachable++;
				minX = Math.min(minX, x);
				maxX = Math.max(maxX, x);
				minZ = Math.min(minZ, z);
				maxZ = Math.max(maxZ, z);
				if (inShowcase < SHOWCASE_BLOCKS) {
					Showcase.Column column = columns[x * size + z];
					if (column == null) {
						column = showcase.column(originX + x, originZ + z);
						columns[x * size + z] = column;
					}
					if (column.value(CAVERN_MIN_Y + y) < -0.4F) {
						inShowcase++;
					}
				}
			}
			for (int[] step : steps) {
				int nx = x + step[0];
				int ny = y + step[1];
				int nz = z + step[2];
				if (nx < 0 || nz < 0 || ny < 0 || nx >= size || nz >= size || ny >= height) {
					continue;
				}
				int next = (nx * size + nz) * height + ny;
				if (seen.get(next)) {
					continue;
				}
				seen.set(next);
				LevelChunk chunk = chunks[(nx >> 4) * (2 * RADIUS_CHUNKS + 1) + (nz >> 4)];
				BlockState state = chunk.getBlockState(pos.set(originX + nx, CAVERN_MIN_Y + ny, originZ + nz));
				if (state.isAir() || state.getFluidState().is(net.minecraft.tags.FluidTags.WATER)) {
					queue.enqueue(next);
				}
			}
		}

		// The tunnel to the showcase: its centreline should be open nearly everywhere.
		int tunnelOpen = 0;
		List<BlockPos> tunnel = showcase.tunnelCentre();
		List<String> closed = new ArrayList<>();
		for (int i = 0; i < tunnel.size(); i++) {
			BlockState state = shadow.getBlockState(tunnel.get(i));
			if (!state.isSolid()) {
				tunnelOpen++;
			} else {
				closed.add(i + ":" + state.getBlock().getName().getString() + "@" + tunnel.get(i).toShortString());
			}
		}
		DeepWorld.LOGGER.info("Hole test at {}: tunnel centreline open at {} of {} points (from {} to {}); closed: {}",
			hole, tunnelOpen, tunnel.size(), tunnel.getFirst().toShortString(), tunnel.getLast().toShortString(), closed);
		// 3. Floor.
		int openFloor = 0;
		BlockPos firstOpen = null;
		int floorY = shadow.getMinY();
		for (LevelChunk chunk : chunks) {
			for (int x = 0; x < 16; x++) {
				for (int z = 0; z < 16; z++) {
					BlockState state = chunk.getBlockState(pos.set(chunk.getPos().getMinBlockX() + x, floorY, chunk.getPos().getMinBlockZ() + z));
					if (state.isAir() || !state.getFluidState().isEmpty()) {
						openFloor++;
						if (firstOpen == null) {
							firstOpen = pos.immutable();
						}
					}
				}
			}
		}
		int spanX = reachable == 0 ? 0 : maxX - minX + 1;
		int spanZ = reachable == 0 ? 0 : maxZ - minZ + 1;
		return new Result(hole, failed, lowest, lowestLayer, excluded, reachable, spanX, spanZ, inShowcase, openFloor, firstOpen);
	}

	private record BoundingBoxNamed(net.minecraft.world.level.levelgen.structure.BoundingBox box, String name) {
	}

	private static List<BoundingBoxNamed> crossingPieces(ServerLevel shadow, LevelChunk holeChunk) {
		List<BoundingBoxNamed> result = new ArrayList<>();
		var registry = shadow.registryAccess().lookupOrThrow(Registries.STRUCTURE);
		holeChunk.getAllReferences().forEach((structure, references) -> {
			var holder = registry.wrapAsHolder(structure);
			if (!holder.is(CROSSES_HOLE)) {
				return;
			}
			Identifier id = registry.getKey(structure);
			for (long reference : references) {
				ChunkPos startChunk = ChunkPos.unpack(reference);
				var start = shadow.getChunk(startChunk.x(), startChunk.z()).getStartForStructure(structure);
				if (start == null) {
					continue;
				}
				for (StructurePiece piece : start.getPieces()) {
					result.add(new BoundingBoxNamed(piece.getBoundingBox(), id == null ? "?" : id.toString()));
				}
			}
		});
		return result;
	}

	private static String crossingAt(List<BoundingBoxNamed> pieces, ChunkPos chunk, int y) {
		for (BoundingBoxNamed piece : pieces) {
			var box = piece.box();
			if (y >= box.minY() && y <= box.maxY() && box.maxX() >= chunk.getMinBlockX() && box.minX() <= chunk.getMaxBlockX()
				&& box.maxZ() >= chunk.getMinBlockZ() && box.minZ() <= chunk.getMaxBlockZ()) {
				return piece.name();
			}
		}
		return null;
	}

	private static void report(Run run, Result result) {
		String text = String.format(
			"Hole test at chunk %s: %s%n"
				+ "  Layers (>= %.0f%% non-air): %s, lowest %.1f%% at y=%d%s%s%n"
				+ "  Showcase %d..%d: %s, reachable open %d blocks, span %dx%d, %s%d inside the showcase (need %d blocks, %d span, %d inside)%n"
				+ "  Floor: %s%s",
			result.hole(), result.layersPass() && result.cavernPass() && result.floorPass() ? "PASS" : "FAIL",
			MIN_LAYER_FILL * 100, result.layersPass() ? "pass" : "FAIL (" + result.failedLayers().size() + " layers, e.g. "
				+ result.failedLayers().subList(0, Math.min(8, result.failedLayers().size())) + ")",
			result.lowestFill() * 100, result.lowestLayer(),
			result.excluded().isEmpty() ? "" : ", excluded: " + result.excluded().size() + " layers",
			result.excluded().isEmpty() ? "" : " " + result.excluded().subList(0, Math.min(4, result.excluded().size())),
			CAVERN_MIN_Y, CAVERN_MAX_Y, result.cavernPass() ? "pass" : "FAIL", result.reachable(), result.spanX(), result.spanZ(),
			result.inShowcase() >= SHOWCASE_BLOCKS ? "at least " : "", result.inShowcase(), HUGE_VOLUME, HUGE_SPAN, SHOWCASE_BLOCKS,
			result.floorPass() ? "pass" : "FAIL (" + result.openFloor() + " open blocks at the minimum Y, first at "
				+ result.firstOpenFloor().toShortString() + ")", ""
		);
		DeepWorld.LOGGER.info(text);
		run.source.sendSuccess(() -> DebugChat.auto(text), false);
	}
}
