package dev.deepworld.mixin;

import dev.deepworld.world.DeepWorldRules;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(LivingEntity.class)
public abstract class LivingEntityMixin {
	@Redirect(
		method = "randomTeleport(DDDZLjava/util/function/Predicate;)Z",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getMinY()I")
	)
	private int deepworld$clampRandomTeleportSearchMinY(Level level) {
		return DeepWorldRules.interactionMinY(level);
	}
}
