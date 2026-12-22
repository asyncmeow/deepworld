package dev.deepworld.world;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

/** Pre-reveal chunk data masking: clients see air below the bedrock band. */
public final class DeepPacketMask {
	private DeepPacketMask() {
	}

	public static boolean shouldMask(LevelChunk chunk) {
		return chunk.getLevel() instanceof ServerLevel level
			&& level.dimension() == Level.OVERWORLD
			&& !DeepWorldState.get(level).isRevealed();
	}

	public static LevelChunkSection sectionFor(LevelChunk chunk, int sectionIndex) {
		if (!shouldMask(chunk)) {
			return chunk.getSection(sectionIndex);
		}
		int sectionY = chunk.getSectionYFromSectionIndex(sectionIndex);
		if (sectionY <= -5) {
			return new LevelChunkSection(chunk.getLevel().palettedContainerFactory());
		}
		return chunk.getSection(sectionIndex);
	}

	public static int serializedSize(LevelChunk chunk, int sectionIndex) {
		return sectionFor(chunk, sectionIndex).getSerializedSize();
	}
}
