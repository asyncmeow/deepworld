package dev.deepworld.content;

import dev.deepworld.DeepWorld;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.core.SectionPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Updraft: the fuel (shards, each worth {@link #UNITS_PER_SHARD} units, burnt from the
 * inventory as needed) and the per-tick movement of the glider and the columns.
 *
 * <p>Glider: while gliding with it and not sneaking, gravity is lowered (the client predicts
 * that, the gravity attribute is synced) and every few ticks the player is nudged toward
 * where they look; one unit burns every {@link #GLIDE_TICKS_PER_UNIT} ticks.
 *
 * <p>Columns: column blocks in the same block column (give or take one block sideways), at
 * most {@link #COLUMN_SPAN} apart, are joined. Anyone in the 3x3 around a joined pair, between
 * the two, rides it: holding jump goes up, holding sneak goes down, and with neither they drift
 * to a stop and hover. They steer sideways as they would walking, and keep their speed when they
 * leave. Gravity is off while riding. The speed is set by the spacing of the
 * first pair entered (closer is faster) and kept until leaving. Columns are free.
 */
public final class Updraft {
	public static final int UNITS_PER_SHARD = 40;
	public static final int HOOK_COST = 10;
	public static final int GLIDE_TICKS_PER_UNIT = 10;
	public static final int COLUMN_SPAN = 16;
	private static final Identifier GLIDE_GRAVITY = DeepWorld.id("glider_lift");
	private static final Identifier COLUMN_GRAVITY = DeepWorld.id("column_ride");

	private static final Map<UUID, Integer> RESERVE = new HashMap<>();
	/** Someone riding a column: the speed it carries them at (blocks a tick), set on entering it, and how fast they're rising now. */
	private static final class Ride {
		private final double speed;
		private double rise;

		private Ride(double speed, double rise) {
			this.speed = speed;
			this.rise = rise;
		}
	}

	private static final Map<UUID, Ride> RIDING = new HashMap<>();
	/** How much of the way to the speed wanted a rider gets each tick, and the least change (blocks a tick), up to speed and slowing. */
	private static final double RIDE_START = 0.3;
	private static final double RIDE_EASE = 0.16;
	private static final double RIDE_LEAST = 0.03;
	/** How fast riders steer sideways (blocks a tick; a walk is 0.216), and the same shares for that. */
	private static final double STEER = 0.23;
	private static final double STEER_EASE = 0.35;
	/** The fastest anyone falling into a column still goes in it. */
	private static final double FALL_IN = 1.6;

	private Updraft() {
	}

	// Fuel ------------------------------------------------------------------------------------

	/** Spends updraft units, burning shards from the inventory as needed. False (nothing spent) if there isn't enough. */
	public static boolean spend(ServerPlayer player, int units) {
		if (player.getAbilities().instabuild) {
			return true;
		}
		int have = RESERVE.getOrDefault(player.getUUID(), 0);
		int shardsNeeded = Math.max(0, (units - have + UNITS_PER_SHARD - 1) / UNITS_PER_SHARD);
		if (shardsNeeded > shardCount(player)) {
			return false;
		}
		for (int i = 0; i < shardsNeeded; i++) {
			takeShard(player);
			have += UNITS_PER_SHARD;
		}
		RESERVE.put(player.getUUID(), have - units);
		return true;
	}

	public static boolean hasFuel(ServerPlayer player, int units) {
		return player.getAbilities().instabuild || RESERVE.getOrDefault(player.getUUID(), 0) >= units || shardCount(player) > 0;
	}

	private static int shardCount(ServerPlayer player) {
		int count = 0;
		for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
			ItemStack stack = player.getInventory().getItem(slot);
			if (stack.is(DeepContent.UPDRAFT_SHARD)) {
				count += stack.getCount();
			}
		}
		return count;
	}

	/** Takes one shard from the inventory; false if there isn't one. */
	private static boolean takeShard(ServerPlayer player) {
		for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
			ItemStack stack = player.getInventory().getItem(slot);
			if (stack.is(DeepContent.UPDRAFT_SHARD)) {
				stack.shrink(1);
				return true;
			}
		}
		return false;
	}

	// Motion helpers ----------------------------------------------------------------------------

	/** An entity's current motion: for players, what their client last reported. */
	public static Vec3 motion(Entity entity) {
		return entity instanceof ServerPlayer player ? player.getKnownMovement() : entity.getDeltaMovement();
	}

	/** Sets an entity's motion, and tells a player's client (players move themselves). */
	public static void push(Entity entity, Vec3 motion) {
		entity.setDeltaMovement(motion);
		if (entity instanceof ServerPlayer player) {
			player.connection.send(new ClientboundSetEntityMotionPacket(player.getId(), motion));
		} else {
			entity.needsSync = true;
		}
	}

	/** A line of small gusts between two points. */
	public static void trail(ServerLevel level, Vec3 from, Vec3 to) {
		Vec3 step = to.subtract(from);
		int count = (int) Math.min(24, step.length() * 1.5);
		for (int i = 1; i <= count; i++) {
			Vec3 at = from.add(step.scale((double) i / count));
			level.sendParticles(ParticleTypes.SMALL_GUST, at.x, at.y, at.z, 1, 0, 0, 0, 0);
		}
	}

	static void gravity(ServerPlayer player, Identifier id, double change) {
		AttributeInstance gravity = player.getAttribute(Attributes.GRAVITY);
		if (gravity == null) {
			return;
		}
		boolean has = gravity.hasModifier(id);
		if (change == 0.0 && has) {
			gravity.removeModifier(id);
			// The game counts how long they float, with no limit while they have no gravity; back under the usual
			// limit, what they'd counted up on a lift or a hook would get them kicked for flying.
			player.connection.resetFlyingTicks();
		} else if (change != 0.0 && !has) {
			gravity.addTransientModifier(new AttributeModifier(id, change, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
		}
	}

	// Ticking -----------------------------------------------------------------------------------

	public static void tick(MinecraftServer server) {
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			if (player.isSpectator()) {
				GrapplingHook.stopPull(player);
				gravity(player, GLIDE_GRAVITY, 0.0);
				gravity(player, COLUMN_GRAVITY, 0.0);
				RIDING.remove(player.getUUID());
				continue;
			}
			GrapplingHook.pull(player);
			glide(player);
			ride(player);
		}
	}

	public static void onLeave(ServerPlayer player) {
		RIDING.remove(player.getUUID());
		GrapplingHook.onLeave(player);
	}

	/** The glider adds no more speed than this (blocks a tick). */
	private static final double GLIDE_FASTEST = 1.7;

	/** Whether the game's "moved too quickly" check should let this player be: just hooked, or gliding on updraft. */
	public static boolean movesFast(ServerPlayer player) {
		return GrapplingHook.isFast(player)
			|| player.isFallFlying() && player.getItemBySlot(EquipmentSlot.CHEST).is(DeepContent.UPDRAFT_GLIDER);
	}

	private static void glide(ServerPlayer player) {
		ItemStack chest = player.getItemBySlot(EquipmentSlot.CHEST);
		Input input = player.getLastClientInput();
		boolean lifting = player.isFallFlying() && chest.is(DeepContent.UPDRAFT_GLIDER) && !input.shift() && hasFuel(player, 1);
		gravity(player, GLIDE_GRAVITY, lifting ? -0.6 : 0.0);
		if (!lifting) {
			return;
		}
		// Not during a pull or just after: their client's last word on their speed may be from before it, and sending that
		// back would undo it.
		boolean pulled = GrapplingHook.justPulled(player);
		if (player.tickCount % 5 == 0 && !pulled && motion(player).lengthSqr() < GLIDE_FASTEST * GLIDE_FASTEST) {
			Vec3 look = player.getLookAngle();
			push(player, motion(player).add(look.scale(0.06)).add(0.0, 0.015, 0.0));
		}
		if (player.tickCount % GLIDE_TICKS_PER_UNIT == 0) {
			spend(player, 1);
		}
		if (player.tickCount % 4 == 0) {
			((ServerLevel) player.level()).sendParticles(ParticleTypes.WHITE_ASH, player.getX(), player.getY() + 0.6, player.getZ(), 4, 0.4, 0.2, 0.4, 0.01);
		}
	}

	/** A joined pair of column blocks: the lower and upper block positions. */
	private record Pair(BlockPos lower, BlockPos upper) {
		int span() {
			return this.upper.getY() - this.lower.getY();
		}
	}

	private static void ride(ServerPlayer player) {
		UUID id = player.getUUID();
		// Someone on a ladder is climbing, not riding, unless they're being carried past it.
		Ride going = RIDING.get(id);
		Pair pair = player.onClimbable() && (going == null || Math.abs(going.rise) < PASSING) ? null : pairAt(player);
		if (pair == null) {
			if (RIDING.remove(id) != null) {
				gravity(player, COLUMN_GRAVITY, 0.0);
			}
			return;
		}
		Vec3 motion = motion(player);
		Ride ride = RIDING.computeIfAbsent(id, key -> new Ride(Math.min(1.6, 0.5 * COLUMN_SPAN / Math.max(2, pair.span())),
			Math.clamp(motion.y, -FALL_IN, FALL_IN)));
		gravity(player, COLUMN_GRAVITY, -1.0);
		player.resetFallDistance();
		Input input = player.getLastClientInput();
		boolean up = input.jump() && !input.shift();
		boolean down = input.shift() && !input.jump();
		if (player.onGround() && !up && !down) {
			// Standing on something in the column: they walk as usual.
			ride.rise = 0.0;
			return;
		}
		double wanted = up ? ride.speed : down ? -ride.speed : 0.0;
		double change = (wanted - ride.rise) * (wanted == 0.0 ? RIDE_EASE : RIDE_START);
		change = Math.copySign(Math.min(Math.max(Math.abs(change), RIDE_LEAST), Math.abs(wanted - ride.rise)), change);
		ride.rise += change;
		double feet = player.getY();
		ServerLevel level = (ServerLevel) player.level();
		if (ride.rise > 0.0) {
			// Past each block to the next one up, and at the last clear of its top, so they can walk off onto a floor level with it.
			double left = pair.upper().getY() + 1.0 + OVER_TOP - feet;
			if (left < SLOWING && next(level, pair.upper(), 1) == null) {
				ride.rise = Math.min(ride.rise, arrive(left));
			}
		} else if (ride.rise < 0.0) {
			// The same down; at the last, out of the bottom of the column if that's what they want and there's a floor near under it.
			// Over a drop they're held where they can step off, level with the block, as they couldn't ride back up from below.
			double left = feet - pair.lower().getY();
			if (left < SLOWING + 1.0 + OVER_TOP && next(level, pair.lower(), -1) == null) {
				if (drops(player, pair.lower())) {
					ride.rise = -Math.min(-ride.rise, arrive(left - 1.0 - OVER_TOP));
				} else if (!down && left < SLOWING) {
					ride.rise = -Math.min(-ride.rise, arrive(left));
				}
			}
		}
		// Sideways too the speed is worked towards, not added to: what their client last said is out of date by their connection's delay.
		Vec3 steer = steer(player, input);
		push(player, new Vec3(motion.x + (steer.x - motion.x) * STEER_EASE, ride.rise, motion.z + (steer.z - motion.z) * STEER_EASE));
	}

	/** Share of what's left to go each tick when slowing to a stop at the end of a column, and how far off that starts. */
	private static final double ARRIVE = 0.22;
	/** How far over the top of the last block riders are carried. */
	private static final double OVER_TOP = 0.6;
	private static final double SLOWING = 1.6 / ARRIVE;

	/**
	 * The fastest to go with this far left to where they stop. Easing in, as where they are is only what their client last
	 * said: at full speed they'd be past it, out of the column, before that was known, and fall back in.
	 */
	private static double arrive(double left) {
		return Math.max(0.0, left) * ARRIVE;
	}

	/** Whether it's further than a safe fall from a column's last block to whatever is under the player. */
	private static boolean drops(ServerPlayer player, BlockPos lower) {
		BlockPos feet = player.blockPosition();
		for (int down = 1; down <= SAFE_DROP + 1; down++) {
			BlockPos pos = feet.atY(lower.getY() - down);
			if (!player.level().getBlockState(pos).getCollisionShape(player.level(), pos).isEmpty()) {
				return false;
			}
		}
		return true;
	}

	private static final int SAFE_DROP = 3;
	/** Riders going at least this fast are carried past a ladder; slower ones can take hold of it. */
	private static final double PASSING = 0.3;

	/** Which way the movement keys point, for where they're looking, at the speed riders steer; nothing with none held. */
	private static Vec3 steer(ServerPlayer player, Input input) {
		double ahead = (input.forward() ? 1.0 : 0.0) - (input.backward() ? 1.0 : 0.0);
		double left = (input.left() ? 1.0 : 0.0) - (input.right() ? 1.0 : 0.0);
		double length = Math.hypot(ahead, left);
		if (length == 0.0) {
			return Vec3.ZERO;
		}
		double yaw = Math.toRadians(player.getYRot());
		double x = -Math.sin(yaw) * ahead + Math.cos(yaw) * left;
		double z = Math.cos(yaw) * ahead + Math.sin(yaw) * left;
		return new Vec3(x * STEER / length, 0.0, z * STEER / length);
	}

	/** How near a column players see its wind from, and ticks between gusts. */
	private static final double WIND_NEAR = 28.0;
	private static final int WIND_EVERY = 4;

	/**
	 * The wind in the part of a column between a block and the next one below it: wisps rising through everywhere it carries
	 * people, for players near it. Called every tick for each column block in loaded chunks.
	 */
	static void wind(ServerLevel level, BlockPos upper) {
		if (Math.floorMod(level.getGameTime() + upper.getY() * 7L + upper.getX(), WIND_EVERY) != 0) {
			return;
		}
		List<ServerPlayer> near = null;
		for (ServerPlayer player : level.players()) {
			double dx = player.getX() - upper.getX() - 0.5;
			double dz = player.getZ() - upper.getZ() - 0.5;
			double dy = Math.max(0.0, Math.max(player.getY() - upper.getY() - 1.0, upper.getY() - COLUMN_SPAN - player.getY()));
			if (dx * dx + dy * dy + dz * dz < WIND_NEAR * WIND_NEAR) {
				if (near == null) {
					near = new ArrayList<>();
				}
				near.add(player);
			}
		}
		if (near == null) {
			return;
		}
		BlockPos lower = next(level, upper, -1);
		if (lower == null) {
			return;
		}
		int span = upper.getY() - lower.getY();
		var random = level.getRandom();
		int wisps = 1 + span / 6;
		for (int i = 0; i < wisps; i++) {
			double x = lower.getX() - 1.0 + random.nextDouble() * 3.0;
			double y = lower.getY() + random.nextDouble() * span;
			double z = lower.getZ() - 1.0 + random.nextDouble() * 3.0;
			boolean gust = random.nextInt(4) == 0;
			for (ServerPlayer player : near) {
				if (gust) {
					level.sendParticles(player, ParticleTypes.SMALL_GUST, false, false, x, y, z, 1, 0.0, 0.0, 0.0, 0.0);
				} else {
					// None, with a speed: one particle going that way.
					level.sendParticles(player, ParticleTypes.CLOUD, false, false, x, y, z, 0, 0.0, 1.0, 0.0, 0.22);
				}
			}
		}
	}

	/** The next column block joined on above (1) or below (-1) one, or null. */
	private static BlockPos next(ServerLevel level, BlockPos block, int way) {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int dy = 1; dy <= COLUMN_SPAN; dy++) {
			for (int dx = -1; dx <= 1; dx++) {
				for (int dz = -1; dz <= 1; dz++) {
					if (level.getBlockState(pos.set(block.getX() + dx, block.getY() + way * dy, block.getZ() + dz)).is(DeepContent.UPDRAFT_COLUMN)) {
						return pos.immutable();
					}
				}
			}
		}
		return null;
	}

	/**
	 * The joined pair of column blocks the player is riding: among column blocks within one
	 * block sideways of the player's column, the highest at or below their feet and the lowest
	 * above, if those are at most {@link #COLUMN_SPAN} apart and within one block sideways of
	 * each other. Standing at the top of a chain, or held just over it, still counts.
	 */
	private static Pair pairAt(ServerPlayer player) {
		ServerLevel level = (ServerLevel) player.level();
		BlockPos feet = player.blockPosition();
		if (!columnsNear(level, feet)) {
			return null;
		}
		List<BlockPos> blocks = new ArrayList<>();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int dy = -COLUMN_SPAN - 1; dy <= COLUMN_SPAN; dy++) {
			int y = feet.getY() + dy;
			if (y < level.getMinY() || y > level.getMaxY()) {
				continue;
			}
			for (int dx = -1; dx <= 1; dx++) {
				for (int dz = -1; dz <= 1; dz++) {
					pos.set(feet.getX() + dx, y, feet.getZ() + dz);
					if (level.getBlockState(pos).is(DeepContent.UPDRAFT_COLUMN)) {
						blocks.add(pos.immutable());
					}
				}
			}
		}
		if (blocks.size() < 2) {
			return null;
		}
		double y = player.getY();
		BlockPos below = null;
		BlockPos above = null;
		for (BlockPos block : blocks) {
			if (block.getY() <= y && (below == null || block.getY() > below.getY())) {
				below = block;
			}
			if (block.getY() > y && (above == null || block.getY() < above.getY())) {
				above = block;
			}
		}
		if (below != null && above != null && joined(below, above)) {
			return new Pair(below, above);
		}
		// At the top of a chain: the top block and the one under it.
		if (below != null && y <= below.getY() + 1.0 + OVER_TOP + 0.3) {
			BlockPos under = null;
			for (BlockPos block : blocks) {
				if (block.getY() < below.getY() && (under == null || block.getY() > under.getY())) {
					under = block;
				}
			}
			if (under != null && joined(under, below)) {
				return new Pair(under, below);
			}
		}
		return null;
	}

	/** Whether any chunk section the search would look in has a column block at all: nearly always not, and quick to tell. */
	private static boolean columnsNear(ServerLevel level, BlockPos feet) {
		int minY = SectionPos.blockToSectionCoord(Math.max(level.getMinY(), feet.getY() - COLUMN_SPAN - 1));
		int maxY = SectionPos.blockToSectionCoord(Math.min(level.getMaxY(), feet.getY() + COLUMN_SPAN));
		for (int cx = SectionPos.blockToSectionCoord(feet.getX() - 1); cx <= SectionPos.blockToSectionCoord(feet.getX() + 1); cx++) {
			for (int cz = SectionPos.blockToSectionCoord(feet.getZ() - 1); cz <= SectionPos.blockToSectionCoord(feet.getZ() + 1); cz++) {
				LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
				if (chunk == null) {
					continue;
				}
				for (int y = minY; y <= maxY; y++) {
					if (chunk.getSection(chunk.getSectionIndexFromSectionY(y)).maybeHas(state -> state.is(DeepContent.UPDRAFT_COLUMN))) {
						return true;
					}
				}
			}
		}
		return false;
	}

	private static boolean joined(BlockPos lower, BlockPos upper) {
		int span = upper.getY() - lower.getY();
		return span > 0 && span <= COLUMN_SPAN && Math.abs(upper.getX() - lower.getX()) <= 1 && Math.abs(upper.getZ() - lower.getZ()) <= 1;
	}
}
