package dev.deepworld.mixin;

import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Keep the login brand indistinguishable from a vanilla server. */
@Mixin(MinecraftServer.class)
public abstract class MinecraftServerMixin {
	@Inject(method = "getServerModName", at = @At("HEAD"), cancellable = true)
	private void deepworld$useVanillaBrand(CallbackInfoReturnable<String> cir) {
		cir.setReturnValue(MinecraftServer.VANILLA_BRAND);
	}
}
