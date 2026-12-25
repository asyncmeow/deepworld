package dev.deepworld.mixin.compat;

import dev.deepworld.content.RecorderWatchers;
import dev.deepworld.world.DeepPack;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Consumer;

/** An area recorder takes every entity without asking who may see it: leaves out the fallbacks for players without the pack. */
@Mixin(ServerEntity.class)
public abstract class ServerEntityMixin {
	@Shadow
	@Final
	private Entity entity;

	@Inject(method = "sendPairingData", at = @At("HEAD"), cancellable = true)
	private void deepworld$leaveOutFallbacks(ServerPlayer player, Consumer<Packet<ClientGamePacketListener>> out, CallbackInfo ci) {
		if (RecorderWatchers.contains(player) && this.entity.entityTags().contains(DeepPack.NO_PACK_TAG)) {
			ci.cancel();
		}
	}
}
