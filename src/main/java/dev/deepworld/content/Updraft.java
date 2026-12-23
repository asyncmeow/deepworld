package dev.deepworld.content;

import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CopperBulbBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.entity.Pose;
import net.minecraft.core.Direction;
import dev.deepworld.DeepWorld;
import net.minecraft.core.BlockPos;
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

	private static void gravity(ServerPlayer player, Identifier id, double change) {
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
				stopPull(player);
				gravity(player, GLIDE_GRAVITY, 0.0);
				gravity(player, COLUMN_GRAVITY, 0.0);
				RIDING.remove(player.getUUID());
				continue;
			}
			pull(player);
			glide(player);
			ride(player);
		}
	}

	public static void onLeave(ServerPlayer player) {
		RIDING.remove(player.getUUID());
		PULLS.remove(player.getUUID());
		FAST_UNTIL.remove(player.getUUID());
	}

	// Grappling hook ----------------------------------------------------------------------------

	/** A pull under way, for as long as the hook is held, or all the way if it was only clicked: where to, ticks so far, and the closest they've come and when. */
	private static final class Pull {
		private final Vec3 to;
		/** Out from the face they hooked. */
		private final Direction out;
		/** For a ledge: where to stand on it, and when they got up level with it ({@link #SETTLE} ticks to get there). */
		private final Vec3 stand;
		private int upAt = -1;
		private int ticks;
		private double closest = Double.MAX_VALUE;
		private int closestAt;
		/** Where they hang once there's no further to go, or null. */
		private Vec3 hang;
		/** Server tick it began on, whether they let go so soon that it was a click, and whether they were already sneaking. */
		private final int began;
		private boolean clicked;
		private boolean sneaking;
		/** When it was last carried on, in real time (ns). */
		private long steppedAt;

		private Pull(ServerPlayer player, Vec3 to, Direction out, Vec3 stand) {
			this.began = player.level().getServer().getTickCount();
			this.sneaking = player.getLastClientInput().shift();
			this.to = to;
			this.out = out;
			this.stand = stand;
		}
	}

	private static final Map<UUID, Pull> PULLS = new HashMap<>();
	/** Server tick until which a player is let off the game's speed check (they're moving as fast as we send them). */
	private static final Map<UUID, Integer> FAST_UNTIL = new HashMap<>();
	private static final Identifier HANG_GRAVITY = DeepWorld.id("hook_hang");
	private static final double PULL_SPEED = 2.2;
	/** Close enough to hang, and the longest a pull goes on trying (64 blocks take about 35 ticks). */
	private static final double PULL_NEAR = 0.5;
	private static final int PULL_TICKS = 80;
	/** Hang after this many ticks without getting closer (something's in the way); allows for a slow connection. */
	private static final int PULL_STUCK = 12;
	/** The same for a clicked pull, which has nothing to hold on for, once it's well under way. */
	private static final int CLICK_STUCK = 5;
	/** A pull to a floor is over once they stand on something this near the spot. */
	private static final double LANDED = 2.5;
	/** Gliding, the line lets go this far out, at full speed, and turns them to fly on. */
	private static final double GLIDE_PAST = 7.0;
	/** Ticks closer together than this are the server catching up after a stall; a gap longer than this was a stall (ns). */
	private static final long CATCHING_UP = 20_000_000L;
	private static final long STALLED = 250_000_000L;
	/** Let go of within this many ticks, the hook was clicked, not held. */
	private static final int CLICK = 5;
	/** After a pull, how long the glider doesn't nudge, and how long the speed check stays off, in ticks. */
	private static final int NO_NUDGE = 15;
	private static final int FAST_TICKS = 40;
	/** The glider adds no more speed than this (blocks a tick). */
	private static final double GLIDE_FASTEST = 1.7;

	/** How far over the block hooked a ledge's top can be. */
	private static final int LEDGE_UP = 2;
	private static final int SETTLE = 16;

	/** Starts pulling a player to what they hooked, all the way (and up onto it, if it's a ledge): replaces a pull under way. */
	public static void reel(ServerPlayer player, BlockHitResult hit) {
		stopPull(player);
		Pull pull = ledge(player, hit);
		if (pull == null) {
			Direction out = hit.getDirection();
			// Their eyes end up just off the face, so there's room for the rest of them; on a floor, their feet do.
			double off = out == Direction.UP ? player.getEyeHeight() + 0.1 : 0.35;
			pull = new Pull(player, hit.getLocation().add(out.getStepX() * off, out.getStepY() * off, out.getStepZ() * off), out, null);
		}
		PULLS.put(player.getUUID(), pull);
	}

	/** Lets go of a clicked pull (they clicked again, at nothing in reach). */
	static void letGo(ServerPlayer player) {
		stopPull(player);
	}

	private static void stopPull(ServerPlayer player) {
		PULLS.remove(player.getUUID());
		gravity(player, HANG_GRAVITY, 0.0);
	}

	/**
	 * If there's room to stand on top of what was hooked, a pull to just off its edge with the player's feet above the top,
	 * to step onto it from there. Null if there's no such edge.
	 */
	private static Pull ledge(ServerPlayer player, BlockHitResult hit) {
		Direction out = hit.getDirection();
		BlockPos block = hit.getBlockPos();
		if (out == Direction.UP) {
			return null;
		}
		if (out == Direction.DOWN) {
			// Its underside: the edge on the player's side, if they aren't under it themselves.
			Vec3 from = player.position().subtract(Vec3.atCenterOf(block));
			out = Direction.getApproximateNearest(from.x, 0.0, from.z);
			if (from.x * out.getStepX() + from.z * out.getStepZ() < 1.0) {
				return null;
			}
		}
		for (int up = 0; up <= LEDGE_UP; up++) {
			BlockPos on = block.above(up);
			VoxelShape shape = player.level().getBlockState(on).getCollisionShape(player.level(), on);
			if (shape.isEmpty()) {
				return null;
			}
			double top = on.getY() + shape.max(Direction.Axis.Y);
			Vec3 feet = new Vec3(on.getX() + 0.5 + out.getStepX() * 0.95, top + 0.3, on.getZ() + 0.5 + out.getStepZ() * 0.95);
			Vec3 stand = new Vec3(on.getX() + 0.5, top + 0.01, on.getZ() + 0.5);
			if (fits(player, stand) && fits(player, feet)) {
				return new Pull(player, feet.add(0.0, player.getEyeHeight(), 0.0), out, stand);
			}
		}
		return null;
	}

	private static boolean fits(ServerPlayer player, Vec3 feet) {
		return player.level().noCollision(player, player.getDimensions(Pose.STANDING).makeBoundingBox(feet));
	}

	/**
	 * Carries on a player's pull while they hold the hook; letting go leaves them their speed. If they only clicked, it goes
	 * on by itself until they're there, sneak, or click again. Their speed is set outright
	 * each tick rather than added to what their client last said, which is out of date by their connection's delay.
	 */
	private static void pull(ServerPlayer player) {
		Pull pull = PULLS.get(player.getUUID());
		if (pull == null) {
			return;
		}
		FAST_UNTIL.put(player.getUUID(), player.level().getServer().getTickCount() + FAST_TICKS);
		if (player.isDeadOrDying() || player.isPassenger()) {
			stopPull(player);
			return;
		}
		boolean sneak = player.getLastClientInput().shift();
		if (!pull.clicked && !(player.isUsingItem() && player.getUseItem().is(DeepContent.GRAPPLING_HOOK))) {
			pull.clicked = player.level().getServer().getTickCount() - pull.began <= CLICK;
			if (!pull.clicked) {
				stopPull(player);
				return;
			}
		}
		if (pull.clicked && sneak && !pull.sneaking) {
			stopPull(player);
			return;
		}
		pull.sneaking = sneak;
		player.resetFallDistance();
		long now = System.nanoTime();
		long since = pull.steppedAt == 0L ? 0L : now - pull.steppedAt;
		if (pull.steppedAt != 0L && since < CATCHING_UP) {
			// Their client hasn't had time to answer the last step, so it can't be judged stuck by this one.
			return;
		}
		pull.steppedAt = now;
		if (pull.hang != null) {
			hang(player, pull);
			return;
		}
		Vec3 to = pull.to.subtract(player.getEyePosition());
		double distance = to.length();
		// Their client flew on through a stall, maybe well past: measure from where they are now.
		if (distance < pull.closest - 0.1 || since > STALLED) {
			pull.closest = distance;
			pull.closestAt = pull.ticks;
		}
		boolean gliding = player.isFallFlying();
		if (gliding && distance < GLIDE_PAST) {
			flyOn(player, pull);
			return;
		}
		if (pull.upAt < 0 && (pull.ticks > PULL_TICKS || pull.ticks - pull.closestAt > (pull.clicked && pull.ticks > PULL_STUCK ? CLICK_STUCK : PULL_STUCK))) {
			if (gliding || pull.out == Direction.UP) {
				stopPull(player);
			} else {
				pull.hang = player.position();
				hang(player, pull);
			}
			return;
		}
		if (pull.out == Direction.UP && distance < LANDED && player.onGround() && pull.ticks > 1) {
			// Down by what they hooked, maybe slid a little past it: pulling them back would only make them hop.
			stopPull(player);
			return;
		}
		if (pull.stand != null) {
			if (pull.upAt < 0 && distance < 1.4 && player.getY() >= pull.stand.y) {
				pull.upAt = pull.ticks;
			}
			if (pull.upAt >= 0) {
				settle(player, pull);
				return;
			}
		} else if (distance < PULL_NEAR) {
			if (pull.out == Direction.UP) {
				stopPull(player);
				return;
			}
			pull.hang = player.position().add(to);
			hang(player, pull);
			return;
		}
		Vec3 along = distance < 0.01 ? Vec3.ZERO : to.scale(1.0 / distance);
		// Quick to start and, on foot, easing off at the end; with a little lift against gravity.
		double speed = Math.min(PULL_SPEED, 0.9 + pull.ticks * 0.25);
		if (!gliding) {
			speed = Math.min(speed, 0.3 + distance * 0.25);
		}
		push(player, along.scale(speed).add(0.0, 0.06, 0.0));
		pull.ticks++;
	}

	/** Holds them where the line brought them, against gravity, until they let go. If they only clicked, a small hop, and they drop. */
	private static void hang(ServerPlayer player, Pull pull) {
		if (pull.clicked) {
			stopPull(player);
			push(player, new Vec3(pull.out.getStepX() * 0.08, pull.out == Direction.DOWN ? 0.0 : 0.36, pull.out.getStepZ() * 0.08));
			return;
		}
		gravity(player, HANG_GRAVITY, -1.0);
		Vec3 back = pull.hang.subtract(player.position());
		double off = back.length();
		if (off > 0.08) {
			push(player, back.scale(Math.min(0.4, off * 0.4) / off));
		} else if (pull.ticks % 5 == 0) {
			push(player, Vec3.ZERO);
		}
		pull.ticks++;
	}

	/**
	 * The end of a pull while gliding: they keep their speed, turned the way they're looking, so the hook slings them on
	 * instead of stopping them. Over a ledge, on past its top; if they're looking at the face they hooked, along it (up, for
	 * a wall), never into it.
	 */
	private static void flyOn(ServerPlayer player, Pull pull) {
		stopPull(player);
		Vec3 look = player.getLookAngle();
		Vec3 out = new Vec3(pull.out.getStepX(), pull.out.getStepY(), pull.out.getStepZ());
		Vec3 way;
		if (pull.stand != null) {
			Vec3 level = new Vec3(look.x, 0.0, look.z);
			level = level.dot(out) < -0.2 ? level.normalize() : out.scale(-1.0);
			// Clear of the edge however far below it they still are.
			double rise = Math.max(0.0, pull.stand.y + 1.0 - player.getY());
			way = level.add(0.0, 0.35 + rise / (GLIDE_PAST * 0.6), 0.0);
		} else {
			double into = look.dot(out);
			way = into > 0.15 ? look : look.subtract(out.scale(into - 0.15));
			if (pull.out.getAxis().isHorizontal() && into <= 0.15) {
				way = way.add(0.0, 0.8, 0.0);
			} else if (way.lengthSqr() < 0.1) {
				// Looking straight at a ceiling or floor: on the way they were going.
				Vec3 going = player.getKnownMovement();
				way = new Vec3(going.x, 0.0, going.z).add(out.scale(0.15));
			}
		}
		push(player, way.lengthSqr() < 1.0E-4 ? out : way.normalize().scale(PULL_SPEED));
	}

	/** Up beside a ledge: eases them over it and down onto the middle of the block, so they don't sail over a narrow one. */
	private static void settle(ServerPlayer player, Pull pull) {
		Vec3 left = pull.stand.subtract(player.position());
		double across = left.horizontalDistance();
		if (across < 0.45 && player.onGround() || pull.ticks - pull.upAt > SETTLE) {
			stopPull(player);
			return;
		}
		double speed = Math.min(0.3, across * 0.3);
		double scale = across < 0.01 ? 0.0 : speed / across;
		// Not down until they're over it.
		push(player, new Vec3(left.x * scale, across < 0.7 ? -0.2 : 0.06, left.z * scale));
		pull.ticks++;
	}

	/** Whether the game's "moved too quickly" check should let this player be: just hooked, or gliding on updraft. */
	public static boolean movesFast(ServerPlayer player) {
		Integer until = FAST_UNTIL.get(player.getUUID());
		return until != null && player.level().getServer().getTickCount() < until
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
		Integer until = FAST_UNTIL.get(player.getUUID());
		boolean pulled = until != null && player.level().getServer().getTickCount() < until - FAST_TICKS + NO_NUDGE;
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
		Pair pair = pairAt(player);
		UUID id = player.getUUID();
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
			// The same down; at the last, out of the bottom of the column, if that's what they want.
			double left = feet - pair.lower().getY();
			if (!down && left < SLOWING && next(level, pair.lower(), -1) == null) {
				ride.rise = -Math.min(-ride.rise, arrive(left));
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

	/** Gaps in columns, one block missing, whose ring of lights is flickering, by the block over them. */
	private static final Map<BlockPos, BlockPos> SPUTTERING = new HashMap<>();

	/** Where one block is missing from a column: it crackles and sparks, and the lights round it flicker, so it's noticed by those falling past. */
	private static void sputter(ServerLevel level, BlockPos upper, BlockPos gap, List<ServerPlayer> near) {
		SPUTTERING.put(upper.immutable(), gap);
		var random = level.getRandom();
		ring(level, gap, FLICKER);
		boolean burst = random.nextInt(3) == 0;
		for (ServerPlayer player : near) {
			level.sendParticles(player, ParticleTypes.ELECTRIC_SPARK, true, false, gap.getX() + 0.5, gap.getY() + 0.5, gap.getZ() + 0.5, burst ? 30 : 6, 0.6, 0.6, 0.6, 0.4);
		}
		if (burst) {
			level.playSound(null, gap, SoundEvents.COPPER_BULB_TURN_ON, SoundSource.BLOCKS, 0.7F, 0.5F + random.nextFloat() * 0.4F);
		}
	}

	/** The share of a broken ring's lights lit at any moment. */
	private static final float FLICKER = 0.4F;

	/** Lights this share of the copper bulbs of a lift's ring round a column block's place, picked anew each time. */
	private static void ring(ServerLevel level, BlockPos middle, float share) {
		for (int dx = -2; dx <= 2; dx++) {
			for (int dz = -2; dz <= 2; dz++) {
				BlockPos pos = middle.offset(dx, 0, dz);
				if (Math.max(Math.abs(dx), Math.abs(dz)) == 2 && level.isLoaded(pos)) {
					BlockState state = level.getBlockState(pos);
					boolean lit = level.getRandom().nextFloat() < share;
					if (state.is(Blocks.COPPER_BULB.waxed().exposed()) && !state.getValue(CopperBulbBlock.POWERED) && state.getValue(CopperBulbBlock.LIT) != lit) {
						level.setBlock(pos, state.setValue(CopperBulbBlock.LIT, lit), Block.UPDATE_CLIENTS);
					}
				}
			}
		}
	}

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
			for (int down = COLUMN_SPAN + 1; down <= 2 * COLUMN_SPAN; down++) {
				if (level.getBlockState(upper.below(down)).is(DeepContent.UPDRAFT_COLUMN)) {
					sputter(level, upper, upper.below(down / 2), near);
					break;
				}
			}
			return;
		}
		BlockPos mended = SPUTTERING.remove(upper);
		if (mended != null) {
			ring(level, mended, 1.0F);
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

	private static boolean joined(BlockPos lower, BlockPos upper) {
		int span = upper.getY() - lower.getY();
		return span > 0 && span <= COLUMN_SPAN && Math.abs(upper.getX() - lower.getX()) <= 1 && Math.abs(upper.getZ() - lower.getZ()) <= 1;
	}
}
