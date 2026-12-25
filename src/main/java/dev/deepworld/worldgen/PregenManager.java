package dev.deepworld.worldgen;

import dev.deepworld.DeepWorld;
import dev.deepworld.world.DeepWorldState;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Generates shadow chunks ahead of time around holes, in the background, so that when the
 * fill needs them they only have to be loaded from disk (generation is ~2 s per chunk;
 * copying is well under a millisecond per section).
 *
 * <p>A chunk becomes a hole anchor once {@link #HOLE_CHANGE_THRESHOLD} solid blocks were taken away in it
 * (about six fully dug layers), or, after the reveal, when a player is below Y -40 in it.
 * Every shadow chunk within {@link #RADIUS_CHUNKS} of an anchor is generated, nearest first,
 * a few at a time. Done chunks are remembered in DeepWorldState so restarts don't redo them.
 */
public final class PregenManager {
	public static final int RADIUS_CHUNKS = 8;
	private static final int HOLE_CHANGE_THRESHOLD = 1536;
	private static final int CONCURRENT_LOADS = 4;
	private static final int ANCHOR_CHECK_RADIUS = 2;
	/** Short: the chunk only needs to stay loaded until it's generated (it's saved on unload). */
	private static final TicketType PREGEN_TICKET = Registry.register(
		BuiltInRegistries.TICKET_TYPE,
		DeepWorld.id("shadow_pregen"),
		new TicketType(40L, TicketType.FLAG_LOADING | TicketType.FLAG_KEEP_DIMENSION_ACTIVE)
	);
	private static final List<int[]> OFFSETS = buildOffsets();
	private static final LongOpenHashSet ANCHORS = new LongOpenHashSet();
	private static final LinkedHashSet<Long> QUEUE = new LinkedHashSet<>();
	/** Chunk key -> game time the load started. */
	private static final it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap IN_FLIGHT = new it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap();
	/**
	 * A load that hasn't reported back by now is assumed lost (for example its ticket expired
	 * while the server was busy) and is queued again, so a few lost loads can't stall the queue.
	 */
	private static final long LOAD_TIMEOUT_TICKS = 1200L;

	private PregenManager() {
	}

	/** Forces class init during mod init, so the ticket type registers before registries freeze. */
	public static void bootstrap() {
	}

	private static List<int[]> buildOffsets() {
		List<int[]> offsets = new ArrayList<>();
		for (int dx = -RADIUS_CHUNKS; dx <= RADIUS_CHUNKS; dx++) {
			for (int dz = -RADIUS_CHUNKS; dz <= RADIUS_CHUNKS; dz++) {
				offsets.add(new int[]{dx, dz});
			}
		}
		offsets.sort(java.util.Comparator.comparingInt(o -> o[0] * o[0] + o[1] * o[1]));
		return List.copyOf(offsets);
	}

	private static long lastStartLoadsTick;
	private static long lastLoadStartedTick;
	private static long completed;

	public static String debugStatus(long now) {
		long oldest = IN_FLIGHT.values().longStream().map(start -> now - start).max().orElse(0L);
		return "queued " + QUEUE.size() + ", in flight " + IN_FLIGHT.size() + " (oldest " + oldest + " ticks)"
			+ ", startLoads " + (now - lastStartLoadsTick) + " ticks ago, last start " + (now - lastLoadStartedTick)
			+ " ticks ago, completed " + completed;
	}

	public static int queued() {
		return QUEUE.size() + IN_FLIGHT.size();
	}

	public static void tick(ServerLevel level) {
		if (level.dimension() != Level.OVERWORLD) {
			return;
		}
		DeepWorldState state = DeepWorldState.get(level);
		if (level.getGameTime() % 20L == 0L) {
			findAnchors(level, state);
		}
		startLoads(level, state);
	}

	private static void findAnchors(ServerLevel level, DeepWorldState state) {
		for (ServerPlayer player : level.players()) {
			ChunkPos center = player.chunkPosition();
			if (state.isRevealed() && player.getBlockY() < -40) {
				anchor(state, center);
			}
			for (int dx = -ANCHOR_CHECK_RADIUS; dx <= ANCHOR_CHECK_RADIUS; dx++) {
				for (int dz = -ANCHOR_CHECK_RADIUS; dz <= ANCHOR_CHECK_RADIUS; dz++) {
					ChunkPos chunkPos = new ChunkPos(center.x() + dx, center.z() + dz);
					if (state.dugCountInChunk(chunkPos) >= HOLE_CHANGE_THRESHOLD) {
						// Registered before its area is generated, so the shadow terrain there is guarded.
						if (!HoleRegistry.partOfHole(chunkPos) && state.addHole(chunkPos.pack())) {
							DeepWorld.LOGGER.info("Deep World: chunk {} is being dug as a hole", chunkPos);
							FirstHoleMineshaft.onHole(level, chunkPos);
						}
						anchor(state, chunkPos);
					}
				}
			}
		}
	}

	/** Queues one chunk for background generation (if it isn't done or underway). Returns true if newly queued. */
	public static boolean queueChunk(DeepWorldState state, long key) {
		return !state.isPregenerated(key) && !IN_FLIGHT.containsKey(key) && QUEUE.add(key);
	}

	/** Queues the area around a hole. Cheap to call repeatedly for the same chunk. */
	public static void anchor(DeepWorldState state, ChunkPos center) {
		if (!ANCHORS.add(center.pack())) {
			return;
		}
		int added = 0;
		for (int[] offset : OFFSETS) {
			long key = ChunkPos.pack(center.x() + offset[0], center.z() + offset[1]);
			if (!state.isPregenerated(key) && !IN_FLIGHT.containsKey(key) && QUEUE.add(key)) {
				added++;
			}
		}
		if (added > 0) {
			DeepWorld.LOGGER.info("Deep World: generating {} shadow chunks ahead around hole at chunk {}", added, center);
		}
	}

	private static void startLoads(ServerLevel level, DeepWorldState state) {
		ServerLevel shadow = level.getServer().getLevel(FillManager.SHADOW_DIMENSION);
		if (shadow == null) {
			return;
		}
		long now = level.getGameTime();
		lastStartLoadsTick = now;
		var lost = IN_FLIGHT.long2LongEntrySet().stream()
			.filter(entry -> now - entry.getLongValue() > LOAD_TIMEOUT_TICKS)
			.mapToLong(it.unimi.dsi.fastutil.longs.Long2LongMap.Entry::getLongKey)
			.toArray();
		for (long key : lost) {
			IN_FLIGHT.remove(key);
			if (!state.isPregenerated(key)) {
				QUEUE.add(key);
			}
		}
		var iterator = QUEUE.iterator();
		while (IN_FLIGHT.size() < CONCURRENT_LOADS && iterator.hasNext()) {
			long key = iterator.next();
			iterator.remove();
			if (state.isPregenerated(key)) {
				continue;
			}
			IN_FLIGHT.put(key, now);
			lastLoadStartedTick = now;
			shadow.getChunkSource()
				.addTicketAndLoadWithRadius(PREGEN_TICKET, ChunkPos.unpack(key), 0)
				.whenCompleteAsync((result, error) -> {
					IN_FLIGHT.remove(key);
					completed++;
					if (error == null) {
						// (Marked when the chunk loads; a load given up on, as when the server stops, comes here too.)
						if (shadow.getChunkSource().getChunkNow(ChunkPos.getX(key), ChunkPos.getZ(key)) == null) {
							return;
						}
						state.markPregenerated(key);
					} else {
						DeepWorld.LOGGER.warn("Shadow pregeneration of chunk {} failed", ChunkPos.unpack(key), error);
					}
				}, level.getServer());
		}
	}
}
