package dev.deepworld.worldgen;

import dev.deepworld.DeepWorld;
import dev.deepworld.world.DeepWorldState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Gets a showcase ready before players see it, so walking in doesn't show placeholder rock
 * being replaced chunk by chunk.
 *
 * <p>Focus: the tunnel's exit into the showcase, once a player near a hole is below
 * {@link #START_Y}; or the player's own position while inside a showcase.
 * <ul>
 * <li>Generation: shadow chunks within {@link #GENERATE_RADIUS} chunks of the focus are queued
 * for background generation (PregenManager), nearest first.</li>
 * <li>Copying: in loaded overworld chunks within {@link #COPY_RADIUS} of the focus whose
 * shadow chunk is generated, the sections the showcase can be open in are queued for copying,
 * nearest first, a few chunks at a time and only while the fill isn't busy, so it never gets
 * in the way of copying around players.</li>
 * </ul>
 */
public final class ShowcasePrep {
	/** Start once a player in a hole is this deep (the tunnel leaves the hole at about -1760). */
	private static final int START_Y = -1000;
	private static final int GENERATE_RADIUS = 16;
	private static final int COPY_RADIUS = 12;
	/** Only queue more copies while the fill has fewer chunks than this waiting or loading. */
	private static final int MAX_BACKLOG = 12;
	private static final int CHUNKS_PER_STEP = 6;

	private ShowcasePrep() {
	}

	// Whole-showcase generation ---------------------------------------------------------------

	/** Stored in DeepWorldState's anchor map (as hole chunk keys), so it resumes after a restart. */
	public static final String FULL_PREGEN_ID = "showcase_pregen";
	/** Start generating a hole's whole showcase once it's revealed and a player is within this many chunks of the hole. */
	private static final int AUTO_START_CHUNKS = 10;
	private static final boolean AUTO_START = true;
	/** Keep at most this many chunks queued in PregenManager, so generation near players always goes first. */
	private static final int QUEUE_TARGET = 32;
	/** Don't queue more while the server's average tick is longer than this. */
	private static final long MAX_TICK_NANOS = 40_000_000L;

	/** A hole's showcase footprint, nearest the tunnel exit first, and how far queueing has got. */
	private static final class FullPregen {
		final long[] chunks;
		int cursor;
		boolean logged;

		FullPregen(long[] chunks) {
			this.chunks = chunks;
		}
	}

	private static final java.util.Map<Long, FullPregen> FULL = new java.util.HashMap<>();

	/** Every chunk the showcase's main space can touch (any of its corners or middle in the open span), tunnel exit first. */
	private static long[] footprint(Showcase showcase) {
		int reach = (int) Math.ceil(Showcase.RADIUS * 1.35 / 16.0) + 3;
		int cx = (int) Math.floor(showcase.centreX()) >> 4;
		int cz = (int) Math.floor(showcase.centreZ()) >> 4;
		BlockPos exit = showcase.tunnelCentre().getLast();
		List<long[]> found = new ArrayList<>();
		for (int dx = -reach; dx <= reach; dx++) {
			for (int dz = -reach; dz <= reach; dz++) {
				int chunkX = cx + dx;
				int chunkZ = cz + dz;
				int x0 = chunkX * 16;
				int z0 = chunkZ * 16;
				boolean open = false;
				for (int[] at : new int[][]{{8, 8}, {0, 0}, {15, 0}, {0, 15}, {15, 15}}) {
					if (showcase.openSpan(x0 + at[0], z0 + at[1]) != null) {
						open = true;
						break;
					}
				}
				if (open) {
					long distance = (long) (chunkX * 16 - exit.getX()) * (chunkX * 16 - exit.getX())
						+ (long) (chunkZ * 16 - exit.getZ()) * (chunkZ * 16 - exit.getZ());
					found.add(new long[]{ChunkPos.pack(chunkX, chunkZ), distance});
				}
			}
		}
		found.sort(Comparator.comparingLong(entry -> entry[1]));
		long[] result = new long[found.size()];
		for (int i = 0; i < result.length; i++) {
			result[i] = found.get(i)[0];
		}
		return result;
	}

	/** Starts (or reports) generating the whole showcase of a hole. Returns false if it was already started. */
	public static boolean startFull(DeepWorldState state, ChunkPos hole) {
		boolean isNew = !state.anchorPlacements(FULL_PREGEN_ID).contains(hole.pack());
		if (isNew) {
			state.addAnchorPlacement(FULL_PREGEN_ID, hole.pack());
		}
		FULL.computeIfAbsent(hole.pack(), key -> new FullPregen(footprint(Showcase.of(hole))));
		return isNew;
	}

	/** {chunks in the footprint, chunks done}, or null if this hole's showcase isn't being generated. */
	public static int[] fullProgress(DeepWorldState state, ChunkPos hole) {
		if (!state.anchorPlacements(FULL_PREGEN_ID).contains(hole.pack())) {
			return null;
		}
		FullPregen full = FULL.computeIfAbsent(hole.pack(), key -> new FullPregen(footprint(Showcase.of(hole))));
		int done = 0;
		for (long key : full.chunks) {
			if (state.isPregenerated(key)) {
				done++;
			}
		}
		return new int[]{full.chunks.length, done};
	}

	private static void tickFull(ServerLevel level, DeepWorldState state) {
		if (AUTO_START && state.isRevealed()) {
			for (ServerPlayer player : level.players()) {
				ChunkPos hole = nearHole(state, player.chunkPosition(), AUTO_START_CHUNKS);
				if (hole != null && !state.anchorPlacements(FULL_PREGEN_ID).contains(hole.pack())) {
					startFull(state, hole);
					DeepWorld.LOGGER.info("Deep World: generating the whole showcase of hole {}", hole);
				}
			}
		}
		if (level.getServer().getAverageTickTimeNanos() > MAX_TICK_NANOS || PregenManager.queued() >= QUEUE_TARGET) {
			return;
		}
		for (long holeKey : state.anchorPlacements(FULL_PREGEN_ID)) {
			FullPregen full = FULL.computeIfAbsent(holeKey, key -> new FullPregen(footprint(Showcase.of(ChunkPos.unpack(key)))));
			while (full.cursor < full.chunks.length && PregenManager.queued() < QUEUE_TARGET) {
				PregenManager.queueChunk(state, full.chunks[full.cursor++]);
			}
			if (full.cursor >= full.chunks.length && !full.logged) {
				full.logged = true;
				DeepWorld.LOGGER.info("Deep World: all {} chunks of hole {}'s showcase are queued or generated",
					full.chunks.length, ChunkPos.unpack(holeKey));
			}
		}
	}

	public static void tick(ServerLevel level) {
		if (level.dimension() != Level.OVERWORLD || level.getGameTime() % 20L != 0L) {
			return;
		}
		DeepWorldState state = DeepWorldState.get(level);
		tickFull(level, state);
		if (!state.isRevealed()) {
			return;
		}
		List<BlockPos> foci = new ArrayList<>();
		for (ServerPlayer player : level.players()) {
			if (player.isSpectator()) {
				continue;
			}
			BlockPos at = player.blockPosition();
			if (at.getY() > START_Y) {
				continue;
			}
			if (Showcase.inside(at.getX(), at.getY(), at.getZ())) {
				foci.add(at);
				continue;
			}
			ChunkPos hole = nearHole(state, player.chunkPosition());
			if (hole != null) {
				foci.add(Showcase.of(hole).tunnelCentre().getLast());
			}
		}
		for (BlockPos focus : foci) {
			generateAround(state, focus);
		}
		for (BlockPos focus : foci) {
			copyAround(level, state, focus);
		}
	}

	private static ChunkPos nearHole(DeepWorldState state, ChunkPos at) {
		return nearHole(state, at, 10);
	}

	/** The nearest hole this close, or null. */
	private static ChunkPos nearHole(DeepWorldState state, ChunkPos at, int chunks) {
		ChunkPos nearest = null;
		int least = Integer.MAX_VALUE;
		for (long key : state.holeChunkKeys()) {
			ChunkPos hole = ChunkPos.unpack(key);
			int away = Math.max(Math.abs(hole.x() - at.x()), Math.abs(hole.z() - at.z()));
			if (away <= chunks && away < least) {
				nearest = hole;
				least = away;
			}
		}
		return nearest;
	}

	/** Queues every not-yet-generated shadow chunk within the radius, nearest first. */
	private static void generateAround(DeepWorldState state, BlockPos focus) {
		int fx = focus.getX() >> 4;
		int fz = focus.getZ() >> 4;
		long focusKey = ChunkPos.pack(fx, fz);
		if (focusKey == lastGenerateFocus && state.isPregenerated(focusKey)) {
			return;
		}
		lastGenerateFocus = focusKey;
		for (int[] offset : OFFSETS) {
			PregenManager.queueChunk(state, ChunkPos.pack(fx + offset[0], fz + offset[1]));
		}
	}

	private static long lastGenerateFocus = Long.MIN_VALUE;
	private static final List<int[]> OFFSETS = offsets(GENERATE_RADIUS);

	private static List<int[]> offsets(int radius) {
		List<int[]> offsets = new ArrayList<>();
		for (int dx = -radius; dx <= radius; dx++) {
			for (int dz = -radius; dz <= radius; dz++) {
				if (dx * dx + dz * dz <= radius * radius) {
					offsets.add(new int[]{dx, dz});
				}
			}
		}
		offsets.sort(Comparator.comparingInt(o -> o[0] * o[0] + o[1] * o[1]));
		return List.copyOf(offsets);
	}

	private static void copyAround(ServerLevel level, DeepWorldState state, BlockPos focus) {
		if (FillManager.backlog() >= MAX_BACKLOG) {
			return;
		}
		List<Showcase> showcases = Showcase.near(focus.getX() - COPY_RADIUS * 16, focus.getZ() - COPY_RADIUS * 16,
			focus.getX() + COPY_RADIUS * 16, focus.getZ() + COPY_RADIUS * 16);
		if (showcases.isEmpty()) {
			return;
		}
		int fx = focus.getX() >> 4;
		int fz = focus.getZ() >> 4;
		List<int[]> offsets = new ArrayList<>();
		for (int dx = -COPY_RADIUS; dx <= COPY_RADIUS; dx++) {
			for (int dz = -COPY_RADIUS; dz <= COPY_RADIUS; dz++) {
				offsets.add(new int[]{dx, dz});
			}
		}
		offsets.sort(Comparator.comparingInt(o -> o[0] * o[0] + o[1] * o[1]));
		int queued = 0;
		for (int[] offset : offsets) {
			ChunkPos chunk = new ChunkPos(fx + offset[0], fz + offset[1]);
			if (!state.isPregenerated(chunk.pack()) || level.getChunkSource().getChunkNow(chunk.x(), chunk.z()) == null) {
				continue;
			}
			// Sections the showcase can be open in, from its column at the chunk's middle.
			int top = Integer.MIN_VALUE;
			int bottom = Integer.MAX_VALUE;
			for (Showcase showcase : showcases) {
				int[] span = showcase.openSpan(chunk.getMiddleBlockX(), chunk.getMiddleBlockZ());
				if (span != null) {
					top = Math.max(top, span[0]);
					bottom = Math.min(bottom, span[1]);
				}
			}
			if (top == Integer.MIN_VALUE) {
				continue;
			}
			int topSection = Math.min(SectionPos.blockToSectionCoord(top), -5);
			int bottomSection = SectionPos.blockToSectionCoord(bottom);
			boolean missing = false;
			for (int sectionY = topSection; sectionY >= bottomSection && !missing; sectionY--) {
				missing = !state.isFilled(DeepWorldState.sectionKey(chunk.x(), sectionY, chunk.z()));
			}
			if (!missing) {
				continue;
			}
			FillManager.requestSections(level, chunk, bottomSection, topSection);
			if (++queued >= CHUNKS_PER_STEP) {
				return;
			}
		}
	}
}
