package dev.deepworld.world;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.List;
import java.util.stream.LongStream;

/** Persistent state shared by all dimensions, stored with the overworld. */
public final class DeepWorldState extends SavedData {
	public static final Codec<DeepWorldState> CODEC = RecordCodecBuilder.create(
		i -> i.group(
			Codec.BOOL.optionalFieldOf("revealed", false).forGetter(DeepWorldState::isRevealed),
			Codec.LONG_STREAM.optionalFieldOf("changed_blocks", LongStream.empty())
				.forGetter(state -> LongStream.of(state.changedBlocks.toLongArray())),
			Codec.LONG_STREAM.optionalFieldOf("filled_sections", LongStream.empty())
				.forGetter(state -> LongStream.of(state.filledSections.toLongArray())),
			Codec.LONG_STREAM.optionalFieldOf("pending_entity_sections", LongStream.empty())
				.forGetter(state -> LongStream.of(state.pendingEntitySections.toLongArray())),
			Codec.LONG_STREAM.optionalFieldOf("converted_chunks", LongStream.empty())
				.forGetter(state -> LongStream.of(state.convertedChunks.toLongArray())),
			Codec.LONG.optionalFieldOf("last_village_pos", Long.MIN_VALUE)
				.forGetter(DeepWorldState::lastVillagePos),
			Codec.BOOL.optionalFieldOf("last_village_placed", false)
				.forGetter(DeepWorldState::isLastVillagePlaced),
			Codec.LONG_STREAM.optionalFieldOf("pregenerated_chunks", LongStream.empty())
				.forGetter(state -> LongStream.of(state.pregeneratedChunks.toLongArray())),
			Codec.LONG_STREAM.optionalFieldOf("hole_chunks", LongStream.empty())
				.forGetter(state -> LongStream.of(state.holeChunks.toLongArray())),
			Codec.BOOL.optionalFieldOf("first_hole_mineshaft", false)
				.forGetter(DeepWorldState::isFirstHoleMineshaftPlaced),
			Codec.unboundedMap(Codec.STRING, Codec.LONG.listOf()).optionalFieldOf("anchors", java.util.Map.of())
				.forGetter(state -> state.anchors),
			Codec.LONG_STREAM.optionalFieldOf("dug_blocks", LongStream.empty())
				.forGetter(state -> LongStream.of(state.dugBlocks.toLongArray())),
			Codec.LONG_STREAM.optionalFieldOf("copied_entities", LongStream.empty())
				.forGetter(state -> state.copiedEntities.stream()
					.flatMapToLong(id -> LongStream.of(id.getMostSignificantBits(), id.getLeastSignificantBits())))
		).apply(i, DeepWorldState::new)
	);

	public static final SavedDataType<DeepWorldState> TYPE = new SavedDataType<>(
		Identifier.fromNamespaceAndPath("deepworld", "state"),
		DeepWorldState::new,
		CODEC,
		DataFixTypes.SAVED_DATA_COMMAND_STORAGE
	);

	private boolean revealed;
	private final LongOpenHashSet changedBlocks;
	private it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap changedPerChunk;
	/** Changed positions per section (rebuilt lazily after load), so copies can skip clean sections. */
	private it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap changedPerSection;
	private final LongOpenHashSet filledSections;
	private final LongOpenHashSet pendingEntitySections;
	private final LongOpenHashSet convertedChunks;
	private long lastVillagePos;
	private boolean lastVillagePlaced;
	/** Shadow chunks already generated (ahead of time around holes, or by the fill). */
	private final LongOpenHashSet pregeneratedChunks;
	/** Chunks dug as holes, oldest first; deep terrain around them is guarded (HoleRegistry). */
	private final LongLinkedOpenHashSet holeChunks;
	/** The foreshadowing mineshaft beside the server's first hole (placed at most once). */
	private boolean firstHoleMineshaftPlaced;
	/**
	 * Anchored structures placed so far: structure id -> packed block positions of each
	 * placement's origin. Kept so each is placed once, and so runtime effects can find them.
	 */
	private final java.util.Map<String, List<Long>> anchors;
	/** Positions where a solid block was taken away (dug or blown up), which is what makes a hole. */
	private final LongOpenHashSet dugBlocks;
	private it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap dugPerChunk;
	/**
	 * Shadow entities already copied into the overworld. A section copied again (after a structure edits the shadow)
	 * would otherwise copy its entities again: duplicates of any that had moved out, and back to life any killed.
	 */
	private final java.util.HashSet<java.util.UUID> copiedEntities = new java.util.HashSet<>();

	public DeepWorldState() {
		this(false, LongStream.empty(), LongStream.empty(), LongStream.empty(), LongStream.empty(), Long.MIN_VALUE, false,
			LongStream.empty(), LongStream.empty(), false, java.util.Map.of(), LongStream.empty(), LongStream.empty());
	}

	public DeepWorldState(
		boolean revealed,
		LongStream changedBlocks,
		LongStream filledSections,
		LongStream pendingEntitySections,
		LongStream convertedChunks,
		long lastVillagePos,
		boolean lastVillagePlaced,
		LongStream pregeneratedChunks,
		LongStream holeChunks,
		boolean firstHoleMineshaftPlaced,
		java.util.Map<String, List<Long>> anchors,
		LongStream dugBlocks,
		LongStream copiedEntities
	) {
		long[] ids = copiedEntities.toArray();
		for (int i = 0; i + 1 < ids.length; i += 2) {
			this.copiedEntities.add(new java.util.UUID(ids[i], ids[i + 1]));
		}
		this.dugBlocks = new LongOpenHashSet(dugBlocks.toArray());
		this.anchors = new java.util.HashMap<>();
		anchors.forEach((key, value) -> this.anchors.put(key, new java.util.ArrayList<>(value)));
		this.firstHoleMineshaftPlaced = firstHoleMineshaftPlaced;
		this.pregeneratedChunks = new LongOpenHashSet(pregeneratedChunks.toArray());
		this.holeChunks = new LongLinkedOpenHashSet(holeChunks.toArray());
		this.revealed = revealed;
		this.changedBlocks = new LongOpenHashSet(changedBlocks.toArray());
		this.filledSections = new LongOpenHashSet(filledSections.toArray());
		this.pendingEntitySections = new LongOpenHashSet(pendingEntitySections.toArray());
		this.convertedChunks = new LongOpenHashSet(convertedChunks.toArray());
		this.lastVillagePos = lastVillagePos;
		this.lastVillagePlaced = lastVillagePlaced;
	}

	private static final String SEED_KEY = "world_seed";

	/**
	 * Deep World's data lives in {@code dimensions/minecraft/overworld/data/deepworld/state.dat}.
	 * If a world is reset by deleting only some of its folders, this file can survive into the
	 * new world, which then starts out "revealed", with the old world's holes and with the
	 * once-per-server structures (like the first-hole mineshaft) already used up. So the seed is
	 * saved with it, and data from a different seed is cleared. Returns true if it was cleared.
	 */
	public boolean checkSeed(long seed) {
		List<Long> saved = this.anchors.get(SEED_KEY);
		if (saved != null && !saved.isEmpty() && saved.getFirst() == seed) {
			return false;
		}
		boolean stale = saved != null && !saved.isEmpty()
			|| this.revealed || !this.holeChunks.isEmpty() || !this.filledSections.isEmpty() || this.firstHoleMineshaftPlaced;
		if (stale && saved == null) {
			// Data from before seeds were saved: can't tell, so keep it.
			this.anchors.put(SEED_KEY, new java.util.ArrayList<>(List.of(seed)));
			this.setDirty();
			return false;
		}
		if (stale) {
			this.revealed = false;
			this.changedBlocks.clear();
			this.changedPerChunk = null;
			this.changedPerSection = null;
			this.dugBlocks.clear();
			this.dugPerChunk = null;
			this.copiedEntities.clear();
			this.filledSections.clear();
			this.pendingEntitySections.clear();
			this.convertedChunks.clear();
			this.lastVillagePos = Long.MIN_VALUE;
			this.lastVillagePlaced = false;
			this.pregeneratedChunks.clear();
			this.holeChunks.clear();
			this.firstHoleMineshaftPlaced = false;
			this.anchors.clear();
		}
		this.anchors.put(SEED_KEY, new java.util.ArrayList<>(List.of(seed)));
		this.setDirty();
		return stale;
	}

	public boolean isRevealed() {
		return this.revealed;
	}

	public void setRevealed(boolean revealed) {
		if (this.revealed != revealed) {
			this.revealed = revealed;
			this.setDirty();
		}
	}

	public void markChanged(BlockPos pos) {
		if (this.changedBlocks.add(pos.asLong())) {
			this.changedPerChunk().addTo(ChunkPos.pack(pos), 1);
			this.changedPerSection().addTo(SectionPos.asLong(pos), 1);
			this.setDirty();
		}
	}

	/** Records a shadow entity as copied; false if it was copied before (it mustn't be copied again). */
	public boolean markEntityCopied(java.util.UUID id) {
		if (this.copiedEntities.add(id)) {
			this.setDirty();
			return true;
		}
		return false;
	}

	public void markDug(BlockPos pos) {
		if (this.dugBlocks.add(pos.asLong())) {
			this.dugPerChunk().addTo(ChunkPos.pack(pos), 1);
			this.setDirty();
		}
	}

	/** Number of solid blocks taken away in a chunk: what decides whether it's a hole. */
	public int dugCountInChunk(ChunkPos chunkPos) {
		return this.dugPerChunk().get(chunkPos.pack());
	}

	private it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap dugPerChunk() {
		if (this.dugPerChunk == null) {
			this.dugPerChunk = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();
			for (long packed : this.dugBlocks) {
				this.dugPerChunk.addTo(ChunkPos.pack(BlockPos.of(packed)), 1);
			}
		}
		return this.dugPerChunk;
	}

	/** Number of tracked changed positions in a chunk (index rebuilt lazily after load). */
	public int changedCountInChunk(ChunkPos chunkPos) {
		return this.changedPerChunk().get(chunkPos.pack());
	}

	private it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap changedPerChunk() {
		if (this.changedPerChunk == null) {
			this.changedPerChunk = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();
			for (long packed : this.changedBlocks) {
				this.changedPerChunk.addTo(ChunkPos.pack(BlockPos.of(packed)), 1);
			}
		}
		return this.changedPerChunk;
	}

	public int changedCountInSection(long sectionKey) {
		return this.changedPerSection().get(sectionKey);
	}

	private it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap changedPerSection() {
		if (this.changedPerSection == null) {
			this.changedPerSection = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();
			for (long packed : this.changedBlocks) {
				this.changedPerSection.addTo(SectionPos.asLong(BlockPos.of(packed)), 1);
			}
		}
		return this.changedPerSection;
	}

	public boolean isChanged(BlockPos pos) {
		return this.changedBlocks.contains(pos.asLong());
	}

	public int filledSectionCount() {
		return this.filledSections.size();
	}

	public boolean isFilled(long sectionKey) {
		return this.filledSections.contains(sectionKey);
	}

	public void markFilled(long sectionKey, boolean entitiesPending) {
		boolean changed = this.filledSections.add(sectionKey);
		if (entitiesPending) {
			changed |= this.pendingEntitySections.add(sectionKey);
		}
		if (changed) {
			this.setDirty();
		}
	}

	/** Forgets that a section was copied, so the fill copies it again (player-changed blocks are kept). */
	public boolean unmarkFilled(long sectionKey) {
		boolean removed = this.filledSections.remove(sectionKey);
		if (removed) {
			this.setDirty();
		}
		return removed;
	}

	public LongSet pendingEntitySections() {
		return this.pendingEntitySections;
	}

	public void markEntitiesReleased(long sectionKey) {
		if (this.pendingEntitySections.remove(sectionKey)) {
			this.setDirty();
		}
	}

	public boolean isConverted(ChunkPos chunkPos) {
		return this.convertedChunks.contains(chunkPos.pack());
	}

	/** Records a hole and republishes the list to worldgen. Returns true if it was new. */
	public boolean addHole(long chunkKey) {
		if (!this.holeChunks.add(chunkKey)) {
			return false;
		}
		this.setDirty();
		dev.deepworld.worldgen.HoleRegistry.publish(this.holeChunks.toLongArray());
		dev.deepworld.worldgen.LateZones.onHole(this, chunkKey);
		return true;
	}

	public List<Long> anchorPlacements(String structureId) {
		return this.anchors.getOrDefault(structureId, List.of());
	}

	public void addAnchorPlacement(String structureId, long packedPos) {
		this.anchors.computeIfAbsent(structureId, key -> new java.util.ArrayList<>()).add(packedPos);
		this.setDirty();
	}

	public void removeAnchorPlacements(String structureId) {
		if (this.anchors.remove(structureId) != null) {
			this.setDirty();
		}
	}

	public boolean isFirstHoleMineshaftPlaced() {
		return this.firstHoleMineshaftPlaced;
	}

	public void setFirstHoleMineshaftPlaced(boolean placed) {
		this.firstHoleMineshaftPlaced = placed;
		this.setDirty();
	}

	public long[] holeChunkKeys() {
		return this.holeChunks.toLongArray();
	}

	public boolean isPregenerated(long chunkKey) {
		return this.pregeneratedChunks.contains(chunkKey);
	}

	public void markPregenerated(long chunkKey) {
		if (this.pregeneratedChunks.add(chunkKey)) {
			this.setDirty();
		}
	}

	public long[] convertedChunkKeys() {
		return this.convertedChunks.toLongArray();
	}

	public void clearConverted() {
		if (!this.convertedChunks.isEmpty()) {
			this.convertedChunks.clear();
			this.setDirty();
		}
	}

	public void markConverted(ChunkPos chunkPos) {
		if (this.convertedChunks.add(chunkPos.pack())) {
			this.setDirty();
		}
	}

	/** Forgets tracked changes, fill progress and band conversion for one chunk. */
	public void resetChunk(ChunkPos chunkPos) {
		this.changedBlocks.removeIf((long packed) -> ChunkPos.pack(BlockPos.of(packed)) == chunkPos.pack());
		this.changedPerChunk().remove(chunkPos.pack());
		this.changedPerSection = null;
		this.dugBlocks.removeIf((long packed) -> ChunkPos.pack(BlockPos.of(packed)) == chunkPos.pack());
		this.dugPerChunk().remove(chunkPos.pack());
		java.util.function.LongPredicate inChunk = section ->
			SectionPos.x(section) == chunkPos.x() && SectionPos.z(section) == chunkPos.z();
		this.filledSections.removeIf(inChunk::test);
		this.pendingEntitySections.removeIf(inChunk::test);
		this.convertedChunks.remove(chunkPos.pack());
		this.setDirty();
	}

	public long lastVillagePos() {
		return this.lastVillagePos;
	}

	public boolean isLastVillagePlaced() {
		return this.lastVillagePlaced;
	}

	public void setLastVillage(BlockPos pos) {
		this.lastVillagePos = pos.asLong();
		this.lastVillagePlaced = true;
		this.setDirty();
	}

	public static long sectionKey(int x, int y, int z) {
		return SectionPos.asLong(x, y, z);
	}

	public static DeepWorldState get(ServerLevel level) {
		return level.getServer().overworld().getDataStorage().computeIfAbsent(TYPE);
	}
}
