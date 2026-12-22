package dev.deepworld.worldgen;

import dev.deepworld.DeepWorld;
import dev.deepworld.world.DeepWorldState;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.Registry;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;

/**
 * Copies the big spaces players head for whole, ahead of time, rather than as they come near: from each hole, its mirror
 * zone, cavern zones (low gravity, stopped time), lattice, shard field, showcase and the Last Village. You see far across
 * these, so copying them as you approach left far walls missing. Runs in the background after the reveal, nearest to a
 * player first, a few chunks at a time and only while the fill has nothing else waiting, so players' own copying comes
 * first. A busy server slows it down, but doesn't stop it.
 * The overworld chunks are loaded for it with a short ticket (the fill only copies into loaded chunks). Sections already
 * copied are skipped, so it's cheap to start again after a restart; once a pass finds nothing left it stops.
 */
public final class PreCopy {
	private static final TicketType TICKET = Registry.register(BuiltInRegistries.TICKET_TYPE, DeepWorld.id("pre_copy"),
		new TicketType(400L, TicketType.FLAG_LOADING));
	/**
	 * Chunks loading for it at once, and the fill backlog it waits for to clear: loading far-off overworld chunks costs the
	 * main thread, and a first run at 4 at a time with no limit doubled tick times during a dig.
	 */
	private static final int IN_FLIGHT = 3;
	private static final int BACKLOG = 3;
	/**
	 * Ticks between chunk loads, by the server's average tick (ms): 2 a second on a quick server, fewer the busier it is.
	 * Stopping outright above a limit left it stalled for minutes on a loaded machine, with the caves ahead unfinished.
	 */
	private static int every(double tickMs) {
		return tickMs < 15.0 ? 10 : tickMs < 30.0 ? 20 : tickMs < 45.0 ? 60 : 200;
	}

	/** How often (ticks) the jobs are put in order again as players move. */
	private static final int SORT_EVERY = 200;

	/** {chunk key, lowest section, highest section}, in the order to copy. */
	private static final Deque<long[]> JOBS = new ArrayDeque<>();
	private static int inFlight;
	private static int holesVersion = -1;
	private static boolean done;
	private static long chunksQueued;
	private static long started;
	private static long lastPlanLog = Long.MIN_VALUE / 2;
	private static long lastProgressLog;

	private PreCopy() {
	}

	/** Registers the ticket type (registries freeze after startup). */
	public static void bootstrap() {
	}

	public static void tick(ServerLevel level) {
		DeepWorldState state = DeepWorldState.get(level);
		if (!state.isRevealed()) {
			return;
		}
		if (HoleRegistry.version() != holesVersion) {
			// New holes: plan again (sections already copied drop out).
			holesVersion = HoleRegistry.version();
			plan(level, state);
		}
		double tickMs = level.getServer().getAverageTickTimeNanos() / 1.0e6;
		if (level.getGameTime() % SORT_EVERY == 0L) {
			nearestFirst(level);
		}
		boolean turn = level.getGameTime() % every(tickMs) == 0L;
		while (turn && !JOBS.isEmpty() && inFlight < IN_FLIGHT && FillManager.backlog() < BACKLOG) {
			long[] job = JOBS.poll();
			if (allFilled(state, job)) {
				continue;
			}
			turn = false;
			ChunkPos chunk = ChunkPos.unpack(job[0]);
			inFlight++;
			chunksQueued++;
			level.getChunkSource().addTicketAndLoadWithRadius(TICKET, chunk, 0).whenCompleteAsync((result, error) -> {
				inFlight--;
				if (error == null && level.getChunkSource().getChunkNow(chunk.x(), chunk.z()) != null) {
					FillManager.requestSections(level, chunk, (int) job[1], (int) job[2]);
				}
			}, level.getServer());
		}
		if (!JOBS.isEmpty() && level.getGameTime() - lastProgressLog >= 1200L) {
			lastProgressLog = level.getGameTime();
			DeepWorld.LOGGER.info("Deep World: copying big spaces ahead: {} chunks to go, {} loaded so far (one every {} ticks at {} ms a tick, {} waiting to fill)",
				JOBS.size(), chunksQueued, every(tickMs), Math.round(tickMs), FillManager.backlog());
		}
		if (JOBS.isEmpty() && inFlight == 0 && !done && level.getGameTime() % 200L == 0L) {
			// A pass is through: plan again for whatever didn't get copied (a chunk unloaded first); stop when none is left.
			if (plan(level, state) == 0) {
				done = true;
				DeepWorld.LOGGER.info("Deep World: big spaces copied ahead ({} chunk loads, {} s)", chunksQueued,
					(System.currentTimeMillis() - started) / 1000L);
			}
		}
	}

	/** Puts the jobs nearest to a player in the deep world first. With nobody down there, they keep their order. */
	private static void nearestFirst(ServerLevel level) {
		List<net.minecraft.world.phys.Vec3> players = new ArrayList<>();
		for (net.minecraft.server.level.ServerPlayer player : level.players()) {
			if (player.getY() < -64.0) {
				players.add(player.position());
			}
		}
		if (players.isEmpty() || JOBS.size() < 2) {
			return;
		}
		record Ranked(long[] job, double distance) {
		}
		List<Ranked> ranked = new ArrayList<>(JOBS.size());
		for (long[] job : JOBS) {
			ChunkPos chunk = ChunkPos.unpack(job[0]);
			double nearest = Double.MAX_VALUE;
			for (net.minecraft.world.phys.Vec3 at : players) {
				double dx = chunk.getMiddleBlockX() - at.x;
				double dz = chunk.getMiddleBlockZ() - at.z;
				double dy = at.y - Math.clamp(at.y, job[1] * 16.0, job[2] * 16.0 + 16.0);
				nearest = Math.min(nearest, dx * dx + dy * dy + dz * dz);
			}
			ranked.add(new Ranked(job, nearest));
		}
		ranked.sort(Comparator.comparingDouble(Ranked::distance));
		JOBS.clear();
		for (Ranked next : ranked) {
			JOBS.add(next.job());
		}
	}

	/** Lists every section still to copy; returns how many chunks have some. */
	private static int plan(ServerLevel level, DeepWorldState state) {
		// One job per chunk per space (a chunk under two spaces at different depths doesn't copy all between them).
		List<long[]> jobs = new ArrayList<>();
		List<int[]> boxes = new ArrayList<>();
		for (ChunkPos hole : HoleRegistry.all()) {
			spaces(hole, boxes);
		}
		// Shallowest first: that's the order players reach them in.
		boxes.sort(Comparator.comparingInt(box -> -box[4]));
		for (int[] box : boxes) {
			for (int cx = box[0] >> 4; cx <= box[2] >> 4; cx++) {
				for (int cz = box[1] >> 4; cz <= box[3] >> 4; cz++) {
					long key = ChunkPos.pack(cx, cz);
					int low = SectionPos.blockToSectionCoord(box[5]);
					int high = Math.min(-5, SectionPos.blockToSectionCoord(box[4]));
					if (low > high) {
						continue;
					}
					jobs.add(new long[]{key, low, high});
				}
			}
		}
		// The showcase, per chunk between its floor and roof (its box is mostly rock), nearest its entrance first (the
		// side facing the hole, where the tunnel comes in), so what you see first is copied first.
		for (ChunkPos hole : HoleRegistry.all()) {
			List<long[]> own = SHOWCASE_JOBS.computeIfAbsent(hole.pack(), key -> showcaseJobs(hole));
			jobs.addAll(own);
		}
		// Holes next to each other have overlapping spaces: each chunk's ranges once (overlapping ones merged).
		java.util.Map<Long, List<long[]>> seen = new java.util.HashMap<>();
		List<long[]> unique = new ArrayList<>();
		for (long[] job : jobs) {
			List<long[]> ranges = seen.computeIfAbsent(job[0], k -> new ArrayList<>());
			boolean merged = false;
			for (long[] other : ranges) {
				if (job[1] <= other[2] + 1 && job[2] >= other[1] - 1) {
					other[1] = Math.min(other[1], job[1]);
					other[2] = Math.max(other[2], job[2]);
					merged = true;
					break;
				}
			}
			if (!merged) {
				long[] copy = job.clone();
				ranges.add(copy);
				unique.add(copy);
			}
		}
		jobs = unique;
		JOBS.clear();
		int count = 0;
		for (long[] job : jobs) {
			if (!allFilled(state, job)) {
				JOBS.add(job);
				count++;
			}
		}
		if (count > 0) {
			if (started == 0L) {
				started = System.currentTimeMillis();
			}
			done = false;
			if (level.getGameTime() - lastPlanLog > 6000L) {
				lastPlanLog = level.getGameTime();
				DeepWorld.LOGGER.info("Deep World: copying big spaces ahead: {} chunks planned, for {} holes", count, HoleRegistry.all().size());
			}
		}
		return count;
	}

	/** The showcase, per chunk between its floor and roof (its box is mostly rock), nearest its entrance first. */
	private static List<long[]> showcaseJobs(ChunkPos hole) {
		Showcase showcase = Showcase.of(hole);
		double hx = hole.getMiddleBlockX() - showcase.centreX();
		double hz = hole.getMiddleBlockZ() - showcase.centreZ();
		double hl = Math.max(1.0, Math.sqrt(hx * hx + hz * hz));
		double ex = showcase.centreX() + hx / hl * Showcase.RADIUS;
		double ez = showcase.centreZ() + hz / hl * Showcase.RADIUS;
		List<long[]> own = new ArrayList<>();
		double reach = Showcase.RADIUS * 1.3 + 60;
		int minCx = (int) Math.floor((showcase.centreX() - reach) / 16.0);
		int maxCx = (int) Math.floor((showcase.centreX() + reach) / 16.0);
		int minCz = (int) Math.floor((showcase.centreZ() - reach) / 16.0);
		int maxCz = (int) Math.floor((showcase.centreZ() + reach) / 16.0);
		for (int cx = minCx; cx <= maxCx; cx++) {
			for (int cz = minCz; cz <= maxCz; cz++) {
				int low = Integer.MAX_VALUE;
				int high = Integer.MIN_VALUE;
				for (int[] at : new int[][]{{0, 0}, {15, 0}, {0, 15}, {15, 15}, {8, 8}}) {
					int[] span = showcase.openSpan(cx * 16 + at[0], cz * 16 + at[1]);
					if (span != null) {
						high = Math.max(high, span[0]);
						low = Math.min(low, span[1]);
					}
				}
				if (low > high) {
					continue;
				}
				own.add(new long[]{ChunkPos.pack(cx, cz), SectionPos.blockToSectionCoord(low) - 1,
					Math.min(-5, SectionPos.blockToSectionCoord(high) + 1)});
			}
		}
		own.sort(Comparator.comparingDouble(job -> {
			ChunkPos c = ChunkPos.unpack(job[0]);
			double dx = c.getMiddleBlockX() - ex;
			double dz = c.getMiddleBlockZ() - ez;
			return dx * dx + dz * dz;
		}));
		return own;
	}

	/** Adds each big space of a hole as {minX, minZ, maxX, maxZ, maxY, minY}. */
	private static void spaces(ChunkPos hole, List<int[]> boxes) {
		MirrorZones.Zone mirror = MirrorZones.forHole(hole);
		boxes.add(new int[]{mirror.minX() - 8, mirror.minZ() - 8, mirror.maxX() + 8, mirror.maxZ() + 8,
			mirror.cy() + mirror.height() + 8, mirror.cy() - mirror.height() - 8});
		for (CavernZones zones : CavernZones.all()) {
			CavernZones.Zone zone = zones.forHole(hole);
			if (zone != null) {
				boxes.add(new int[]{zone.cx() - zone.rx() - 10, zone.cz() - zone.rz() - 10, zone.cx() + zone.rx() + 10, zone.cz() + zone.rz() + 10,
					zone.maxY() + 6, zone.minY() - 6});
			}
		}
		LatticeZones.Zone lattice = LatticeZones.forHole(hole);
		if (lattice != null) {
			int rx = (int) Math.ceil(lattice.rx() * LatticeZones.SHELL) + 10;
			int rz = (int) Math.ceil(lattice.rz() * LatticeZones.SHELL) + 10;
			boxes.add(new int[]{lattice.cx() - rx, lattice.cz() - rz, lattice.cx() + rx, lattice.cz() + rz, lattice.maxY() + 6, lattice.minY() - 6});
		}
		ShardZones.Zone shard = ShardZones.forHole(hole);
		if (shard != null) {
			int pad = ShardGuardDensityFunction.MARGIN;
			boxes.add(new int[]{shard.cx() - shard.rx() - pad, shard.cz() - shard.rz() - pad, shard.cx() + shard.rx() + pad,
				shard.cz() + shard.rz() + pad, shard.maxY() + pad, shard.minY() - pad});
		}
		int[] tunnel = Showcase.of(hole).tunnelBox();
		boxes.add(new int[]{tunnel[0], tunnel[1], tunnel[2], tunnel[3], -1700, -1880});
		CavernField.Cavern village = LastVillage.cavern(hole);
		boxes.add(new int[]{village.minX(), village.minZ(), village.maxX(), village.maxZ(), village.maxY() + 8, village.minY() - 4});
	}

	private static boolean allFilled(DeepWorldState state, long[] job) {
		ChunkPos chunk = ChunkPos.unpack(job[0]);
		for (long y = job[1]; y <= job[2]; y++) {
			if (!state.isFilled(DeepWorldState.sectionKey(chunk.x(), (int) y, chunk.z()))) {
				return false;
			}
		}
		return true;
	}

	/** Each hole's showcase jobs ({chunk, lowest section, highest section}); working them out samples the shape a lot. */
	private static final java.util.Map<Long, List<long[]>> SHOWCASE_JOBS = new java.util.concurrent.ConcurrentHashMap<>();

	/** {chunks, chunks generated in the shadow, sections, sections copied} for a hole's showcase (between floor and roof). */
	public static long[] showcaseProgress(DeepWorldState state, ChunkPos hole) {
		List<long[]> jobs = SHOWCASE_JOBS.computeIfAbsent(hole.pack(), key -> showcaseJobs(hole));
		long generated = 0;
		long sections = 0;
		long copied = 0;
		for (long[] job : jobs) {
			ChunkPos chunk = ChunkPos.unpack(job[0]);
			if (state.isPregenerated(job[0])) {
				generated++;
			}
			for (long y = job[1]; y <= job[2]; y++) {
				sections++;
				if (state.isFilled(DeepWorldState.sectionKey(chunk.x(), (int) y, chunk.z()))) {
					copied++;
				}
			}
		}
		return new long[]{jobs.size(), generated, sections, copied};
	}

	/** For {@code /deepworld} status: chunks still planned. */
	public static int remaining() {
		return JOBS.size() + inFlight;
	}
}
