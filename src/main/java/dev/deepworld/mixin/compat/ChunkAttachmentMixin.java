package dev.deepworld.mixin.compat;

import dev.deepworld.content.RecorderWatchers;
import eu.pb4.polymer.virtualentity.api.attachment.ChunkAttachment;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/** Displays of blocks placed while an area is being recorded are shown to its recorder too. */
@Mixin(value = ChunkAttachment.class, remap = false)
public abstract class ChunkAttachmentMixin {
	@Inject(method = "getPlayersWatchingChunk", at = @At("RETURN"), cancellable = true)
	private static void deepworld$addRecorders(LevelChunk chunk, CallbackInfoReturnable<List<ServerPlayer>> cir) {
		cir.setReturnValue(RecorderWatchers.with(cir.getReturnValue(), chunk));
	}
}
