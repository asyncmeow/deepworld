package dev.deepworld.worldgen.source;

import dev.deepworld.DeepWorld;
import dev.deepworld.mixin.PersistentEntitySectionManagerAccessor;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Util;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import net.minecraft.world.level.entity.ChunkEntities;
import net.minecraft.world.level.entity.EntityPersistentStorage;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import net.minecraft.world.ticks.SavedTick;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * A source chunk read straight from the shadow dimension's region files: the chunk data
 * (blocks, block entities, ticks, structures) from the chunk file and the entities from the
 * entity file, without adding anything to the world. Only used for fully generated chunks
 * saved by this game version; anything else is loaded the normal way.
 */
public final class FileSourceChunk implements SourceChunk {
	private final ChunkPos pos;
	private final Map<Integer, LevelChunkSection> sections = new HashMap<>();
	private final List<CompoundTag> blockEntityTags;
	private final SerializableChunkData data;
	private final Map<Structure, StructureStart> starts = new HashMap<>();
	private final Map<Structure, LongSet> references = new HashMap<>();
	private final List<Entity> entities;

	private FileSourceChunk(ServerLevel level, SerializableChunkData data, List<Entity> entities) {
		this.pos = data.chunkPos();
		this.data = data;
		for (SerializableChunkData.SectionData section : data.sectionData()) {
			if (section.chunkSection() != null) {
				this.sections.put(section.y(), section.chunkSection());
			}
		}
		this.blockEntityTags = data.blockEntities();
		this.entities = entities;
		this.readStructures(level, data.structureData());
	}

	/**
	 * Reads a chunk from disk. Completes on the server thread with the chunk, or with null if it
	 * isn't on disk as a fully generated chunk of this version (the caller then loads it).
	 */
	public static CompletableFuture<FileSourceChunk> read(ServerLevel level, ChunkPos pos) {
		@SuppressWarnings("unchecked")
		EntityPersistentStorage<Entity> entityStorage = (EntityPersistentStorage<Entity>)
			((PersistentEntitySectionManagerAccessor) level.getEntityManager()).deepworld$permanentStorage();
		int currentVersion = SharedConstants.getCurrentVersion().dataVersion().version();
		return level.getChunkSource().chunkMap.read(pos)
			.thenApplyAsync(tag -> tag
				.filter(t -> NbtUtils.getDataVersion(t, -1) == currentVersion)
				.map(t -> SerializableChunkData.parse(level, level.palettedContainerFactory(), t))
				.filter(parsed -> parsed != null && parsed.chunkStatus() == ChunkStatus.FULL)
				.orElse(null), Util.backgroundExecutor())
			// On the server thread: the entity storage keeps lists that aren't safe from any other.
			.thenComposeAsync(parsed -> parsed == null
				? CompletableFuture.<FileSourceChunk>completedFuture(null)
				: entityStorage.loadEntities(pos)
					.thenApplyAsync(chunkEntities -> new FileSourceChunk(level, parsed, entities(level, pos, chunkEntities)), level.getServer()), level.getServer());
	}

	/** The saved entities, and any still in memory: a chunk's blocks can be saved before its entities are. */
	private static List<Entity> entities(ServerLevel level, ChunkPos pos, ChunkEntities<Entity> chunkEntities) {
		Map<java.util.UUID, Entity> result = new java.util.LinkedHashMap<>();
		LoadedSourceChunk.inMemory(level, pos).forEach(entity -> result.put(entity.getUUID(), entity));
		if (chunkEntities != null) {
			chunkEntities.getEntities().forEach(entity -> result.putIfAbsent(entity.getUUID(), entity));
		}
		return List.copyOf(result.values());
	}

	/** Only Deep World's structure records are ever copied, so only those are read. */
	private void readStructures(ServerLevel level, CompoundTag structures) {
		if (structures == null) {
			return;
		}
		var registry = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
		StructurePieceSerializationContext context = StructurePieceSerializationContext.fromLevel(level);
		CompoundTag startsTag = structures.getCompoundOrEmpty("starts");
		for (String key : startsTag.keySet()) {
			Identifier id = Identifier.tryParse(key);
			if (id == null || !id.getNamespace().equals(DeepWorld.MOD_ID)) {
				continue;
			}
			Structure structure = registry.getValue(id);
			if (structure == null) {
				continue;
			}
			StructureStart start = StructureStart.load(context, startsTag.getCompoundOrEmpty(key), level.getSeed(), structure);
			if (start != null) {
				this.starts.put(structure, start);
			}
		}
		CompoundTag referencesTag = structures.getCompoundOrEmpty("References");
		for (String key : referencesTag.keySet()) {
			Identifier id = Identifier.tryParse(key);
			if (id == null || !id.getNamespace().equals(DeepWorld.MOD_ID)) {
				continue;
			}
			Structure structure = registry.getValue(id);
			Optional<long[]> values = referencesTag.getLongArray(key);
			if (structure != null && values.isPresent()) {
				this.references.put(structure, new LongOpenHashSet(values.get()));
			}
		}
	}

	@Override
	public ChunkPos pos() {
		return this.pos;
	}

	@Override
	public LevelChunkSection section(int sectionY) {
		return this.sections.get(sectionY);
	}

	@Override
	public Map<BlockPos, CompoundTag> blockEntities(int sectionY) {
		Map<BlockPos, CompoundTag> result = new HashMap<>();
		for (CompoundTag tag : this.blockEntityTags) {
			BlockPos pos = BlockEntity.getPosFromTag(this.pos, tag);
			if (SectionPos.blockToSectionCoord(pos.getY()) == sectionY) {
				result.put(pos, tag);
			}
		}
		return result;
	}

	@Override
	public void scheduleTicks(int sectionY, LevelChunk target, long gameTime) {
		long order = 0;
		for (SavedTick<net.minecraft.world.level.block.Block> tick : this.data.packedTicks().blocks()) {
			if (SectionPos.blockToSectionCoord(tick.pos().getY()) == sectionY) {
				target.getBlockTicks().schedule(tick.unpack(gameTime, order++));
			}
		}
		for (SavedTick<net.minecraft.world.level.material.Fluid> tick : this.data.packedTicks().fluids()) {
			if (SectionPos.blockToSectionCoord(tick.pos().getY()) == sectionY) {
				target.getFluidTicks().schedule(tick.unpack(gameTime, order++));
			}
		}
	}

	@Override
	public Map<Structure, StructureStart> starts() {
		return this.starts;
	}

	@Override
	public Map<Structure, LongSet> references() {
		return this.references;
	}

	@Override
	public List<Entity> entities(int sectionY) {
		return this.entities.stream()
			.filter(entity -> SectionPos.blockToSectionCoord(entity.getBlockY()) == sectionY)
			.toList();
	}
}
