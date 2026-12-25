package dev.deepworld.worldgen;

import dev.deepworld.DeepWorld;
import dev.deepworld.world.DeepWorldState;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.level.Level;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * The Last Village's block of rock can swallow part of a cave village that was there before its hole ({@link LastVillage}).
 * Its people are moved to the nearest cave or street with room to walk as they start to suffocate, whenever that is: some
 * are only copied into the overworld, inside the rock, once a player comes near.
 */
public final class BuriedVillagers {
	private static final int REACH = 64;
	private static final int REACH_Y = 24;
	/** Floor blocks that have to be joined up round a spot: not a corner of a filled-in house. */
	private static final int ROOM = 80;

	/** Nowhere found: it's a big search, so not again for this long (ticks). By villager, the game time until then. */
	private static final int LOOK_AGAIN = 60;
	private static final java.util.Map<java.util.UUID, Long> NO_ROOM_UNTIL = new java.util.HashMap<>();

	private BuriedVillagers() {
	}

	public static void register() {
		ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) ->
			!(source.is(DamageTypes.IN_WALL) && entity instanceof Villager && entity.level() instanceof ServerLevel level && rescue(level, entity)));
	}

	private static boolean rescue(ServerLevel level, LivingEntity villager) {
		if (level.dimension() != Level.OVERWORLD && level.dimension() != FillManager.SHADOW_DIMENSION) {
			return false;
		}
		DeepWorldState state = DeepWorldState.get(level.getServer().overworld());
		if (!state.isLastVillagePlaced()) {
			return false;
		}
		BlockPos town = BlockPos.of(state.lastVillagePos());
		BlockPos at = villager.blockPosition();
		if (Math.abs(at.getX() - town.getX()) > LastVillage.REACH || Math.abs(at.getZ() - town.getZ()) > LastVillage.REACH
			|| at.getY() < town.getY() - 30 || at.getY() > town.getY() + 90) {
			return false;
		}
		long now = level.getGameTime();
		if (NO_ROOM_UNTIL.getOrDefault(villager.getUUID(), 0L) > now) {
			return false;
		}
		BlockPos spot = nearest(level, at);
		if (spot == null) {
			NO_ROOM_UNTIL.values().removeIf(until -> until <= now);
			NO_ROOM_UNTIL.put(villager.getUUID(), now + LOOK_AGAIN);
			return false;
		}
		villager.teleportTo(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5);
		villager.resetFallDistance();
		DeepWorld.LOGGER.info("Deep World: moved a villager out of the rock by the Last Village, from {} to {} ({})", at.toShortString(), spot.toShortString(),
			level.dimension().identifier());
		return true;
	}

	/** The nearest floor in loaded chunks with {@link #ROOM} round it, looking outwards ring by ring. */
	private static BlockPos nearest(ServerLevel level, BlockPos from) {
		LongOpenHashSet small = new LongOpenHashSet();
		for (int ring = 0; ring <= REACH; ring++) {
			BlockPos best = null;
			for (int dx = -ring; dx <= ring; dx++) {
				for (int dz = -ring; dz <= ring; dz += Math.abs(dx) == ring ? 1 : Math.max(1, ring * 2)) {
					if (level.getChunkSource().getChunkNow((from.getX() + dx) >> 4, (from.getZ() + dz) >> 4) == null) {
						continue;
					}
					for (int dy = -REACH_Y; dy <= REACH_Y; dy++) {
						BlockPos spot = from.offset(dx, dy, dz);
						if ((best == null || Math.abs(dy) < Math.abs(best.getY() - from.getY())) && !small.contains(spot.asLong())
							&& floor(level, spot) && room(level, spot, small)) {
							best = spot;
						}
					}
				}
			}
			if (best != null) {
				return best;
			}
		}
		return null;
	}

	private static boolean floor(ServerLevel level, BlockPos pos) {
		return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) != null
			&& level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)
			&& level.getBlockState(pos).getCollisionShape(level, pos).isEmpty() && level.getFluidState(pos).isEmpty()
			&& level.getBlockState(pos.above()).getCollisionShape(level, pos.above()).isEmpty();
	}

	/** Whether enough floor is joined to this one, a step up or down at a time. Floors of a place too small go into {@code small}. */
	private static boolean room(ServerLevel level, BlockPos start, LongOpenHashSet small) {
		LongOpenHashSet seen = new LongOpenHashSet();
		Deque<BlockPos> queue = new ArrayDeque<>();
		seen.add(start.asLong());
		queue.add(start);
		while (!queue.isEmpty()) {
			BlockPos at = queue.poll();
			for (Direction way : Direction.Plane.HORIZONTAL) {
				for (int step = -1; step <= 1; step++) {
					BlockPos next = at.relative(way).above(step);
					if (!seen.contains(next.asLong()) && floor(level, next)) {
						seen.add(next.asLong());
						queue.add(next);
					}
				}
			}
			if (seen.size() >= ROOM) {
				return true;
			}
		}
		small.addAll(seen);
		return false;
	}
}
