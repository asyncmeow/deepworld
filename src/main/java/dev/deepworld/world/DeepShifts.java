package dev.deepworld.world;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.clock.ClockInstance;
import net.minecraft.world.clock.ClockManager;
import net.minecraft.world.clock.WorldClock;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.level.Level;
import net.minecraft.world.timeline.Timeline;
import net.minecraft.world.timeline.Timelines;

/**
 * Villagers in the deep can't see the sun, so they don't all rise and sleep with it: they work in shifts. Each keeps the game's own
 * daily round (work, meet, wander, sleep), on one of {@link #SHIFTS} clocks set a part of a day apart, picked by its id, so
 * there's always somebody up. Brought to the surface, they go by the sun again.
 */
public final class DeepShifts {
	private static final int SHIFTS = 3;

	/** A brain that knows its villager. */
	public interface Owned {
		void deepworld$own(Villager villager);
	}

	private DeepShifts() {
	}

	/** Which shift a villager is on, 0 (the surface's own time) and up. */
	public static int shift(Villager villager) {
		return Math.floorMod(villager.getUUID().hashCode() * 0x9E3779B9 >>> 8, SHIFTS);
	}

	/** What this villager should be doing by its shift's clock, or null if it goes by the ordinary one. */
	public static Activity activity(Villager villager, EnvironmentAttribute<Activity> schedule) {
		int shift = shift(villager);
		if (shift == 0 || !(villager.level() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD
			|| villager.getY() >= DeepWorldRules.BAND_BOTTOM) {
			return null;
		}
		Timeline timeline = level.registryAccess().lookupOrThrow(Registries.TIMELINE).getValue(Timelines.VILLAGER_SCHEDULE);
		if (timeline == null || !timeline.attributes().contains(schedule)) {
			return null;
		}
		long later = (long) timeline.periodTicks().orElse(24000) * shift / SHIFTS;
		return timeline.createTrackSampler(schedule, new Later(level.clockManager(), later)).applyTimeBased(schedule.defaultValue(), 0);
	}

	/** The world's clocks, set this much later. */
	private record Later(ClockManager clocks, long ticks) implements ClockManager {
		@Override
		public ClockInstance getInstance(Holder<WorldClock> clock) {
			ClockInstance instance = this.clocks.getInstance(clock);
			long ticks = this.ticks;
			return new ClockInstance() {
				@Override
				public long totalTicks() {
					return instance.totalTicks() + ticks;
				}

				@Override
				public float partialTick() {
					return instance.partialTick();
				}

				@Override
				public float rate() {
					return instance.rate();
				}

				@Override
				public boolean isPaused() {
					return instance.isPaused();
				}
			};
		}
	}
}
