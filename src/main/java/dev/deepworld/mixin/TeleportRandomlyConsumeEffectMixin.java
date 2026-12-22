package dev.deepworld.mixin;

import dev.deepworld.world.DeepWorldRules;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.consume_effects.TeleportRandomlyConsumeEffect;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(TeleportRandomlyConsumeEffect.class)
public abstract class TeleportRandomlyConsumeEffectMixin {
	@Redirect(
		method = "apply",
		at = @At(value = "INVOKE", target = "Ljava/lang/Math;clamp(DDD)D")
	)
	private double deepworld$clampRandomTeleportY(
		double value,
		double min,
		double max,
		Level level,
		ItemStack stack,
		LivingEntity user
	) {
		double clampedMin = Math.max(min, DeepWorldRules.interactionMinY(level));
		return Math.clamp(value, clampedMin, max);
	}
}
