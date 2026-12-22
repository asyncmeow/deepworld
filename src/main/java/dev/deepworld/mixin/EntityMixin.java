package dev.deepworld.mixin;

import dev.deepworld.world.DeepPack;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Pack-only visuals go only to players with the resource pack; their fallbacks only to the others. */
@Mixin(Entity.class)
public abstract class EntityMixin {
	@Inject(method = "broadcastToPlayer", at = @At("HEAD"), cancellable = true)
	private void deepworld$packVisibility(ServerPlayer player, CallbackInfoReturnable<Boolean> cir) {
		var tags = ((Entity) (Object) this).entityTags();
		if (tags.isEmpty()) {
			return;
		}
		if (tags.contains(DeepPack.PACK_ONLY_TAG) && !DeepPack.hasPack(player)) {
			cir.setReturnValue(false);
		} else if (tags.contains(DeepPack.NO_PACK_TAG) && DeepPack.hasPack(player)) {
			cir.setReturnValue(false);
		}
	}
}
