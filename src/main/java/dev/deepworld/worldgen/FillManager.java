package dev.deepworld.worldgen;

import dev.deepworld.DeepWorld;
import dev.deepworld.world.DeepWorldState;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import eu.pb4.polymer.virtualentity.api.BlockWithElementHolder;
import eu.pb4.polymer.virtualentity.api.attachment.BlockBoundAttachment;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityProcessor;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntitySpawnRequest;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.ticks.LevelChunkTicks;
import net.minecraft.world.ticks.ScheduledTick;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.function.Consumer;

/** Copies deep sections from the same-seed shadow dimension into the overworld. */
public final class FillManager {
	public static final ResourceKey<Level> SHADOW_DIMENSION = ResourceKey.create(
		Registries.DIMENSION, DeepWorld.id("shadow")
	);
	/** Same seed and generator as the overworld; only reset chunks are ever generated in it. */
	public static final ResourceKey<Level> PRISTINE_DIMENSION = ResourceKey.create(
		Registries.DIMENSION, DeepWorld.id("pristine")
	);

	private static final int FILL_RADIUS_CHUNKS = 3;
	private static final int MAX_CHUNK_LOADS = 24;
	// Main-thread time allowed for copying per tick. Shadow generation itself runs on worldgen threads.
	private static final long COPY_BUDGET_NANOS = 5_000_000L;
	// Keeps a shadow chunk loaded (and the shadow dimension ticking) long enough to copy from it.
	// 15 s: long enough that a chunk isn't unloaded and reloaded between nearby requests (that
	// churn cost more than it saved), short enough that big full-height shadow chunks don't pile
	// up in memory.
	private static final TicketType SHADOW_TICKET = Registry.register(
		BuiltInRegistries.TICKET_TYPE,
		DeepWorld.id("shadow_fill"),
		new TicketType(300L, TicketType.FLAG_LOADING | TicketType.FLAG_KEEP_DIMENSION_ACTIVE)
	);
	private static final List<int[]> OFFSETS_BY_DISTANCE = buildOffsets(FILL_RADIUS_CHUNKS);
	/** After the reveal, chunks out to this radius are filled too, once their shadow chunk exists. */
	private static final int WIDE_RADIUS_CHUNKS = 5;
	private static final List<int[]> WIDE_OFFSETS_BY_DISTANCE = buildOffsets(WIDE_RADIUS_CHUNKS);

	private static final java.util.Deque<ChunkCopy> COPY_QUEUE = new ArrayDeque<>();
	private static final Map<Long, LongOpenHashSet> REQUESTED_SECTIONS = new HashMap<>();
	private static final LongOpenHashSet PENDING_CHUNKS = new LongOpenHashSet();
	/** Chunks with requested sections that couldn't start loading yet (load limit reached). */
	private static final java.util.LinkedHashSet<Long> WAITING_CHUNKS = new java.util.LinkedHashSet<>();
	/**
	 * After the reveal, copying a section also requests every neighbour you could see into
	 * through it (air, fluid, glass on the shared face), so caves visible from where you stand
	 * are filled before you get close. Capped around the nearest player.
	 */
	private static final int SPREAD_RADIUS_CHUNKS = 6;
	private static final int SPREAD_SECTIONS_BELOW = 4;
	private static final int SPREAD_SECTIONS_ABOVE = 3;
	private static final int SHOWCASE_SPREAD_RADIUS_CHUNKS = 10;
	private static final int SHOWCASE_SPREAD_SECTIONS_BELOW = 10;
	private static final int SHOWCASE_SPREAD_SECTIONS_ABOVE = 8;
	/**
	 * Players in a showcase or another huge open space you can see far across (the lattice, a shard field), rechecked
	 * once a second (the showcase check samples noise).
	 */
	private static final java.util.Map<java.util.UUID, Boolean> IN_SHOWCASE = new java.util.HashMap<>();
	private static long inShowcaseTick = Long.MIN_VALUE;

	private static boolean inShowcase(ServerPlayer player) {
		long now = player.level().getGameTime();
		if (now - inShowcaseTick >= 20L) {
			IN_SHOWCASE.clear();
			inShowcaseTick = now;
		}
		return IN_SHOWCASE.computeIfAbsent(player.getUUID(),
			id -> Showcase.inside(player.getBlockX(), player.getBlockY(), player.getBlockZ())
				|| nearBigSpace(player.level(), player.getBlockX(), player.getBlockY(), player.getBlockZ()));
	}

	/** How far out from a big open space the wide copy reach starts, so it's copied before you walk in. */
	private static final int BIG_SPACE_APPROACH = 64;

	/**
	 * Whether a point is in or within {@link #BIG_SPACE_APPROACH} blocks of a big open space you can see far across:
	 * a lattice, a shard field, a cavern zone (low gravity, stopped time) or the Last Village. Approaching one
	 * (down its passage from the hole) already copies with the wide reach, so its far side is there when you arrive.
	 */
	private static boolean nearBigSpace(net.minecraft.world.level.Level level, int x, int y, int z) {
		int r = BIG_SPACE_APPROACH;
		for (LatticeZones.Zone zone : LatticeZones.near(x - r, y - r, z - r, x + r, y + r, z + r)) {
			if (zone.distance(x, y, z) < 1.0 + (double) r / Math.max(40, zone.rx())) {
				return true;
			}
		}
		for (ShardZones.Zone zone : ShardZones.near(x - r, y - r, z - r, x + r, y + r, z + r)) {
			if (zone.distance(x, y, z) < 1.0 + (double) r / Math.max(40, zone.rx())) {
				return true;
			}
		}
		for (CavernZones zones : CavernZones.all()) {
			for (CavernZones.Zone zone : zones.near(x - r, y - r, z - r, x + r, y + r, z + r)) {
				if (zone.distance(x, y, z) < 1.0 + (double) r / Math.max(40, zone.rx())) {
					return true;
				}
			}
		}
		if (level instanceof ServerLevel server) {
			DeepWorldState state = DeepWorldState.get(server);
			if (state.isLastVillagePlaced()) {
				BlockPos village = BlockPos.of(state.lastVillagePos());
				long dx = x - village.getX();
				long dz = z - village.getZ();
				return dx * dx + dz * dz < (long) (LastVillage.REACH + r) * (LastVillage.REACH + r)
					&& y > village.getY() - 30 && y < village.getY() + 60;
			}
		}
		return false;
	}
	private static final LongOpenHashSet PENDING_ENTITY_REQUESTS = new LongOpenHashSet();
	private static boolean copying;

	private static boolean statsEnabled;
	private static long statSections;
	private static long statChunks;
	private static long statNanos;
	private static long statLoads;
	private static long statFileReads;
	private static long statFileFallbacks;
	private static long statResends;
	private static long statHiddenSections;
	private static long statStaleFlushed;

	private FillManager() {
	}

	/** Forces class init during mod init, so the ticket type registers before registries freeze. */
	public static void bootstrap() {
	}

	private static List<int[]> buildOffsets(int radius) {
		List<int[]> offsets = new ArrayList<>();
		for (int dx = -radius; dx <= radius; dx++) {
			for (int dz = -radius; dz <= radius; dz++) {
				offsets.add(new int[]{dx, dz});
			}
		}
		offsets.sort(java.util.Comparator.comparingInt(o -> o[0] * o[0] + o[1] * o[1]));
		return List.copyOf(offsets);
	}

	public static boolean toggleStats() {
		statsEnabled = !statsEnabled;
		return statsEnabled;
	}

	private static void logStats() {
		if (statChunks > 0 || statLoads > 0) {
			DeepWorld.LOGGER.info(
				"Fill: {} sections in {} chunks, {} ms main-thread, {} shadow loads started ({} read from disk, {} fell back), {} queued, {} loading; "
					+ "{} chunk resends, {} sections copied unseen, {} chunks resent once seen, {} chunks waiting",
				statSections, statChunks, String.format("%.1f", statNanos / 1e6), statLoads, statFileReads, statFileFallbacks,
				COPY_QUEUE.size(), PENDING_CHUNKS.size(), statResends, statHiddenSections, statStaleFlushed, STALE_SECTIONS.size()
			);
		}
		statSections = statChunks = statNanos = statLoads = statFileReads = statFileFallbacks = 0;
		statResends = statHiddenSections = statStaleFlushed = 0;
	}

	/** Runs world edits that shouldn't count as player changes (generated structures placed later). */
	public static void runUntracked(Runnable edits) {
		boolean before = copying;
		copying = true;
		try {
			edits.run();
		} finally {
			copying = before;
		}
	}

	/** setBlock that doesn't count as a player change (reveal conversion, band restore). */
	public static boolean setBlockUntracked(ServerLevel level, net.minecraft.core.BlockPos pos, BlockState state, int flags) {
		boolean before = copying;
		copying = true;
		try {
			return level.setBlock(pos, state, flags);
		} finally {
			copying = before;
		}
	}

	/**
	 * Puts a chunk's bedrock band back as generated, from the pristine dimension, leaving
	 * blocks a player changed alone. Used by the un-reveal test command.
	 */
	public static boolean restoreBand(ServerLevel level, ChunkPos chunkPos) {
		if (level.getServer().getLevel(PRISTINE_DIMENSION) == null
			|| level.getChunkSource().getChunkNow(chunkPos.x(), chunkPos.z()) == null) {
			return false;
		}
		withSourceChunk(level, PRISTINE_DIMENSION, chunkPos, pristineChunk -> {
			LevelChunk live = level.getChunkSource().getChunkNow(chunkPos.x(), chunkPos.z());
			if (live == null) {
				return;
			}
			DeepWorldState state = DeepWorldState.get(level);
			BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
			for (int x = 0; x < 16; x++) {
				for (int z = 0; z < 16; z++) {
					for (int y = -64; y <= -60; y++) {
						pos.set(chunkPos.getMinBlockX() + x, y, chunkPos.getMinBlockZ() + z);
						if (state.isChanged(pos)) {
							continue;
						}
						BlockState wanted = pristineChunk.getBlockState(pos);
						if (live.getBlockState(pos) != wanted) {
							setBlockUntracked(level, pos, wanted, 2);
						}
					}
				}
			}
			live.markUnsaved();
			resendChunk(level, live);
		});
		return true;
	}

	public static boolean isCopying() {
		return copying;
	}

	public static void withShadowChunkForAnchor(ServerLevel level, ChunkPos chunkPos, Consumer<LevelChunk> callback) {
		withShadowChunk(level, chunkPos, callback);
	}

	public static boolean isSectionFilled(ServerLevel level, int sectionX, int sectionY, int sectionZ) {
		return DeepWorldState.get(level).isFilled(DeepWorldState.sectionKey(sectionX, sectionY, sectionZ));
	}

	public static void tick(ServerLevel level) {
		if (level.dimension() != Level.OVERWORLD) {
			return;
		}

		if (level.getGameTime() % 10L == 0L) {
			enqueueNearPlayers(level);
		}
		if (level.getGameTime() % 20L == 0L) {
			releasePendingEntities(level);
		}
		startWaitingLoads(level);
		processCopyQueue(level);
		flushStale(level);
		flushResends(level);
		if (statsEnabled && level.getGameTime() % 100L == 0L) {
			logStats();
		}
	}

	private static void enqueueNearPlayers(ServerLevel level) {
		DeepWorldState state = DeepWorldState.get(level);
		boolean revealed = state.isRevealed();

		for (ServerPlayer player : level.players()) {
			ChunkPos center = player.chunkPosition();
			int playerSection = SectionPos.blockToSectionCoord(player.getBlockY());
			int fallDepth = player.getDeltaMovement().y < -0.5 ? 10 : 0;

			if (revealed) {
				// Near: always. Farther out: only chunks whose shadow chunk is already
				// generated (PregenManager), so this never waits on generation.
				// Copy well ahead downward (8 sections, ~130 blocks): one shadow load then covers a
				// long stretch of digging, instead of reloading every chunk around the hole each
				// time the player drops a section.
				int minSection = Math.min(playerSection - 8 - fallDepth, -5);
				int maxSection = Math.min(playerSection + 2, -5);
				if (playerSection >= -4) {
					minSection = -8;
					maxSection = -5;
				}
				for (int[] offset : WIDE_OFFSETS_BY_DISTANCE) {
					ChunkPos chunkPos = new ChunkPos(center.x() + offset[0], center.z() + offset[1]);
					boolean near = Math.max(Math.abs(offset[0]), Math.abs(offset[1])) <= FILL_RADIUS_CHUNKS;
					if (!near && (!state.isPregenerated(chunkPos.pack())
						|| level.getChunkSource().getChunkNow(chunkPos.x(), chunkPos.z()) == null)) {
						continue;
					}
					for (int sectionY = maxSection; sectionY >= minSection; sectionY--) {
						requestSection(level, chunkPos, sectionY);
					}
				}
				requestNearbyCaverns(level, player);
				continue;
			}
			for (int[] offset : OFFSETS_BY_DISTANCE) {
				ChunkPos chunkPos = new ChunkPos(center.x() + offset[0], center.z() + offset[1]);
				// Pre-fill the top of the deep world under an active dig so the reveal has
				// content immediately below the band.
				if (chunkProgress(level, state, chunkPos) >= 0.5) {
					for (int sectionY = -5; sectionY >= -8; sectionY--) {
						requestSection(level, chunkPos, sectionY);
					}
				}
			}
		}
	}

	/** How close (blocks) a player has to be to a cavern's bounds for all of it to be copied. */
	private static final int CAVERN_FILL_REACH_XZ = 96;
	private static final int CAVERN_FILL_REACH_Y = 64;

	/**
	 * Caverns are big enough that their far walls and ceiling are visible from well outside
	 * the normal fill range, so a cavern near a player is copied whole (every section its
	 * bounds touch, in loaded chunks).
	 */
	private static void requestNearbyCaverns(ServerLevel level, ServerPlayer player) {
		CavernField field = CavernField.current();
		if (field == null || player.getBlockY() > -40) {
			return;
		}
		int x = player.getBlockX();
		int y = player.getBlockY();
		int z = player.getBlockZ();
		for (CavernField.Cavern cavern : field.cavernsIn(
			x - CAVERN_FILL_REACH_XZ, y - CAVERN_FILL_REACH_Y, z - CAVERN_FILL_REACH_XZ,
			x + CAVERN_FILL_REACH_XZ, y + CAVERN_FILL_REACH_Y, z + CAVERN_FILL_REACH_XZ,
			// A village on a Last Village's site too: one from before the hole is still there.
			false
		)) {
			int maxSectionY = Math.min(SectionPos.blockToSectionCoord(cavern.maxY()), -5);
			int minSectionY = SectionPos.blockToSectionCoord(cavern.minY());
			for (int cx = SectionPos.blockToSectionCoord(cavern.minX()); cx <= SectionPos.blockToSectionCoord(cavern.maxX()); cx++) {
				for (int cz = SectionPos.blockToSectionCoord(cavern.minZ()); cz <= SectionPos.blockToSectionCoord(cavern.maxZ()); cz++) {
					if (level.getChunkSource().getChunkNow(cx, cz) == null) {
						continue;
					}
					ChunkPos chunkPos = new ChunkPos(cx, cz);
					// Top down: the ceiling is what you see first from the floor.
					for (int sectionY = maxSectionY; sectionY >= minSectionY; sectionY--) {
						requestSection(level, chunkPos, sectionY);
					}
				}
			}
		}
	}

	public static double chunkProgress(ServerLevel level, DeepWorldState state, ChunkPos chunkPos) {
		return progressReport(level, state, chunkPos).fraction();
	}

	/**
	 * Trigger A: a column counts as cleared when every block from the band top (-59) to the
	 * surface is air, fluid, or a position changed since generation, and at least one
	 * position in it was changed.
	 */
	public static ProgressReport progressReport(ServerLevel level, DeepWorldState state, ChunkPos chunkPos) {
		// Fewer tracked changes than the threshold column count can never pass; skip the scan.
		if (state.changedCountInChunk(chunkPos) < 179) {
			return new ProgressReport(0, 0, 256, null, null);
		}
		int cleared = 0;
		int blocked = 0;
		int untouched = 0;
		BlockPos lowestBlocker = null;
		BlockState lowestBlockerState = null;
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		int maxY = level.getMaxY();

		for (int x = 0; x < 16; x++) {
			for (int z = 0; z < 16; z++) {
				int worldX = chunkPos.getMinBlockX() + x;
				int worldZ = chunkPos.getMinBlockZ() + z;
				// First free Y above the topmost block in this column.
				int top = Math.min(level.getHeight(Heightmap.Types.WORLD_SURFACE, worldX, worldZ), maxY);
				boolean hasChange = false;
				boolean clear = true;
				for (int y = -59; y <= Math.max(top, -59); y++) {
					pos.set(worldX, y, worldZ);
					BlockState current = level.getBlockState(pos);
					boolean changed = state.isChanged(pos);
					hasChange |= changed;
					if (!current.isAir() && current.getFluidState().isEmpty() && !changed) {
						clear = false;
						if (lowestBlocker == null || y < lowestBlocker.getY()) {
							lowestBlocker = pos.immutable();
							lowestBlockerState = current;
						}
						break;
					}
				}
				if (!clear) {
					blocked++;
				} else if (hasChange) {
					cleared++;
				} else {
					untouched++;
				}
			}
		}
		return new ProgressReport(cleared, blocked, untouched, lowestBlocker, lowestBlockerState);
	}

	public record ProgressReport(int cleared, int blocked, int untouched, BlockPos lowestBlocker, BlockState lowestBlockerState) {
		public double fraction() {
			return this.cleared / 256.0;
		}
	}

	/**
	 * Call after editing the shadow (structures placed later): copies the box again where the
	 * overworld was already copied, and makes copies read from the shadow before the edit (still
	 * on their way) read it again. Blocks players changed are kept, as in any copy. Loaded
	 * chunks are re-copied now; others when a player comes near again.
	 */
	public static int refill(ServerLevel level, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
		DeepWorldState state = DeepWorldState.get(level);
		int count = 0;
		long edit = ++editCount;
		for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
			for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
				ChunkPos chunk = new ChunkPos(cx, cz);
				// Copies already read from the shadow here (in flight, not yet marked copied) are
				// from before this edit: they're read again when their turn comes.
				SHADOW_EDITS.put(chunk.pack(), edit);
				// Its file on disk may not have the edit yet (saved later): never read it from there.
				EDITED_SHADOW_CHUNKS.add(chunk.pack());
				for (int sy = Math.max(minY >> 4, level.getMinSectionY()); sy <= Math.min(maxY >> 4, -5); sy++) {
					if (state.unmarkFilled(DeepWorldState.sectionKey(cx, sy, cz))) {
						count++;
						if (level.getChunkSource().getChunkNow(cx, cz) != null) {
							requestSection(level, chunk, sy);
						}
					}
				}
			}
		}
		DeepWorld.LOGGER.info("Deep World: re-copy of {} {} {} to {} {} {}: {} copied sections queued again (edit {})",
			minX, minY, minZ, maxX, maxY, maxZ, count, edit);
		return count;
	}

	/** Chunks waiting for or in the middle of a shadow load for copying. */
	public static int backlog() {
		return PENDING_CHUNKS.size() + WAITING_CHUNKS.size();
	}

	/** Queues sections fromSection..toSection (inclusive) of one chunk for copying. */
	public static void requestSections(ServerLevel level, ChunkPos chunkPos, int fromSection, int toSection) {
		for (int sectionY = toSection; sectionY >= fromSection; sectionY--) {
			requestSection(level, chunkPos, sectionY);
		}
	}

	private static void requestSection(ServerLevel level, ChunkPos chunkPos, int sectionY) {
		if (sectionY > -5) {
			return;
		}
		if (DeepWorldState.get(level).isFilled(DeepWorldState.sectionKey(chunkPos.x(), sectionY, chunkPos.z()))) {
			return;
		}

		long chunkKey = chunkPos.pack();
		REQUESTED_SECTIONS.computeIfAbsent(chunkKey, key -> new LongOpenHashSet()).add(sectionY);
		if (PENDING_CHUNKS.contains(chunkKey)) {
			return;
		}
		if (PENDING_CHUNKS.size() >= MAX_CHUNK_LOADS) {
			WAITING_CHUNKS.add(chunkKey);
			return;
		}
		startLoad(level, chunkPos);
	}

	private static void startWaitingLoads(ServerLevel level) {
		var iterator = WAITING_CHUNKS.iterator();
		while (PENDING_CHUNKS.size() < MAX_CHUNK_LOADS && iterator.hasNext()) {
			long chunkKey = iterator.next();
			iterator.remove();
			if (REQUESTED_SECTIONS.containsKey(chunkKey) && !PENDING_CHUNKS.contains(chunkKey)) {
				startLoad(level, ChunkPos.unpack(chunkKey));
			}
		}
	}

	private static void startLoad(ServerLevel level, ChunkPos chunkPos) {
		long chunkKey = chunkPos.pack();
		WAITING_CHUNKS.remove(chunkKey);
		if (PENDING_CHUNKS.add(chunkKey)) {
			statLoads++;
			long edit = editCount;
			fetchShadowSource(level, chunkPos, source -> withReflections(level, chunkPos, source, mirrored -> {
				PENDING_CHUNKS.remove(chunkKey);
				LongOpenHashSet requested = REQUESTED_SECTIONS.remove(chunkKey);
				if (requested != null && !requested.isEmpty()) {
					COPY_QUEUE.add(new ChunkCopy(chunkPos, mirrored, requested, edit));
				}
			}));
		}
	}

	private static void processCopyQueue(ServerLevel level) {
		DeepWorldState state = DeepWorldState.get(level);
		long start = System.nanoTime();

		while (!COPY_QUEUE.isEmpty() && System.nanoTime() - start < COPY_BUDGET_NANOS) {
			ChunkCopy task = COPY_QUEUE.poll();
			LevelChunk target = level.getChunkSource().getChunkNow(task.chunkPos.x(), task.chunkPos.z());
			if (target == null) {
				// Overworld chunk unloaded meanwhile; the next request will retry it.
				continue;
			}
			if (SHADOW_EDITS.get(task.chunkPos.pack()) > task.edit) {
				// The shadow was edited after this was read: read it again.
				for (long sectionY : task.sections) {
					requestSection(level, task.chunkPos, (int) sectionY);
				}
				continue;
			}

			int copiedSections = 0;
			boolean anyVisible = false;
			int minCopied = Integer.MAX_VALUE;
			int maxCopied = Integer.MIN_VALUE;
			// The time limit is checked per section, not per task: one task can hold a whole
			// column of sections, and copying it in one tick froze the server for seconds.
			LongOpenHashSet remaining = new LongOpenHashSet();
			copying = true;
			try {
				for (long sectionY : task.sections) {
					if (copiedSections > 0 && System.nanoTime() - start >= COPY_BUDGET_NANOS) {
						remaining.add(sectionY);
						continue;
					}
					long sectionKey = DeepWorldState.sectionKey(task.chunkPos.x(), (int) sectionY, task.chunkPos.z());
					if (state.isFilled(sectionKey)) {
						continue;
					}
					copySection(level, target, task.shadow, (int) sectionY, state);
					if (state.isRevealed()) {
						spreadFrom(level, task.chunkPos, task.shadow, (int) sectionY);
						if (seenFromPlayers(level, task.chunkPos, (int) sectionY, task.shadow)) {
							anyVisible = true;
						} else {
							STALE_SECTIONS.computeIfAbsent(task.chunkPos.pack(), key -> new LongOpenHashSet()).add(sectionY);
							statHiddenSections++;
						}
					}
					// Entities wait for the reveal; and if the shadow chunk's haven't all loaded yet, for a second look.
					state.markFilled(sectionKey, !state.isRevealed() || !task.shadow.entitiesReady());
					if (state.isRevealed()) {
						copyEntities(level, task.shadow, task.chunkPos, (int) sectionY);
					}
					copiedSections++;
					minCopied = Math.min(minCopied, (int) sectionY);
					maxCopied = Math.max(maxCopied, (int) sectionY);
				}
			} finally {
				copying = false;
			}
			if (!remaining.isEmpty()) {
				// Out of time: the rest of this chunk goes first next tick.
				COPY_QUEUE.addFirst(new ChunkCopy(task.chunkPos, task.shadow, remaining, task.edit));
			}

			if (copiedSections > 0) {
				if (EDITED_SHADOW_CHUNKS.contains(task.chunkPos.pack())) {
					// Diagnostics for structures missing from the overworld copy (once per batch, not per section).
					DeepWorld.LOGGER.info("Deep World: copied {} sections ({} to {}) of edited shadow chunk {}, from {} (read at edit {}, latest {})",
						copiedSections, minCopied, maxCopied, task.chunkPos, task.shadow.getClass().getSimpleName(), task.edit,
						SHADOW_EDITS.get(task.chunkPos.pack()));
				}
				// Once per chunk, not once per section.
				Heightmap.primeHeightmaps(target, EnumSet.allOf(Heightmap.Types.class));
				copyStructures(target, task.shadow);
				target.markUnsaved();
				if (anyVisible) {
					// A whole chunk goes out, so whatever was waiting in it goes with it.
					STALE_SECTIONS.remove(task.chunkPos.pack());
					scheduleResend(level, target.getPos());
				}
				statSections += copiedSections;
				statChunks++;
			}
		}
		statNanos += System.nanoTime() - start;
	}

	/**
	 * Copied sections a player couldn't see change, per chunk: not worth resending a whole chunk
	 * for. Before a section is copied the client has placeholder deepslate there, which looks
	 * the same from outside as copied rock with nothing open on its faces. They go out with the
	 * chunk's next resend, or once a player comes near enough to see them ({@link #flushStale}).
	 */
	private static final it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<LongOpenHashSet> STALE_SECTIONS =
		new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>();
	/** Within this many chunks and sections of a player, every copied section counts as seen (walls you dig into). */
	private static final int SEEN_NEAR_CHUNKS = 2;
	private static final int SEEN_NEAR_SECTIONS = 2;

	/**
	 * Whether copying this section changes what a player sees: it's right next to a player, or
	 * it's open on a face (so it opens onto space you can look into) and inside the see-through
	 * spread round a player, which reaches much further in a showcase. Height alone isn't the
	 * test because in big caverns you can see far up and down.
	 */
	private static boolean seenFromPlayers(ServerLevel level, ChunkPos chunkPos, int sectionY,
		dev.deepworld.worldgen.source.SourceChunk shadow) {
		for (ServerPlayer player : level.players()) {
			ChunkPos center = player.chunkPosition();
			int playerSection = SectionPos.blockToSectionCoord(player.getBlockY());
			if (Math.abs(chunkPos.x() - center.x()) <= SEEN_NEAR_CHUNKS
				&& Math.abs(chunkPos.z() - center.z()) <= SEEN_NEAR_CHUNKS
				&& Math.abs(sectionY - playerSection) <= SEEN_NEAR_SECTIONS) {
				return true;
			}
		}
		if (!withinSpread(level, chunkPos, sectionY)) {
			return false;
		}
		LevelChunkSection section = shadow.section(sectionY);
		return section != null && openFaces(section) != 0;
	}

	/** Resends chunks with waiting sections once a player could see them (twice a second). */
	private static void flushStale(ServerLevel level) {
		if (STALE_SECTIONS.isEmpty() || level.getGameTime() % 10L != 0L) {
			return;
		}
		var iterator = STALE_SECTIONS.long2ObjectEntrySet().fastIterator();
		while (iterator.hasNext()) {
			var entry = iterator.next();
			ChunkPos pos = ChunkPos.unpack(entry.getLongKey());
			LevelChunk chunk = level.getChunkSource().getChunkNow(pos.x(), pos.z());
			if (chunk == null) {
				// Unloaded: a player loading it again gets it whole anyway.
				iterator.remove();
				continue;
			}
			for (long sectionY : entry.getValue()) {
				if (withinSpread(level, pos, (int) sectionY)) {
					iterator.remove();
					scheduleResend(level, pos);
					statStaleFlushed++;
					break;
				}
			}
		}
	}

	/** Requests the neighbours of a just-copied section that can be seen into through it. */
	private static void spreadFrom(ServerLevel level, ChunkPos chunkPos, dev.deepworld.worldgen.source.SourceChunk shadow, int sectionY) {
		LevelChunkSection section = shadow.section(sectionY);
		if (section == null) {
			return;
		}
		int faces = openFaces(section);
		if (faces == 0) {
			return;
		}
		int[][] steps = {{-1, 0, 0}, {1, 0, 0}, {0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}};
		for (int face = 0; face < 6; face++) {
			if ((faces & (1 << face)) == 0) {
				continue;
			}
			ChunkPos next = new ChunkPos(chunkPos.x() + steps[face][0], chunkPos.z() + steps[face][2]);
			int nextSection = sectionY + steps[face][1];
			if (nextSection <= -5 && withinSpread(level, next, nextSection)
				&& level.getChunkSource().getChunkNow(next.x(), next.z()) != null) {
				requestSection(level, next, nextSection);
			}
		}
	}

	private static boolean withinSpread(ServerLevel level, ChunkPos chunkPos, int sectionY) {
		for (ServerPlayer player : level.players()) {
			ChunkPos center = player.chunkPosition();
			int playerSection = SectionPos.blockToSectionCoord(player.getBlockY());
			// In a showcase you can see much further, so the spread goes further too.
			boolean showcase = inShowcase(player);
			int radius = showcase ? SHOWCASE_SPREAD_RADIUS_CHUNKS : SPREAD_RADIUS_CHUNKS;
			int below = showcase ? SHOWCASE_SPREAD_SECTIONS_BELOW : SPREAD_SECTIONS_BELOW;
			int above = showcase ? SHOWCASE_SPREAD_SECTIONS_ABOVE : SPREAD_SECTIONS_ABOVE;
			if (Math.abs(chunkPos.x() - center.x()) <= radius
				&& Math.abs(chunkPos.z() - center.z()) <= radius
				&& sectionY >= playerSection - below
				&& sectionY <= playerSection + above) {
				return true;
			}
		}
		return false;
	}

	/** Bit per face (-x, +x, -y, +y, -z, +z) that has at least one block you can see through. */
	private static int openFaces(LevelChunkSection section) {
		if (section.hasOnlyAir()) {
			return 0b111111;
		}
		int faces = 0;
		for (int a = 0; a < 16; a++) {
			for (int b = 0; b < 16; b++) {
				if (!section.getBlockState(0, a, b).canOcclude()) faces |= 1;
				if (!section.getBlockState(15, a, b).canOcclude()) faces |= 1 << 1;
				if (!section.getBlockState(a, 0, b).canOcclude()) faces |= 1 << 2;
				if (!section.getBlockState(a, 15, b).canOcclude()) faces |= 1 << 3;
				if (!section.getBlockState(a, b, 0).canOcclude()) faces |= 1 << 4;
				if (!section.getBlockState(a, b, 15).canOcclude()) faces |= 1 << 5;
			}
			if (faces == 0b111111) {
				break;
			}
		}
		return faces;
	}

	private static void copySection(ServerLevel level, LevelChunk target, dev.deepworld.worldgen.source.SourceChunk shadow, int sectionY, DeepWorldState state) {
		int targetIndex = target.getSectionIndexFromSectionY(sectionY);
		LevelChunkSection source = shadow.section(sectionY);
		if (source == null || targetIndex < 0 || targetIndex >= target.getSections().length) {
			return;
		}
		LevelChunkSection oldSection = target.getSection(targetIndex);
		LevelChunkSection newSection = source.copy();
		// Recount before anything writes to the copy: mods that keep their own per-section data
		// (Lithium's random-tick map) set it up here, copy() doesn't, and setBlockState on a section
		// without it crashes. After this, setBlockState keeps the counts (and that data) current.
		newSection.recalcBlockCounts();
		int baseX = target.getPos().getMinBlockX();
		int baseY = SectionPos.sectionToBlockCoord(sectionY);
		int baseZ = target.getPos().getMinBlockZ();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

		// Preserve blocks a player has already changed in this section (most sections have none).
		if (state.changedCountInSection(DeepWorldState.sectionKey(target.getPos().x(), sectionY, target.getPos().z())) > 0) {
			for (int x = 0; x < 16; x++) {
				for (int y = 0; y < 16; y++) {
					for (int z = 0; z < 16; z++) {
						if (state.isChanged(pos.set(baseX + x, baseY + y, baseZ + z))) {
							newSection.setBlockState(x, y, z, oldSection.getBlockState(x, y, z), false);
						}
					}
				}
			}
		}

		boolean wasEmpty = oldSection.hasOnlyAir();
		target.getSections()[targetIndex] = newSection;

		copyBlockEntities(target, shadow, sectionY, state);
		attachDisplays(level, target, oldSection, newSection, baseX, baseY, baseZ);
		// POIs (workstations, beds, bells) come from the copied blocks themselves.
		level.getPoiManager().checkConsistencyWithBlocks(SectionPos.of(target.getPos(), sectionY), newSection);
		shadow.scheduleTicks(sectionY, target, level.getGameTime());
		wakeFluidsAtFaces(level, target.getPos(), sectionY);
		wakeOpenFluids(level, target.getPos(), sectionY, newSection);

		var lightEngine = level.getChunkSource().getLightEngine();
		boolean isEmpty = newSection.hasOnlyAir();
		if (wasEmpty != isEmpty) {
			lightEngine.updateSectionStatus(SectionPos.of(target.getPos(), sectionY), isEmpty);
			level.getChunkSource().onSectionEmptinessChanged(target.getPos().x(), sectionY, target.getPos().z(), isEmpty);
		}

		// Light only needs re-checking at emitters, and where changed blocks sit on a section
		// face (so light from neighbouring sections can flow in). Interior air is reached by
		// propagation from those, so there's no need to queue all 4096 positions.
		for (int x = 0; x < 16; x++) {
			for (int y = 0; y < 16; y++) {
				for (int z = 0; z < 16; z++) {
					BlockState oldState = oldSection.getBlockState(x, y, z);
					BlockState newState = newSection.getBlockState(x, y, z);
					if (oldState == newState) {
						continue;
					}
					boolean onFace = x == 0 || x == 15 || y == 0 || y == 15 || z == 0 || z == 15;
					if (onFace || newState.getLightEmission() > 0 || oldState.getLightEmission() > 0) {
						lightEngine.checkBlock(pos.set(baseX + x, baseY + y, baseZ + z));
					}
				}
			}
		}
	}

	/**
	 * Deep World's blocks are drawn by display entities that Polymer adds when one is placed or its chunk is loaded. Swapping
	 * in a whole section is neither, so without this a copied one shows as its plain stand-in until the chunk is next loaded.
	 */
	private static void attachDisplays(ServerLevel level, LevelChunk target, LevelChunkSection before, LevelChunkSection after, int baseX, int baseY, int baseZ) {
		java.util.function.Predicate<BlockState> drawn = state -> BlockWithElementHolder.get(state) != null;
		if (!before.maybeHas(drawn) && !after.maybeHas(drawn)) {
			return;
		}
		for (int x = 0; x < 16; x++) {
			for (int y = 0; y < 16; y++) {
				for (int z = 0; z < 16; z++) {
					BlockState now = after.getBlockState(x, y, z);
					BlockWithElementHolder block = BlockWithElementHolder.get(now);
					if (block == null && BlockWithElementHolder.get(before.getBlockState(x, y, z)) == null) {
						continue;
					}
					BlockPos pos = new BlockPos(baseX + x, baseY + y, baseZ + z);
					BlockBoundAttachment old = BlockBoundAttachment.get(target, pos);
					if (old != null) {
						if (old.getBlockState() == now) {
							continue;
						}
						old.destroy();
					}
					var holder = block == null ? null : block.createElementHolder(level, pos, now);
					if (holder != null) {
						BlockBoundAttachment.of(holder, level, target, pos, now);
					}
				}
			}
		}
	}

	private static void copyBlockEntities(LevelChunk target, dev.deepworld.worldgen.source.SourceChunk shadow, int sectionY, DeepWorldState state) {
		for (BlockPos pos : new ArrayList<>(target.getBlockEntitiesPos())) {
			if (SectionPos.blockToSectionCoord(pos.getY()) == sectionY && !state.isChanged(pos)) {
				target.removeBlockEntity(pos);
			}
		}
		shadow.blockEntities(sectionY).forEach((pos, tag) -> {
			// Only where the copied block has one (a stray tag would log an "Invalid block entity" error).
			if (state.isChanged(pos) || !target.getBlockState(pos).hasBlockEntity()) {
				return;
			}
			BlockEntity copy = BlockEntity.loadStatic(pos, target.getBlockState(pos), tag, target.getLevel().registryAccess());
			if (copy != null) {
				target.addAndRegisterBlockEntity(copy);
			}
		});
	}

	/**
	 * Only Deep World's own structures. The overworld has its own records for vanilla ones
	 * (villages, strongholds...), which a shadow copy must never overwrite.
	 */
	private static void copyStructures(LevelChunk target, dev.deepworld.worldgen.source.SourceChunk shadow) {
		var registry = target.getLevel().registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.STRUCTURE);
		java.util.function.Predicate<net.minecraft.world.level.levelgen.structure.Structure> ours = structure -> {
			var key = registry.getKey(structure);
			return key != null && key.getNamespace().equals(DeepWorld.MOD_ID);
		};
		shadow.starts().forEach((structure, start) -> {
			if (ours.test(structure)) {
				target.setStartForStructure(structure, start);
			}
		});
		shadow.references().forEach((structure, references) -> {
			if (!ours.test(structure)) {
				return;
			}
			for (long reference : references) {
				target.addReferenceForStructure(structure, reference);
			}
		});
	}


	/**
	 * Sections are swapped in whole, without block updates. A fluid on either side of the new
	 * section's faces may now border open space it was never told about (most often: lava
	 * next to placeholder deepslate that just became cave), so give each one a fluid tick.
	 */
	private static void wakeFluidsAtFaces(ServerLevel level, ChunkPos chunkPos, int sectionY) {
		wakeChunk = null;
		int minX = chunkPos.getMinBlockX();
		int minY = SectionPos.sectionToBlockCoord(sectionY);
		int minZ = chunkPos.getMinBlockZ();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int a = 0; a < 16; a++) {
			for (int b = 0; b < 16; b++) {
				// Inside layer and outside layer of each face.
				wake(level, pos.set(minX, minY + a, minZ + b));
				wake(level, pos.set(minX - 1, minY + a, minZ + b));
				wake(level, pos.set(minX + 15, minY + a, minZ + b));
				wake(level, pos.set(minX + 16, minY + a, minZ + b));
				wake(level, pos.set(minX + a, minY + b, minZ));
				wake(level, pos.set(minX + a, minY + b, minZ - 1));
				wake(level, pos.set(minX + a, minY + b, minZ + 15));
				wake(level, pos.set(minX + a, minY + b, minZ + 16));
				wake(level, pos.set(minX + a, minY, minZ + b));
				wake(level, pos.set(minX + a, minY - 1, minZ + b));
				wake(level, pos.set(minX + a, minY + 15, minZ + b));
				wake(level, pos.set(minX + a, minY + 16, minZ + b));
			}
		}
	}

	/**
	 * Worldgen leaves some fluid edges open without a pending update (aquifer pocket edges,
	 * mostly), and nothing ever ticks in the shadow dimension. Any fluid in the copied section
	 * with open space below or beside it gets a fluid tick, so it flows or settles here.
	 */
	private static void wakeOpenFluids(ServerLevel level, ChunkPos chunkPos, int sectionY, LevelChunkSection section) {
		if (section.hasOnlyAir() || !section.getStates().maybeHas(state -> !state.getFluidState().isEmpty())) {
			return;
		}
		int baseX = chunkPos.getMinBlockX();
		int baseY = SectionPos.sectionToBlockCoord(sectionY);
		int baseZ = chunkPos.getMinBlockZ();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int x = 1; x < 15; x++) {
			for (int y = 1; y < 15; y++) {
				for (int z = 1; z < 15; z++) {
					var fluid = section.getFluidState(x, y, z);
					if (fluid.isEmpty()) {
						continue;
					}
					// Faces are handled by wakeFluidsAtFaces; inside, the section has the neighbours.
					if (isOpen(section.getBlockState(x, y - 1, z)) || isOpen(section.getBlockState(x - 1, y, z))
						|| isOpen(section.getBlockState(x + 1, y, z)) || isOpen(section.getBlockState(x, y, z - 1))
						|| isOpen(section.getBlockState(x, y, z + 1))) {
						level.scheduleTick(pos.set(baseX + x, baseY + y, baseZ + z).immutable(), fluid.getType(), fluid.getType().getTickDelay(level));
					}
				}
			}
		}
	}

	private static boolean isOpen(BlockState state) {
		return state.isAir();
	}

	private static LevelChunk wakeChunk;
	private static int wakeChunkX = Integer.MIN_VALUE;
	private static int wakeChunkZ = Integer.MIN_VALUE;

	private static void wake(ServerLevel level, BlockPos pos) {
		// Never load or generate a chunk just for this. The last chunk is cached: a section's
		// faces only touch five chunks, so looking each up per block was wasted time.
		int cx = SectionPos.blockToSectionCoord(pos.getX());
		int cz = SectionPos.blockToSectionCoord(pos.getZ());
		if (cx != wakeChunkX || cz != wakeChunkZ || wakeChunk == null || wakeChunk.getLevel() != level) {
			wakeChunk = level.getChunkSource().getChunkNow(cx, cz);
			wakeChunkX = cx;
			wakeChunkZ = cz;
		}
		LevelChunk chunk = wakeChunk;
		if (chunk == null || pos.getY() < level.getMinY() || pos.getY() > level.getMaxY()) {
			return;
		}
		var fluid = chunk.getFluidState(pos);
		if (!fluid.isEmpty()) {
			level.scheduleTick(pos.immutable(), fluid.getType(), fluid.getType().getTickDelay(level));
		}
	}

	private static void copyEntities(ServerLevel level, dev.deepworld.worldgen.source.SourceChunk shadow, ChunkPos chunkPos, int sectionY) {
		List<Entity> entities = shadow.entities(sectionY);
		DeepWorldState state = DeepWorldState.get(level);
		for (Entity entity : entities) {
			// Each entity is copied once, however often its section is copied again.
			if (!state.markEntityCopied(entity.getUUID())) {
				continue;
			}
			try (ProblemReporter.ScopedCollector reporter = new ProblemReporter.ScopedCollector(entity.problemPath(), DeepWorld.LOGGER)) {
				TagValueOutput output = TagValueOutput.createWithContext(reporter, level.registryAccess());
				if (!entity.save(output)) {
					continue;
				}
				CompoundTag tag = output.buildResult();
				Entity copy = EntityType.loadEntityRecursive(tag, level, new EntitySpawnRequest(EntitySpawnReason.LOAD, false), EntityProcessor.NOP);
				if (copy != null && !level.addWithUUID(copy)) {
					copy.discard();
				}
			}
		}
	}

	public static void debugFillSection(ServerLevel level, BlockPos pos) {
		int sectionY = SectionPos.blockToSectionCoord(pos.getY());
		if (sectionY > -5) {
			sectionY = -5;
		}
		requestSection(level, ChunkPos.containing(pos), sectionY);
	}

	public static double debugProgress(ServerLevel level, ChunkPos chunkPos) {
		return chunkProgress(level, DeepWorldState.get(level), chunkPos);
	}

	public static int debugCompareSection(ServerLevel level, BlockPos pos) {
		ChunkPos chunkPos = ChunkPos.containing(pos);
		int sectionY = SectionPos.blockToSectionCoord(pos.getY());
		ServerLevel shadowLevel = level.getServer().getLevel(SHADOW_DIMENSION);
		if (shadowLevel == null) {
			return -1;
		}
		LevelChunk target = level.getChunkSource().getChunkNow(chunkPos.x(), chunkPos.z());
		LevelChunk shadow = shadowLevel.getChunkSource().getChunkNow(chunkPos.x(), chunkPos.z());
		if (target == null || shadow == null) {
			return -1;
		}
		int mismatches = 0;
		for (int x = 0; x < 16; x++) {
			for (int y = 0; y < 16; y++) {
				for (int z = 0; z < 16; z++) {
					BlockPos blockPos = new BlockPos(
						chunkPos.getMinBlockX() + x,
						SectionPos.sectionToBlockCoord(sectionY) + y,
						chunkPos.getMinBlockZ() + z
					);
					BlockState targetState = target.getBlockState(blockPos);
					BlockState shadowState = shadow.getBlockState(blockPos);
					if (targetState != shadowState) {
						if (mismatches < 5) {
							DeepWorld.LOGGER.info("Compare mismatch at {}: {} != {}", blockPos, targetState, shadowState);
						}
						mismatches++;
					}
				}
			}
		}
		return mismatches;
	}

	/**
	 * Copies the entities of sections that were copied without them (before the reveal, or because they hadn't loaded in the
	 * shadow yet), where the overworld chunk is loaded. Run every second, so what isn't ready now is tried again.
	 */
	public static void releasePendingEntities(ServerLevel level) {
		DeepWorldState state = DeepWorldState.get(level);
		if (!state.isRevealed() || state.pendingEntitySections().isEmpty()) {
			return;
		}
		Map<ChunkPos, List<Long>> byChunk = new HashMap<>();
		for (long sectionKey : state.pendingEntitySections().toLongArray()) {
			int x = SectionPos.x(sectionKey);
			int z = SectionPos.z(sectionKey);
			if (level.getChunkSource().getChunkNow(x, z) != null && PENDING_ENTITY_REQUESTS.add(sectionKey)) {
				byChunk.computeIfAbsent(new ChunkPos(x, z), key -> new ArrayList<>()).add(sectionKey);
			}
		}
		byChunk.forEach((chunkPos, sections) -> fetchShadowSource(level, chunkPos, shadow -> {
			boolean ready = shadow.entitiesReady();
			boolean loaded = level.getChunkSource().getChunkNow(chunkPos.x(), chunkPos.z()) != null;
			for (long sectionKey : sections) {
				if (loaded) {
					copyEntities(level, shadow, chunkPos, SectionPos.y(sectionKey));
					if (ready) {
						state.markEntitiesReleased(sectionKey);
					}
				}
				PENDING_ENTITY_REQUESTS.remove(sectionKey);
			}
		}));
	}

	/**
	 * A shadow chunk to copy from. If it's loaded, the loaded chunk; if it was generated earlier,
	 * read straight from its files without loading it into the world; otherwise loaded (and
	 * generated if needed) the normal way.
	 */
	/**
	 * In a mirror zone's copied-over side, wraps the source in a {@link dev.deepworld.worldgen.source.MirroredSourceChunk}
	 * once the source-side chunks it reflects are read too, so whatever generated on the source side is copied mirrored.
	 * Elsewhere, passes the source straight on.
	 */
	private static void withReflections(ServerLevel level, ChunkPos chunkPos, dev.deepworld.worldgen.source.SourceChunk source,
		Consumer<dev.deepworld.worldgen.source.SourceChunk> callback) {
		List<MirrorZones.Zone> zones = dev.deepworld.worldgen.source.MirroredSourceChunk.zonesFor(chunkPos, level.getMinY(), -64);
		if (zones.isEmpty()) {
			callback.accept(source);
			return;
		}
		List<ChunkPos> others = dev.deepworld.worldgen.source.MirroredSourceChunk.reflectedChunks(chunkPos, zones);
		Map<Long, dev.deepworld.worldgen.source.SourceChunk> reflected = new HashMap<>();
		if (others.isEmpty()) {
			callback.accept(new dev.deepworld.worldgen.source.MirroredSourceChunk(source, zones, reflected));
			return;
		}
		int[] left = {others.size()};
		for (ChunkPos other : others) {
			fetchReflection(level, other, read -> {
				reflected.put(other.pack(), read);
				if (--left[0] == 0) {
					callback.accept(new dev.deepworld.worldgen.source.MirroredSourceChunk(source, zones, reflected));
				}
			});
		}
	}

	/** Reads a shadow chunk for a reflection: like {@link #fetchShadowSource}, without touching the pending set. */
	private static void fetchReflection(ServerLevel level, ChunkPos chunkPos, Consumer<dev.deepworld.worldgen.source.SourceChunk> callback) {
		ServerLevel shadow = level.getServer().getLevel(SHADOW_DIMENSION);
		LevelChunk loaded = shadow == null ? null : shadow.getChunkSource().getChunkNow(chunkPos.x(), chunkPos.z());
		if (loaded != null) {
			callback.accept(new dev.deepworld.worldgen.source.LoadedSourceChunk(loaded));
			return;
		}
		// Loaded the normal way (generating it if need be), which sees unsaved changes.
		shadow.getChunkSource().addTicketAndLoadWithRadius(SHADOW_TICKET, chunkPos, 0).whenCompleteAsync((result, error) -> {
			LevelChunk chunk = error == null ? shadow.getChunkSource().getChunkNow(chunkPos.x(), chunkPos.z()) : null;
			if (chunk != null) {
				DeepWorldState.get(level).markPregenerated(chunkPos.pack());
			} else {
				DeepWorld.LOGGER.warn("Shadow chunk {} (a mirror reflection) failed to load; copying unmirrored", chunkPos, error);
			}
			// Without it the reflection skips those blocks (they keep the chunk's own), rather than holding the copy up.
			callback.accept(chunk != null ? new dev.deepworld.worldgen.source.LoadedSourceChunk(chunk) : null);
		}, level.getServer());
	}

	private static void fetchShadowSource(ServerLevel level, ChunkPos chunkPos, Consumer<dev.deepworld.worldgen.source.SourceChunk> callback) {
		ServerLevel shadow = level.getServer().getLevel(SHADOW_DIMENSION);
		if (shadow == null) {
			PENDING_CHUNKS.remove(chunkPos.pack());
			return;
		}
		LevelChunk loaded = shadow.getChunkSource().getChunkNow(chunkPos.x(), chunkPos.z());
		if (loaded != null) {
			callback.accept(new dev.deepworld.worldgen.source.LoadedSourceChunk(loaded));
			return;
		}
		if (!DeepWorldState.get(level).isPregenerated(chunkPos.pack()) || EDITED_SHADOW_CHUNKS.contains(chunkPos.pack())) {
			// Not generated yet, or edited this session (the file may be older than the chunk):
			// loaded the normal way, which sees unsaved changes.
			withShadowChunk(level, chunkPos, chunk -> callback.accept(new dev.deepworld.worldgen.source.LoadedSourceChunk(chunk)));
			return;
		}
		statFileReads++;
		dev.deepworld.worldgen.source.FileSourceChunk.read(shadow, chunkPos).whenCompleteAsync((source, error) -> {
			if (error == null && source != null) {
				callback.accept(source);
				return;
			}
			if (error != null) {
				DeepWorld.LOGGER.warn("Reading shadow chunk {} from disk failed, loading it instead", chunkPos, error);
			}
			statFileFallbacks++;
			withShadowChunk(level, chunkPos, chunk -> callback.accept(new dev.deepworld.worldgen.source.LoadedSourceChunk(chunk)));
		}, level.getServer());
	}

	private static void withShadowChunk(ServerLevel level, ChunkPos chunkPos, Consumer<LevelChunk> callback) {
		withSourceChunk(level, SHADOW_DIMENSION, chunkPos, callback);
	}

	private static void withSourceChunk(ServerLevel level, ResourceKey<Level> source, ChunkPos chunkPos, Consumer<LevelChunk> callback) {
		ServerLevel shadow = level.getServer().getLevel(source);
		if (shadow == null) {
			PENDING_CHUNKS.remove(chunkPos.pack());
			return;
		}

		// Non-blocking: generation runs on worldgen threads, the callback on the server thread.
		shadow.getChunkSource()
			.addTicketAndLoadWithRadius(SHADOW_TICKET, chunkPos, 0)
			.whenCompleteAsync((result, error) -> {
				LevelChunk chunk = error == null ? shadow.getChunkSource().getChunkNow(chunkPos.x(), chunkPos.z()) : null;
				if (chunk != null && source == SHADOW_DIMENSION) {
					DeepWorldState.get(level).markPregenerated(chunkPos.pack());
				}
				if (chunk != null) {
					callback.accept(chunk);
				} else {
					if (error != null) {
						DeepWorld.LOGGER.warn("Shadow chunk {} failed to load", chunkPos, error);
					}
					PENDING_CHUNKS.remove(chunkPos.pack());
				}
			}, level.getServer());
	}

	/**
	 * Restores an overworld chunk to its freshly generated state, copied from the pristine
	 * dimension, and forgets everything Deep World tracked about it. The callback runs on the
	 * server thread once the chunk is restored.
	 */
	public static boolean resetChunk(ServerLevel level, ChunkPos chunkPos, Runnable onDone) {
		LevelChunk target = level.getChunkSource().getChunkNow(chunkPos.x(), chunkPos.z());
		if (target == null || level.getServer().getLevel(PRISTINE_DIMENSION) == null) {
			return false;
		}
		withSourceChunk(level, PRISTINE_DIMENSION, chunkPos, pristineChunk -> {
			LevelChunk live = level.getChunkSource().getChunkNow(chunkPos.x(), chunkPos.z());
			if (live == null) {
				return;
			}
			var pristine = new dev.deepworld.worldgen.source.LoadedSourceChunk(pristineChunk);
			DeepWorldState state = DeepWorldState.get(level);
			state.resetChunk(chunkPos);
			COPY_QUEUE.removeIf(task -> task.chunkPos.equals(chunkPos));
			REQUESTED_SECTIONS.remove(chunkPos.pack());
			WAITING_CHUNKS.remove(chunkPos.pack());

			// Drop POIs (beds, workstations) the old chunk registered; copySection re-adds pristine ones.
			level.getPoiManager()
				.getInChunk(type -> true, chunkPos, net.minecraft.world.entity.ai.village.poi.PoiManager.Occupancy.ANY)
				.map(record -> record.getPos())
				.toList()
				.forEach(level.getPoiManager()::remove);
			// Loose items left over from digging.
			level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
				new AABB(chunkPos.getMinBlockX(), level.getMinY(), chunkPos.getMinBlockZ(),
					chunkPos.getMaxBlockX() + 1, level.getMaxY() + 1, chunkPos.getMaxBlockZ() + 1)
			).forEach(Entity::discard);

			copying = true;
			try {
				for (int sectionY = live.getMinSectionY(); sectionY <= live.getMaxSectionY(); sectionY++) {
					copySection(level, live, pristine, sectionY, state);
				}
			} finally {
				copying = false;
			}
			Heightmap.primeHeightmaps(live, EnumSet.allOf(Heightmap.Types.class));
			copyStructures(live, pristine);
			live.markUnsaved();
			resendChunk(level, live);
			onDone.run();
		});
		return true;
	}

	/**
	 * Copied chunks are resent at most once per RESEND_DELAY ticks, after their copies settle,
	 * instead of after every batch. Each resend is a whole full-height chunk the client has to
	 * re-mesh, and a deep dig copies tens of thousands of sections.
	 */
	private static final int RESEND_DELAY = 20;
	private static final it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap PENDING_RESENDS = new it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap();

	private static void scheduleResend(ServerLevel level, ChunkPos pos) {
		PENDING_RESENDS.putIfAbsent(pos.pack(), level.getGameTime() + RESEND_DELAY);
	}

	private static void flushResends(ServerLevel level) {
		if (PENDING_RESENDS.isEmpty()) {
			return;
		}
		long now = level.getGameTime();
		var iterator = PENDING_RESENDS.long2LongEntrySet().iterator();
		while (iterator.hasNext()) {
			var entry = iterator.next();
			if (entry.getLongValue() > now) {
				continue;
			}
			// Read the key before removing: the entry object is invalid afterwards.
			ChunkPos pos = ChunkPos.unpack(entry.getLongKey());
			iterator.remove();
			LevelChunk chunk = level.getChunkSource().getChunkNow(pos.x(), pos.z());
			if (chunk != null) {
				resendChunk(level, chunk);
				statResends++;
			}
		}
	}

	/**
	 * Sends a chunk again to the players tracking it, through each player's own chunk sender (so
	 * Polymer builds the packet for that player, with the custom blocks they can see).
	 */
	public static void resendChunk(ServerLevel level, LevelChunk chunk) {
		for (ServerPlayer player : PlayerLookup.tracking(level, chunk.getPos())) {
			player.connection.chunkSender.markChunkPendingToSend(chunk);
		}
	}

	/**
	 * A shadow chunk read for copying. {@code edit} is the chunk's edit count when the read
	 * started: if the shadow was edited there since, the copy is stale and is read again.
	 */
	private record ChunkCopy(ChunkPos chunkPos, dev.deepworld.worldgen.source.SourceChunk shadow, LongOpenHashSet sections, long edit) {
	}

	/** Per shadow chunk, the edit count of the latest structure edit there ({@link #refill}). */
	private static final it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap SHADOW_EDITS = new it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap();
	private static long editCount;
	/**
	 * Shadow chunks a structure edited this session. Their files can be older than the chunk
	 * (edits reach the disk when the chunk is saved), so they're never read from the file.
	 * After a restart everything is saved, so the set starts empty.
	 */
	private static final LongOpenHashSet EDITED_SHADOW_CHUNKS = new LongOpenHashSet();
}
