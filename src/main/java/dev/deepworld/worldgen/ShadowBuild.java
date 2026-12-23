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
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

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

	private record Job(String name, Deque<ChunkPos> chunks, Predicate<ChunkPos> perChunk, Runnable whenDone, int minY, int maxY,
		LongOpenHashSet requested, LongOpenHashSet needed) {
		/** The chunks one step reads: its own, and those of the job's right round it if it looks at them. */
		private List<ChunkPos> reads(ChunkPos chunk) {
			if (this.needed.isEmpty()) {
				return List.of(chunk);
			}
			List<ChunkPos> all = new ArrayList<>();
			for (int dx = -1; dx <= 1; dx++) {
				for (int dz = -1; dz <= 1; dz++) {
					ChunkPos at = new ChunkPos(chunk.x() + dx, chunk.z() + dz);
					if (this.needed.contains(at.pack())) {
						all.add(at);
					}
				}
			}
			return all;
		}
	}

	private static final Deque<Job> JOBS = new ArrayDeque<>();

	private ShadowBuild() {
	}

	/** Forces class init during mod init, so the ticket type registers before registries freeze. */
	public static void bootstrap() {
	}

	/** Builds {@code perChunk} for each chunk in turn, then runs {@code whenDone}. Y range is for re-copying. */
	public static void start(String name, List<ChunkPos> chunks, int minY, int maxY, Consumer<ChunkPos> perChunk, Runnable whenDone) {
		JOBS.add(new Job(name, new ArrayDeque<>(chunks), chunk -> {
			perChunk.accept(chunk);
			return true;
		}, whenDone, minY, maxY, new LongOpenHashSet(), new LongOpenHashSet()));
		DeepWorld.LOGGER.info("Deep World: building {} ({} chunks)", name, chunks.size());
	}

	/** The same for steps that look into the chunks right round theirs (those of {@code chunks} only), and say whether they changed anything. */
	public static void startLooking(String name, List<ChunkPos> chunks, int minY, int maxY, Predicate<ChunkPos> perChunk, Runnable whenDone) {
		LongOpenHashSet needed = new LongOpenHashSet();
		chunks.forEach(chunk -> needed.add(chunk.pack()));
		JOBS.add(new Job(name, new ArrayDeque<>(chunks), perChunk, whenDone, minY, maxY, new LongOpenHashSet(), needed));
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
				for (ChunkPos next : job.reads(ahead.next())) {
					if (job.requested().add(next.pack())) {
						shadow.getChunkSource().addTicketAndLoadWithRadius(BUILD_TICKET, next, 0);
					}
				}
			}
			ChunkPos chunk = job.chunks().peekFirst();
			if (chunk == null) {
				JOBS.pollFirst();
				FillManager.runUntracked(job.whenDone());
				DeepWorld.LOGGER.info("Deep World: finished building {}", job.name());
				continue;
			}
			for (ChunkPos read : job.reads(chunk)) {
				if (shadow.getChunkSource().getChunkNow(read.x(), read.z()) == null) {
					// Still loading (or let go of again since: ask once more); try again next tick.
					job.requested().remove(read.pack());
					return;
				}
			}
			job.chunks().pollFirst();
			boolean[] changed = {false};
			FillManager.runUntracked(() -> changed[0] = job.perChunk().test(chunk));
			if (!changed[0]) {
				continue;
			}
			FillManager.refill(overworld, chunk.getMinBlockX(), job.minY(), chunk.getMinBlockZ(), chunk.getMaxBlockX(), job.maxY(), chunk.getMaxBlockZ());
		}
	}
}
