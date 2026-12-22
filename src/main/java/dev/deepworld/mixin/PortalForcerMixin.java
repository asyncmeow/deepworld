package dev.deepworld.mixin;

import dev.deepworld.world.DeepWorldRules;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.portal.PortalForcer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;

@Mixin(PortalForcer.class)
public abstract class PortalForcerMixin {
	@Shadow
	private ServerLevel level;

	@Redirect(
		method = "createPortal",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;getMinY()I")
	)
	private int deepworld$clampPortalSearchMinY(ServerLevel level) {
		return DeepWorldRules.interactionMinY(level);
	}

	@Inject(method = "findClosestPortalPosition", at = @At("RETURN"), cancellable = true)
	private void deepworld$ignorePortalsBelowInteractionRange(
		BlockPos approximateExitPos,
		boolean toNether,
		WorldBorder worldBorder,
		CallbackInfoReturnable<Optional<BlockPos>> cir
	) {
		int minY = DeepWorldRules.interactionMinY(this.level);
		cir.getReturnValue().ifPresent(pos -> {
			if (pos.getY() < minY) {
				cir.setReturnValue(Optional.empty());
			}
		});
	}
}
