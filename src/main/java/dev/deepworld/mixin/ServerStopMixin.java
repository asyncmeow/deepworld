package dev.deepworld.mixin;

import net.minecraft.server.MinecraftServer;
import net.minecraft.util.Util;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Keeps stopping from hanging at "Saving worlds". Between passes over the chunks left to save the server waits for its next
 * tick, and the wait goes on for as long as the game counts a task as running. That count was once seen at -1 with nothing
 * running (what got it there isn't known), so the wait never ended. While stopping, only the clock decides.
 */
@Mixin(MinecraftServer.class)
public abstract class ServerStopMixin {
	@Shadow
	private long nextTickTimeNanos;

	@Unique
	private boolean deepworld$stopping;

	@Inject(method = "stopServer", at = @At("HEAD"))
	private void deepworld$stopping(CallbackInfo ci) {
		this.deepworld$stopping = true;
	}

	@Inject(method = "haveTime", at = @At("HEAD"), cancellable = true)
	private void deepworld$byTheClock(CallbackInfoReturnable<Boolean> cir) {
		if (this.deepworld$stopping) {
			cir.setReturnValue(Util.getNanos() < this.nextTickTimeNanos);
		}
	}
}
