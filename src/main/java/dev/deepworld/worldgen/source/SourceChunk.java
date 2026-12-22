package dev.deepworld.worldgen.source;

import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;

import java.util.List;
import java.util.Map;

/**
 * A chunk the fill copies from: either a loaded chunk ({@link LoadedSourceChunk}) or one read
 * straight from the shadow dimension's files without loading it into the world
 * ({@link FileSourceChunk}). Loading full-height shadow chunks into the world kept over a
 * thousand of them (with their partly loaded neighbours) in memory around a dig.
 */
public interface SourceChunk {
	ChunkPos pos();

	/** The section at this section Y, or null if there is none. */
	LevelChunkSection section(int sectionY);

	/** Block entities in the section, saved with full metadata, by position. */
	Map<BlockPos, CompoundTag> blockEntities(int sectionY);

	/** Schedules this chunk's pending block and fluid ticks in the section onto the target. */
	void scheduleTicks(int sectionY, LevelChunk target, long gameTime);

	Map<Structure, StructureStart> starts();

	Map<Structure, LongSet> references();

	/** Entities (belonging to the source level, not added to any world) in the section. */
	List<Entity> entities(int sectionY);

	/** Whether {@link #entities} has them all: a chunk's entities load a little after its blocks. */
	default boolean entitiesReady() {
		return true;
	}
}
