package dev.deepworld.mixin.compat;

import dev.deepworld.content.RecorderWatchers;
import dev.deepworld.world.DeepPack;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * ServerReplay's area recordings (3.7.0; one file of everyone in a square of chunks) are made for a stand-in player, which had
 * neither our pack nor Polymer's displays. It gets both here ({@link RejoinedReplayPlayerMixin} puts the pack in the file).
 */
@Pseudo
@Mixin(targets = "net.casual.arcade.replay.recorder.chunk.ReplayChunkRecorder")
public abstract class ReplayChunkRecorderMixin {
	@Shadow
	@Final
	private LongOpenHashSet sentChunks;

	@Shadow
	public abstract ServerPlayer getDummyPlayer();

	@Shadow
	public abstract net.fabricmc.fabric.api.networking.v1.context.PacketContextProvider getPacketContextProvider();

	@Unique
	private boolean deepworld$quiet;

	@Inject(method = "initialize", at = @At("HEAD"))
	private void deepworld$start(CallbackInfoReturnable<Boolean> cir) {
		// Told of a pack, Polymer sends the inventory and the chunks again: too early here (the recorder throws), and all of it follows anyway.
		this.deepworld$quiet = true;
		try {
			DeepPack.giveTo(this.getDummyPlayer(), (net.minecraft.network.Connection) this.getPacketContextProvider());
		} finally {
			this.deepworld$quiet = false;
		}
		RecorderWatchers.add(this.getDummyPlayer(), this.sentChunks::contains);
	}

	@Inject(method = "record", at = @At("HEAD"), cancellable = true)
	private void deepworld$ignoreEarly(Packet<?> packet, CallbackInfo ci) {
		if (this.deepworld$quiet) {
			ci.cancel();
		}
	}

	@Inject(method = "onChunkSent", at = @At("TAIL"))
	private void deepworld$recordDisplays(LevelChunk chunk, CallbackInfo ci) {
		RecorderWatchers.onChunkGiven(this.getDummyPlayer(), chunk);
	}

	@Inject(method = "onClosing", at = @At("HEAD"))
	private void deepworld$stop(CallbackInfo ci) {
		RecorderWatchers.remove(this.getDummyPlayer());
	}
}
