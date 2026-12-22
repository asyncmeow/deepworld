package dev.deepworld.mixin;

import dev.deepworld.content.Updraft;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The grappling hook and the glider move players about 2 blocks a tick. When the server hitches, several of their moves
 * arrive in one tick, which the "moved too quickly" check takes for cheating and puts them back.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerGamePacketListenerImplMixin {
	@Shadow
	public ServerPlayer player;

	@Inject(method = "shouldCheckPlayerMovement", at = @At("HEAD"), cancellable = true)
	private void deepworld$letFastPlayersBe(boolean gliding, CallbackInfoReturnable<Boolean> cir) {
		if (Updraft.movesFast(this.player)) {
			cir.setReturnValue(false);
		}
	}
}
