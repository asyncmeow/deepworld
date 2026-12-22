package dev.deepworld.worldgen.source;

import dev.deepworld.mixin.PersistentEntitySectionManagerAccessor;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.entity.EntitySection;
import net.minecraft.world.level.entity.EntitySectionStorage;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.ticks.LevelChunkTicks;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** A source chunk that is loaded in its level. */
public record LoadedSourceChunk(LevelChunk chunk) implements SourceChunk {
	@Override
	public ChunkPos pos() {
		return this.chunk.getPos();
	}

	@Override
	public LevelChunkSection section(int sectionY) {
		int index = this.chunk.getSectionIndexFromSectionY(sectionY);
		return index < 0 || index >= this.chunk.getSections().length ? null : this.chunk.getSection(index);
	}

	@Override
	public Map<BlockPos, CompoundTag> blockEntities(int sectionY) {
		Map<BlockPos, CompoundTag> result = new HashMap<>();
		for (BlockPos pos : this.chunk.getBlockEntitiesPos()) {
			if (SectionPos.blockToSectionCoord(pos.getY()) != sectionY) {
				continue;
			}
			BlockEntity blockEntity = this.chunk.getBlockEntity(pos);
			if (blockEntity != null) {
				result.put(pos, blockEntity.saveWithFullMetadata(this.chunk.getLevel().registryAccess()));
			}
		}
		return result;
	}

	@Override
	public void scheduleTicks(int sectionY, LevelChunk target, long gameTime) {
		if (this.chunk.getBlockTicks() instanceof LevelChunkTicks<Block> blockTicks) {
			blockTicks.getAll()
				.filter(tick -> SectionPos.blockToSectionCoord(tick.pos().getY()) == sectionY)
				.forEach(target.getBlockTicks()::schedule);
		}
		if (this.chunk.getFluidTicks() instanceof LevelChunkTicks<Fluid> fluidTicks) {
			fluidTicks.getAll()
				.filter(tick -> SectionPos.blockToSectionCoord(tick.pos().getY()) == sectionY)
				.forEach(target.getFluidTicks()::schedule);
		}
	}

	@Override
	public Map<Structure, StructureStart> starts() {
		return this.chunk.getAllStarts();
	}

	@Override
	public Map<Structure, LongSet> references() {
		return this.chunk.getAllReferences();
	}

	@Override
	public List<Entity> entities(int sectionY) {
		return inMemory((ServerLevel) this.chunk.getLevel(), this.chunk.getPos())
			.filter(entity -> SectionPos.blockToSectionCoord(entity.getBlockY()) == sectionY)
			.toList();
	}

	@Override
	public boolean entitiesReady() {
		return ((ServerLevel) this.chunk.getLevel()).areEntitiesLoaded(this.chunk.getPos().pack());
	}

	/**
	 * A chunk's entities that are in memory. Asked of the storage itself, not the level: the level leaves out chunks that
	 * have only just loaded or are about to unload.
	 */
	static Stream<Entity> inMemory(ServerLevel level, ChunkPos pos) {
		@SuppressWarnings("unchecked")
		EntitySectionStorage<Entity> storage = (EntitySectionStorage<Entity>)
			((PersistentEntitySectionManagerAccessor) level.getEntityManager()).deepworld$sectionStorage();
		return storage.getExistingSectionsInChunk(pos.pack())
			.flatMap(EntitySection::getEntities)
			.filter(entity -> !(entity instanceof ServerPlayer) && !entity.isRemoved());
	}
}
