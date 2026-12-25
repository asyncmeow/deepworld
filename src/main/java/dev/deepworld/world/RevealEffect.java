package dev.deepworld.world;

import dev.deepworld.worldgen.FillManager;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.UUID;

/**
 * The slow part of the reveal. From the trigger point, every exposed bedrock block in the
 * band starts smoking, the smoke thickens, and 5 to 10 seconds after it started the block
 * becomes its real (deepslate) block with a crack. Players standing near it are nudged up
 * and sideways, and take no fall damage from that.
 *
 * <p>Runs only while the reveal is under way. If the server restarts mid-way the effect is
 * lost, and the remaining chunks are converted at once by RevealManager.
 */
public final class RevealEffect {
	private static final int RADIUS_CHUNKS = 6;
	/** How fast the front spreads outward. */
	private static final int TICKS_PER_BLOCK = 2;
	/** Time between a block starting to smoke and turning real: 5 to 10 seconds. */
	private static final int MIN_SMOKE_TICKS = 100;
	private static final int MAX_SMOKE_TICKS = 200;
	private static final int SCANS_PER_TICK = 4;

	/** Per-tick caps, so a big reveal can't flood the network. */
	private static final int PARTICLE_PACKET_BUDGET = 400;
	/** The same for what's really sent, as each goes to everyone near it. */
	private static final int SENT_BUDGET = 6000;
	private static final int SOUND_BUDGET = 8;
	private static final int BURST_BUDGET = 24;
	/** Blocks away from every player beyond which nothing is sent. */
	private static final double SEND_RANGE = 40.0;

	private static final double PUSH_RADIUS = 2.0;
	private static final int PUSH_COOLDOWN_TICKS = 12;
	private static final int FALL_GRACE_TICKS = 80;

	private static final Queue<ChunkPos> SCAN_QUEUE = new ArrayDeque<>();
	private static final Long2ObjectOpenHashMap<ChunkTask> TASKS = new Long2ObjectOpenHashMap<>();
	private static final PriorityQueue<Entry> PENDING = new PriorityQueue<>((a, b) -> Long.compare(a.activateAt, b.activateAt));
	private static final List<Entry> ACTIVE = new ArrayList<>();
	private static final PriorityQueue<ChunkTask> HIDDEN = new PriorityQueue<>((a, b) -> Long.compare(a.hiddenAt, b.hiddenAt));
	private static final int HIDDEN_CHUNKS_PER_TICK = 2;
	private static final Map<UUID, Long> PUSH_READY_AT = new HashMap<>();
	private static final Map<UUID, Long> FALL_GRACE_UNTIL = new HashMap<>();

	private static Vec3 origin = Vec3.ZERO;
	private static long startTime;
	private static int tickCounter;

	private RevealEffect() {
	}

	private static final class ChunkTask {
		private final ChunkPos pos;
		private int remaining;
		private boolean scanned;
		private boolean skipped;
		/** Bedrock nobody can see; it turns real last, silently, all at once at {@link #hiddenAt}. */
		private final it.unimi.dsi.fastutil.longs.LongArrayList hidden = new it.unimi.dsi.fastutil.longs.LongArrayList();
		private long hiddenAt;

		private ChunkTask(ChunkPos pos) {
			this.pos = pos;
		}
	}

	private static final class Entry {
		private final ChunkTask task;
		private final BlockPos pos;
		private final Direction face;
		private final long activateAt;
		private final long convertAt;

		private Entry(ChunkTask task, BlockPos pos, Direction face, long activateAt, long convertAt) {
			this.task = task;
			this.pos = pos;
			this.face = face;
			this.activateAt = activateAt;
			this.convertAt = convertAt;
		}
	}

	/** Cancels a running reveal (un-reveal test command). */
	public static void stop() {
		SCAN_QUEUE.clear();
		TASKS.clear();
		PENDING.clear();
		ACTIVE.clear();
		HIDDEN.clear();
		PUSH_READY_AT.clear();
		FALL_GRACE_UNTIL.clear();
	}

	/** Chunks being animated are left alone by the instant conversion in RevealManager. */
	public static boolean isAnimating(ChunkPos chunkPos) {
		return TASKS.containsKey(chunkPos.pack());
	}

	public static void start(ServerLevel level, ChunkPos center) {
		SCAN_QUEUE.clear();
		TASKS.clear();
		PENDING.clear();
		ACTIVE.clear();
		HIDDEN.clear();
		origin = new Vec3(center.getMiddleBlockX() + 0.5, -60.0, center.getMiddleBlockZ() + 0.5);
		startTime = level.getGameTime();

		List<ChunkPos> chunks = new ArrayList<>();
		for (int dx = -RADIUS_CHUNKS; dx <= RADIUS_CHUNKS; dx++) {
			for (int dz = -RADIUS_CHUNKS; dz <= RADIUS_CHUNKS; dz++) {
				ChunkPos pos = new ChunkPos(center.x() + dx, center.z() + dz);
				if (level.getChunkSource().getChunkNow(pos.x(), pos.z()) != null) {
					chunks.add(pos);
				}
			}
		}
		// Nearest first, so the front's chunks are always scanned before it arrives.
		chunks.sort((a, b) -> Integer.compare(chunkDistanceSq(center, a), chunkDistanceSq(center, b)));
		for (ChunkPos pos : chunks) {
			TASKS.put(pos.pack(), new ChunkTask(pos));
			SCAN_QUEUE.add(pos);
		}
	}

	private static int chunkDistanceSq(ChunkPos a, ChunkPos b) {
		int dx = a.x() - b.x();
		int dz = a.z() - b.z();
		return dx * dx + dz * dz;
	}

	public static void tick(ServerLevel level, DeepWorldState state) {
		long now = level.getGameTime();
		tickFallGrace(level, now);
		if (TASKS.isEmpty()) {
			return;
		}
		tickCounter++;

		for (int i = 0; i < SCANS_PER_TICK && !SCAN_QUEUE.isEmpty(); i++) {
			scan(level, state, SCAN_QUEUE.poll(), now);
		}
		convertHidden(level, state, now);
		while (!PENDING.isEmpty() && PENDING.peek().activateAt <= now) {
			ACTIVE.add(PENDING.poll());
		}

		RandomSource random = level.getRandom();
		int particleBudget = PARTICLE_PACKET_BUDGET;
		sent = 0;
		int soundBudget = SOUND_BUDGET;
		int burstBudget = BURST_BUDGET;
		// Newest entries first, since those are the ones at the front of the spread.
		int size = ACTIVE.size();
		for (int n = 0; n < size; n++) {
			int index = ACTIVE.size() - 1 - n;
			if (index < 0 || index >= ACTIVE.size()) {
				break;
			}
			Entry entry = ACTIVE.get(index);
			if (now >= entry.convertAt) {
				ACTIVE.set(index, ACTIVE.get(ACTIVE.size() - 1));
				ACTIVE.remove(ACTIVE.size() - 1);
				boolean loud = soundBudget > 0;
				boolean burst = burstBudget > 0;
				convert(level, state, entry, now, loud, burst);
				if (loud) {
					soundBudget--;
				}
				if (burst) {
					burstBudget--;
				}
			} else if (particleBudget > 0 && sent < SENT_BUDGET) {
				particleBudget -= emit(level, entry, now, random);
			}
		}
	}

	private static void scan(ServerLevel level, DeepWorldState state, ChunkPos chunkPos, long now) {
		ChunkTask task = TASKS.get(chunkPos.pack());
		if (task == null) {
			return;
		}
		LevelChunk chunk = level.getChunkSource().getChunkNow(chunkPos.x(), chunkPos.z());
		if (chunk == null) {
			// Unloaded since the trigger. Leave it for the instant conversion when it loads again.
			TASKS.remove(chunkPos.pack());
			return;
		}
		RandomSource random = level.getRandom();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		BlockPos.MutableBlockPos neighbor = new BlockPos.MutableBlockPos();
		for (int x = 0; x < 16; x++) {
			for (int z = 0; z < 16; z++) {
				for (int y = -64; y <= -60; y++) {
					pos.set(chunkPos.getMinBlockX() + x, y, chunkPos.getMinBlockZ() + z);
					if (!level.getBlockState(pos).is(Blocks.BEDROCK)) {
						continue;
					}
					Direction face = exposedFace(level, pos, neighbor);
					if (face == null) {
						// Nobody can see it, so it needs no show. But it must stay bedrock until the front has passed: turned
						// at once, it could be dug straight through while the band still looked whole.
						task.hidden.add(pos.asLong());
						continue;
					}
					double dx = pos.getX() + 0.5 - origin.x;
					double dz = pos.getZ() + 0.5 - origin.z;
					long activateAt = Math.max(now, startTime + (long) (Math.sqrt(dx * dx + dz * dz) * TICKS_PER_BLOCK));
					long convertAt = activateAt + MIN_SMOKE_TICKS + random.nextInt(MAX_SMOKE_TICKS - MIN_SMOKE_TICKS + 1);
					PENDING.add(new Entry(task, pos.immutable(), face, activateAt, convertAt));
					task.remaining++;
				}
			}
		}
		if (!task.hidden.isEmpty()) {
			// Once the front has crossed the whole chunk and its slowest smoking block is done.
			double fx = Math.max(Math.abs(chunkPos.getMinBlockX() - origin.x), Math.abs(chunkPos.getMaxBlockX() + 1 - origin.x));
			double fz = Math.max(Math.abs(chunkPos.getMinBlockZ() - origin.z), Math.abs(chunkPos.getMaxBlockZ() + 1 - origin.z));
			task.hiddenAt = Math.max(now, startTime + (long) (Math.sqrt(fx * fx + fz * fz) * TICKS_PER_BLOCK)) + MAX_SMOKE_TICKS;
			HIDDEN.add(task);
			task.remaining++;
		}
		task.scanned = true;
		if (task.remaining == 0) {
			finish(state, task);
		}
	}

	/** Turns the unseen bedrock of chunks the front has fully passed, a few chunks a tick. */
	private static void convertHidden(ServerLevel level, DeepWorldState state, long now) {
		for (int i = 0; i < HIDDEN_CHUNKS_PER_TICK && !HIDDEN.isEmpty() && HIDDEN.peek().hiddenAt <= now; i++) {
			ChunkTask task = HIDDEN.poll();
			if (level.getChunkSource().getChunkNow(task.pos.x(), task.pos.z()) == null) {
				task.skipped = true;
			} else {
				for (long key : task.hidden) {
					BlockPos pos = BlockPos.of(key);
					if (level.getBlockState(pos).is(Blocks.BEDROCK)) {
						FillManager.setBlockUntracked(level, pos, Blocks.DEEPSLATE.defaultBlockState(), 2);
					}
				}
			}
			task.remaining--;
			if (task.remaining == 0) {
				finish(state, task);
			}
		}
	}

	/** A face of this block that isn't covered by something solid, preferring the top. */
	private static Direction exposedFace(ServerLevel level, BlockPos pos, BlockPos.MutableBlockPos neighbor) {
		Direction[] order = {Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST, Direction.DOWN};
		for (Direction direction : order) {
			neighbor.setWithOffset(pos, direction);
			BlockState state = level.getBlockState(neighbor);
			if (!state.isFaceSturdy(level, neighbor, direction.getOpposite())) {
				return direction;
			}
		}
		return null;
	}

	private static void finish(DeepWorldState state, ChunkTask task) {
		TASKS.remove(task.pos.pack());
		if (!task.skipped) {
			state.markConverted(task.pos);
		}
	}

	/** Particle packets sent this tick, counting each player they went to. */
	private static int sent;

	private static int emit(ServerLevel level, Entry entry, long now, RandomSource random) {
		double t = (double) (now - entry.activateAt) / (entry.convertAt - entry.activateAt);
		t = Math.clamp(t, 0.0, 1.0);
		// Chance per tick grows from rare wisps to a steady stream.
		if (random.nextDouble() > 0.04 + 0.45 * t * t) {
			return 0;
		}
		double x = entry.pos.getX() + 0.5 + entry.face.getStepX() * 0.55;
		double y = entry.pos.getY() + 0.5 + entry.face.getStepY() * 0.55;
		double z = entry.pos.getZ() + 0.5 + entry.face.getStepZ() * 0.55;
		if (!anyPlayerNear(level, x, y, z)) {
			return 0;
		}
		int packets = 0;
		sent += level.sendParticles(ParticleTypes.ASH, x, y, z, 1 + (int) (t * t * 6), 0.3, 0.3, 0.3, 0.02);
		packets++;
		if (t > 0.3) {
			sent += level.sendParticles(ParticleTypes.SMOKE, x, y, z, 1 + (int) ((t - 0.3) * 5), 0.25, 0.25, 0.25, 0.03);
			packets++;
		}
		if (t > 0.65) {
			sent += level.sendParticles(ParticleTypes.FLAME, x, y, z, 1 + (int) ((t - 0.65) * 6), 0.2, 0.2, 0.2, 0.02);
			packets++;
		}
		if (t > 0.9 && random.nextInt(4) == 0) {
			sent += level.sendParticles(ParticleTypes.LAVA, x, y, z, 1, 0.2, 0.2, 0.2, 0.0);
			packets++;
		}
		return packets;
	}

	private static void convert(ServerLevel level, DeepWorldState state, Entry entry, long now, boolean loud, boolean burst) {
		ChunkTask task = entry.task;
		if (level.getChunkSource().getChunkNow(task.pos.x(), task.pos.z()) == null) {
			task.skipped = true;
		} else if (level.getBlockState(entry.pos).is(Blocks.BEDROCK)) {
			FillManager.setBlockUntracked(level, entry.pos, Blocks.DEEPSLATE.defaultBlockState(), 2);
			double cx = entry.pos.getX() + 0.5;
			double cy = entry.pos.getY() + 0.5;
			double cz = entry.pos.getZ() + 0.5;
			if (anyPlayerNear(level, cx, cy, cz)) {
				if (loud) {
					SoundEvent crack = SoundEvents.DEEPSLATE_TILES.breakSound()
						.map(Holder::value)
						.orElse(SoundEvents.AMETHYST_BLOCK_CHIME);
					level.playSound(null, entry.pos, crack, SoundSource.BLOCKS, 0.7F, 0.5F + level.getRandom().nextFloat() * 0.4F);
				}
				if (burst) {
					level.sendParticles(
						new BlockParticleOption(ParticleTypes.BLOCK, Blocks.BEDROCK.defaultBlockState()),
						cx, cy + 0.5, cz, 10, 0.3, 0.3, 0.3, 0.05
					);
				}
			}
			pushPlayers(level, entry.pos, now);
		}
		task.remaining--;
		if (task.scanned && task.remaining == 0) {
			finish(state, task);
		}
	}

	/** Nudges players standing on or near the block up and in a random direction. */
	private static void pushPlayers(ServerLevel level, BlockPos pos, long now) {
		for (ServerPlayer player : level.players()) {
			if (player.isSpectator() || player.getAbilities().flying) {
				continue;
			}
			double dx = player.getX() - (pos.getX() + 0.5);
			double dz = player.getZ() - (pos.getZ() + 0.5);
			double dy = player.getY() - pos.getY();
			if (Math.abs(dx) > PUSH_RADIUS || Math.abs(dz) > PUSH_RADIUS || dy < -0.5 || dy > 4.0) {
				continue;
			}
			if (now < PUSH_READY_AT.getOrDefault(player.getUUID(), 0L)) {
				continue;
			}
			PUSH_READY_AT.put(player.getUUID(), now + PUSH_COOLDOWN_TICKS);
			double angle = level.getRandom().nextDouble() * Math.PI * 2.0;
			double horizontal = 0.12 + level.getRandom().nextDouble() * 0.12;
			player.setDeltaMovement(player.getDeltaMovement().add(Math.cos(angle) * horizontal, 0.42, Math.sin(angle) * horizontal));
			player.connection.send(new ClientboundSetEntityMotionPacket(player));
			player.resetFallDistance();
			FALL_GRACE_UNTIL.put(player.getUUID(), now + FALL_GRACE_TICKS);
		}
	}

	/** While a push is recent, falling doesn't add up, so landing from it can't hurt. */
	private static void tickFallGrace(ServerLevel level, long now) {
		if (FALL_GRACE_UNTIL.isEmpty()) {
			return;
		}
		FALL_GRACE_UNTIL.entrySet().removeIf(entry -> {
			ServerPlayer player = level.getServer().getPlayerList().getPlayer(entry.getKey());
			if (player == null || now >= entry.getValue()) {
				return true;
			}
			player.resetFallDistance();
			return false;
		});
		PUSH_READY_AT.values().removeIf(readyAt -> now >= readyAt + 200);
	}

	private static boolean anyPlayerNear(ServerLevel level, double x, double y, double z) {
		double limit = SEND_RANGE * SEND_RANGE;
		for (ServerPlayer player : level.players()) {
			if (player.distanceToSqr(x, y, z) <= limit) {
				return true;
			}
		}
		return false;
	}
}
