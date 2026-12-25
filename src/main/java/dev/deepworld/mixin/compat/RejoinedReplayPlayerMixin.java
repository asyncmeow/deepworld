package dev.deepworld.mixin.compat;

import dev.deepworld.content.RecorderWatchers;
import dev.deepworld.world.DeepPack;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Puts our pack in an area recording, at its start and in each snapshot. (A player's recording gets the packs that player was sent.) */
@Pseudo
@Mixin(targets = "net.casual.arcade.replay.recorder.rejoin.RejoinedReplayPlayer")
public abstract class RejoinedReplayPlayerMixin {
	@Shadow
	public abstract ServerPlayer getOriginal();

	@Inject(method = "sendResourcePacks", at = @At("TAIL"))
	private void deepworld$sendPack(CallbackInfo ci) {
		if (RecorderWatchers.contains(this.getOriginal())) {
			DeepPack.record(this.getOriginal());
		}
	}
}
