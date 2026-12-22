package dev.deepworld.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Structures placed into already-loaded chunks (the first-hole mineshaft, anchored villages,
 * the Other Hole) ask the chunk to fix fence, rail and wall shapes later ("post-processing"),
 * which only proto-chunks support; loaded chunks log a warning per block. In a loaded chunk
 * {@code Level#setBlock} already updates neighbour shapes, so there's nothing to do: ignore
 * the request quietly.
 */
@Mixin(LevelChunk.class)
public abstract class LevelChunkMixin extends net.minecraft.world.level.chunk.ChunkAccess {
	private LevelChunkMixin() {
		super(null, null, null, null, 0L, null, null);
	}

	@Override
	public void markPosForPostProcessing(BlockPos blockPos) {
	}
}
