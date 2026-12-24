package dev.deepworld.mixin.compat;

import dev.deepworld.content.DisplayedBlock;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ServerReplay (3.7.0) writes everything a player can see when a recording starts and every five minutes (Flashback
 * jumps to these), but knows nothing of Polymer's displays: columns and cushions would show as their stand-in
 * blocks. Adds them. In a mixin config of its own that isn't required, so another version of the recorder, or none,
 * is no trouble.
 */
@Pseudo
@Mixin(targets = "net.casual.arcade.replay.recorder.player.ReplayPlayerRecorder")
public abstract class ReplayPlayerRecorderMixin {
	@Shadow
	public abstract ServerPlayer getPlayerOrThrow();

	/** Lets Polymer turn the packet into what the player gets, then records it. */
	@Shadow
	public abstract void sendChunkPacket(Packet<?> packet);

	@Inject(method = "sendChunksAndEntities", at = @At("TAIL"))
	private void deepworld$recordDisplays(CallbackInfo ci) {
		DisplayedBlock.resendDisplays(this.getPlayerOrThrow(), this::sendChunkPacket);
	}
}
