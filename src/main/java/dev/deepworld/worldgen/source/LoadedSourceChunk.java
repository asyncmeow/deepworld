package dev.deepworld.worldgen.source;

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
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.ticks.LevelChunkTicks;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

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
		ServerLevel level = (ServerLevel) this.chunk.getLevel();
		ChunkPos pos = this.chunk.getPos();
		int minY = SectionPos.sectionToBlockCoord(sectionY);
		AABB box = new AABB(pos.getMinBlockX(), minY, pos.getMinBlockZ(), pos.getMaxBlockX() + 1, minY + 16, pos.getMaxBlockZ() + 1);
		return level.getEntitiesOfClass(Entity.class, box, entity -> !(entity instanceof ServerPlayer) && entity.chunkPosition().equals(pos));
	}
}
