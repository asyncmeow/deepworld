package dev.deepworld.mixin;

import dev.deepworld.worldgen.HoleInfo;
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Custom click events from chat ({@code /deepworld hole info}'s rows and buttons): a vanilla client sends these straight
 * to the server with no confirmation screen, but vanilla hands them on without the player, so catch ours here (after
 * the packet has moved to the server thread).
 */
@Mixin(ServerCommonPacketListenerImpl.class)
public abstract class CustomClickMixin {
	@Inject(method = "handleCustomClickAction", cancellable = true, at = @At(value = "INVOKE",
		target = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/network/PacketProcessor;)V",
		shift = At.Shift.AFTER))
	private void deepworld$click(ServerboundCustomClickActionPacket packet, CallbackInfo ci) {
		if (packet.id().equals(HoleInfo.CLICK) && (Object) this instanceof ServerGamePacketListenerImpl game) {
			HoleInfo.click(game.player, packet.payload());
			ci.cancel();
		}
	}
}
