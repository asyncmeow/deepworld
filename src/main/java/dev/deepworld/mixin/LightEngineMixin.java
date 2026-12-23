package dev.deepworld.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LightChunk;
import net.minecraft.world.level.chunk.MissingPaletteEntryException;
import net.minecraft.world.level.lighting.LightEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Keeps the light thread from crashing the server on a block it reads just as it's written. Vanilla lets a chunk's features
 * write into a neighbour whose light is already being worked out, and nothing orders the two threads, so the new block can
 * be seen before its palette entry ("Missing Palette entry for index"). Seen once, in a world generating fast. The entry is
 * there a moment later, so it's read again; a block that's really broken still throws.
 */
@Mixin(LightEngine.class)
public abstract class LightEngineMixin {
	@Unique
	private static final int DEEPWORLD$TRIES = 1000;

	@WrapOperation(method = "getState", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/level/chunk/LightChunk;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"))
	private BlockState deepworld$readAgain(LightChunk chunk, BlockPos pos, Operation<BlockState> read) {
		for (int i = 0; i < DEEPWORLD$TRIES; i++) {
			try {
				return read.call(chunk, pos);
			} catch (MissingPaletteEntryException e) {
				Thread.yield();
			}
		}
		return read.call(chunk, pos);
	}
}
