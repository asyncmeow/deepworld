package dev.deepworld.mixin;

import dev.deepworld.world.DeepShifts;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.attribute.EnvironmentAttributeSystem;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Villagers in the deep go by their shift's clock ({@link DeepShifts}), looked at as often as the game looks at the schedule. */
@Mixin(Brain.class)
public abstract class VillagerShiftMixin implements DeepShifts.Owned {
	@Shadow
	private EnvironmentAttribute<Activity> schedule;
	@Shadow
	private long lastScheduleUpdate;
	@Unique
	private Villager deepworld$villager;

	@Shadow
	public abstract boolean isActive(Activity activity);

	@Shadow
	public abstract void setActiveActivityIfPossible(Activity activity);

	@Override
	public void deepworld$own(Villager villager) {
		this.deepworld$villager = villager;
	}

	@Inject(method = "updateActivityFromSchedule", at = @At("HEAD"), cancellable = true)
	private void deepworld$shift(EnvironmentAttributeSystem attributes, long time, Vec3 position, CallbackInfo info) {
		if (this.deepworld$villager == null || this.schedule == null || time - this.lastScheduleUpdate <= 20L) {
			return;
		}
		Activity activity = DeepShifts.activity(this.deepworld$villager, this.schedule);
		if (activity == null) {
			return;
		}
		this.lastScheduleUpdate = time;
		if (!this.isActive(activity)) {
			this.setActiveActivityIfPossible(activity);
		}
		info.cancel();
	}

	/** Tells a villager's brain whose it is. */
	@Mixin(Villager.class)
	public abstract static class Owner {
		@Inject(method = "registerBrainGoals", at = @At("HEAD"))
		private void deepworld$own(Brain<Villager> brain, CallbackInfo info) {
			((DeepShifts.Owned) brain).deepworld$own((Villager) (Object) this);
		}
	}
}
