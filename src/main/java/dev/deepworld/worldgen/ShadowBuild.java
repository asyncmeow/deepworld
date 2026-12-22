package dev.deepworld.worldgen;

import dev.deepworld.DeepWorld;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.function.Consumer;

/**
 * Big anchored structures (like the Last Village) built into the shadow a chunk at a time, so
 * no single tick does millions of block changes. Each step builds one chunk's share, once that
 * shadow chunk is loaded (loads are requested a few chunks ahead, without blocking); after
 * each, anything of that chunk already copied into the overworld is copied again (players'
 * changes kept). Steps run for at most {@link #BUDGET_NANOS} a tick.
 */
public final class ShadowBuild {
	private static final long BUDGET_NANOS = 8_000_000L;
	private static final int LOAD_AHEAD = 12;
	private static final TicketType BUILD_TICKET = Registry.register(
		BuiltInRegistries.TICKET_TYPE,
		DeepWorld.id("shadow_build"),
		new TicketType(200L, TicketType.FLAG_LOADING | TicketType.FLAG_KEEP_DIMENSION_ACTIVE)
	);

	private record Job(String name, Deque<ChunkPos> chunks, Consumer<ChunkPos> perChunk, Runnable whenDone, int minY, int maxY,
		LongOpenHashSet requested) {
	}

	private static final Deque<Job> JOBS = new ArrayDeque<>();

	private ShadowBuild() {
	}

	/** Forces class init during mod init, so the ticket type registers before registries freeze. */
	public static void bootstrap() {
	}

	/** Builds {@code perChunk} for each chunk in turn, then runs {@code whenDone}. Y range is for re-copying. */
	public static void start(String name, List<ChunkPos> chunks, int minY, int maxY, Consumer<ChunkPos> perChunk, Runnable whenDone) {
		JOBS.add(new Job(name, new ArrayDeque<>(chunks), perChunk, whenDone, minY, maxY, new LongOpenHashSet()));
		DeepWorld.LOGGER.info("Deep World: building {} ({} chunks)", name, chunks.size());
	}

	public static boolean busy() {
		return !JOBS.isEmpty();
	}

	public static void tick(ServerLevel overworld) {
		if (overworld.dimension() != Level.OVERWORLD || JOBS.isEmpty()) {
			return;
		}
		ServerLevel shadow = overworld.getServer().getLevel(FillManager.SHADOW_DIMENSION);
		if (shadow == null) {
			return;
		}
		long start = System.nanoTime();
		while (!JOBS.isEmpty() && System.nanoTime() - start < BUDGET_NANOS) {
			Job job = JOBS.peekFirst();
			// Keep the next few chunks loading.
			Iterator<ChunkPos> ahead = job.chunks().iterator();
			for (int i = 0; i < LOAD_AHEAD && ahead.hasNext(); i++) {
				ChunkPos next = ahead.next();
				if (job.requested().add(next.pack())) {
					shadow.getChunkSource().addTicketAndLoadWithRadius(BUILD_TICKET, next, 0);
				}
			}
			ChunkPos chunk = job.chunks().peekFirst();
			if (chunk == null) {
				JOBS.pollFirst();
				FillManager.runUntracked(job.whenDone());
				DeepWorld.LOGGER.info("Deep World: finished building {}", job.name());
				continue;
			}
			if (shadow.getChunkSource().getChunkNow(chunk.x(), chunk.z()) == null) {
				// Still loading; try again next tick.
				return;
			}
			job.chunks().pollFirst();
			FillManager.runUntracked(() -> job.perChunk().accept(chunk));
			FillManager.refill(overworld, chunk.getMinBlockX(), job.minY(), chunk.getMinBlockZ(), chunk.getMaxBlockX(), job.maxY(), chunk.getMaxBlockZ());
		}
	}
}
