package dev.deepworld.mixin;

import dev.deepworld.worldgen.StoppedTimeFeature;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The mobs frozen in a stopped-time cavern (tagged {@link StoppedTimeFeature#FROZEN}): nothing hurts them (so they
 * never die or drop anything), they can't be pushed, and right-clicking them does nothing (no trading, no head shake,
 * no leads or name tags). The tag is saved with the entity, so it survives the copy from the shadow. Their position
 * (with whether they're on the ground) keeps being sent: a client only learns a mob is on the ground from position
 * updates, and one that never moves sends none, so a frozen chicken would flap as if falling.
 */
@Mixin(Mob.class)
public abstract class FrozenMobMixin {
	@Inject(method = "interact(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/InteractionHand;Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/InteractionResult;",
		at = @At("HEAD"), cancellable = true)
	private void deepworld$frozenInteract(Player player, InteractionHand hand, Vec3 location, CallbackInfoReturnable<InteractionResult> result) {
		if (((Mob) (Object) this).entityTags().contains(StoppedTimeFeature.FROZEN)) {
			result.setReturnValue(InteractionResult.FAIL);
		}
	}

	@Mixin(net.minecraft.world.entity.Entity.class)
	public abstract static class Tracked {
		@Inject(method = "getRequiresPrecisePosition", at = @At("HEAD"), cancellable = true)
		private void deepworld$frozenPosition(CallbackInfoReturnable<Boolean> result) {
			if (((net.minecraft.world.entity.Entity) (Object) this).entityTags().contains(StoppedTimeFeature.FROZEN)) {
				result.setReturnValue(true);
			}
		}
	}

	@Mixin(LivingEntity.class)
	public abstract static class Living {
		@Inject(method = "isInvulnerableTo", at = @At("HEAD"), cancellable = true)
		private void deepworld$frozenInvulnerable(ServerLevel level, DamageSource source, CallbackInfoReturnable<Boolean> result) {
			if (((LivingEntity) (Object) this).entityTags().contains(StoppedTimeFeature.FROZEN)) {
				result.setReturnValue(true);
			}
		}

		/** The frozen skeleton keeps aiming, its bow drawn: neither is saved with the mob, so set them again as it ticks. */
		@Inject(method = "tick", at = @At("HEAD"))
		private void deepworld$aiming(org.spongepowered.asm.mixin.injection.callback.CallbackInfo info) {
			LivingEntity self = (LivingEntity) (Object) this;
			if (!self.onGround() && !self.level().isClientSide() && self.entityTags().contains(StoppedTimeFeature.GROUNDED)) {
				self.setOnGround(true);
			}
			// A frozen chicken still counts down to laying an egg; keep it from ever getting there.
			if (self instanceof net.minecraft.world.entity.animal.chicken.Chicken chicken && chicken.eggTime < 6000
				&& self.entityTags().contains(StoppedTimeFeature.FROZEN)) {
				chicken.eggTime = 12000;
			}
			if (self instanceof Mob mob && !self.level().isClientSide() && self.entityTags().contains(StoppedTimeFeature.AIMING)) {
				if (!mob.isAggressive()) {
					mob.setAggressive(true);
				}
				if (!self.isUsingItem() && !self.getMainHandItem().isEmpty()) {
					self.startUsingItem(InteractionHand.MAIN_HAND);
				}
			}
		}

		@Inject(method = "isPushable", at = @At("HEAD"), cancellable = true)
		private void deepworld$frozenPushable(CallbackInfoReturnable<Boolean> result) {
			if (((LivingEntity) (Object) this).entityTags().contains(StoppedTimeFeature.FROZEN)) {
				result.setReturnValue(false);
			}
		}
	}
}
