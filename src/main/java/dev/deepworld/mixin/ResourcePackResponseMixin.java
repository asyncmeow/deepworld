package dev.deepworld.mixin;

import dev.deepworld.world.DeepPack;
import net.minecraft.network.protocol.common.ServerboundResourcePackPacket;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tells DeepPack and DeepAudio how a player's client got on with a pack (TAIL: only reached on the server thread). */
@Mixin(ServerCommonPacketListenerImpl.class)
public abstract class ResourcePackResponseMixin {
	@Inject(method = "handleResourcePackResponse", at = @At("TAIL"))
	private void deepworld$packResponse(ServerboundResourcePackPacket packet, CallbackInfo ci) {
		if ((Object) this instanceof ServerGamePacketListenerImpl game) {
			DeepPack.onResponse(game.player, packet);
			dev.deepworld.audio.DeepAudio.onResponse(game.player, packet);
		}
	}
}
