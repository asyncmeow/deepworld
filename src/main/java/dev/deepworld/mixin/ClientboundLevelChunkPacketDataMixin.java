package dev.deepworld.mixin;

import dev.deepworld.content.TexturedBlock;
import dev.deepworld.world.DeepPacketMask;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.network.protocol.game.ClientboundLevelChunkPacketData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.HashMap;
import java.util.Map;

@Mixin(ClientboundLevelChunkPacketData.class)
public abstract class ClientboundLevelChunkPacketDataMixin {
	@Inject(method = "<init>(Lnet/minecraft/world/level/chunk/LevelChunk;)V", at = @At("RETURN"))
	private void deepworld$endPacket(LevelChunk chunk, CallbackInfo ci) {
		TexturedBlock.endChunkPacket();
	}

	@Inject(method = "calculateChunkSize", at = @At("HEAD"), cancellable = true)
	private static void deepworld$calculateMaskedSize(LevelChunk chunk, CallbackInfoReturnable<Integer> cir) {
		TexturedBlock.beginChunkPacket();
		if (!DeepPacketMask.shouldMask(chunk)) {
			return;
		}
		int total = 0;
		for (int i = 0; i < chunk.getSections().length; i++) {
			total += DeepPacketMask.serializedSize(chunk, i);
		}
		cir.setReturnValue(total);
	}

	@Inject(method = "extractChunkData", at = @At("HEAD"), cancellable = true)
	private static void deepworld$writeMaskedSections(FriendlyByteBuf buffer, LevelChunk chunk, CallbackInfo ci) {
		if (!DeepPacketMask.shouldMask(chunk)) {
			return;
		}
		for (int i = 0; i < chunk.getSections().length; i++) {
			DeepPacketMask.sectionFor(chunk, i).write(buffer);
		}
		if (buffer.writerIndex() != buffer.capacity()) {
			throw new IllegalStateException("Didn't fill masked chunk buffer: expected " + buffer.capacity() + " bytes, got " + buffer.writerIndex());
		}
		ci.cancel();
	}

	@Redirect(
		method = "<init>(Lnet/minecraft/world/level/chunk/LevelChunk;)V",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/LevelChunk;getBlockEntities()Ljava/util/Map;")
	)
	private Map<BlockPos, BlockEntity> deepworld$filterBlockEntities(LevelChunk chunk) {
		if (!DeepPacketMask.shouldMask(chunk)) {
			return chunk.getBlockEntities();
		}
		Map<BlockPos, BlockEntity> filtered = new HashMap<>();
		chunk.getBlockEntities().forEach((pos, blockEntity) -> {
			if (pos.getY() >= -64) {
				filtered.put(pos, blockEntity);
			}
		});
		return filtered;
	}
}
