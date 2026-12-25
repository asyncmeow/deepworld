package dev.deepworld.content;

import dev.deepworld.DeepWorld;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** The grappling hook's pull: to what was hooked, onto a ledge, or slinging a glider on, and hanging there while it's held. */
final class GrapplingHook {
	private GrapplingHook() {
	}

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

		private final net.minecraft.world.level.Level level;
		/** Where they were at the last step: much further off now, they were teleported. */
		private Vec3 last;

		private Pull(ServerPlayer player, Vec3 to, Direction out, Vec3 stand) {
			this.level = player.level();
			this.last = player.position();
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
	/** Further than this between two ticks isn't the pull (a stall's worth of it at full speed is about 40). */
	private static final double TELEPORTED = 64.0;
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

	/** How far over the block hooked a ledge's top can be. */
	private static final int LEDGE_UP = 2;
	private static final int SETTLE = 16;

	/** Starts pulling a player to what they hooked, all the way (and up onto it, if it's a ledge): replaces a pull under way. */
	static void reel(ServerPlayer player, BlockHitResult hit) {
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

	static void stopPull(ServerPlayer player) {
		PULLS.remove(player.getUUID());
		Updraft.gravity(player, HANG_GRAVITY, 0.0);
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
	static void pull(ServerPlayer player) {
		Pull pull = PULLS.get(player.getUUID());
		if (pull == null) {
			return;
		}
		FAST_UNTIL.put(player.getUUID(), player.level().getServer().getTickCount() + FAST_TICKS);
		if (player.isDeadOrDying() || player.isPassenger() || player.level() != pull.level || player.position().distanceToSqr(pull.last) > TELEPORTED * TELEPORTED) {
			stopPull(player);
			return;
		}
		pull.last = player.position();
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
		Updraft.push(player, along.scale(speed).add(0.0, 0.06, 0.0));
		pull.ticks++;
	}

	/** Holds them where the line brought them, against gravity, until they let go. If they only clicked, a small hop, and they drop. */
	private static void hang(ServerPlayer player, Pull pull) {
		if (pull.clicked) {
			stopPull(player);
			Updraft.push(player, new Vec3(pull.out.getStepX() * 0.08, pull.out == Direction.DOWN ? 0.0 : 0.36, pull.out.getStepZ() * 0.08));
			return;
		}
		Updraft.gravity(player, HANG_GRAVITY, -1.0);
		Vec3 back = pull.hang.subtract(player.position());
		double off = back.length();
		if (off > 0.08) {
			Updraft.push(player, back.scale(Math.min(0.4, off * 0.4) / off));
		} else if (pull.ticks % 5 == 0) {
			Updraft.push(player, Vec3.ZERO);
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
		Updraft.push(player, way.lengthSqr() < 1.0E-4 ? out : way.normalize().scale(PULL_SPEED));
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
		Updraft.push(player, new Vec3(left.x * scale, across < 0.7 ? -0.2 : 0.06, left.z * scale));
		pull.ticks++;
	}

	/** Whether they're moving as fast as the pull sends them, or just were. */
	static boolean isFast(ServerPlayer player) {
		Integer until = FAST_UNTIL.get(player.getUUID());
		return until != null && player.level().getServer().getTickCount() < until;
	}

	/** Whether the glider should leave their speed alone still. */
	static boolean justPulled(ServerPlayer player) {
		Integer until = FAST_UNTIL.get(player.getUUID());
		return until != null && player.level().getServer().getTickCount() < until - FAST_TICKS + NO_NUDGE;
	}

	static void onLeave(ServerPlayer player) {
		PULLS.remove(player.getUUID());
		FAST_UNTIL.remove(player.getUUID());
	}
}
