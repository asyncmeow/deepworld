package dev.deepworld.worldgen;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureType;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.StructureStart;

import java.util.Optional;

/**
 * {@code deepworld:deep_mineshaft}: a {@link DeepMine} somewhere between {@link #TOP} and {@link #BOTTOM}, clear of holes,
 * villages and the special caverns. How often is up to its structure set.
 */
public final class DeepMineshaftStructure extends Structure {
	public static final MapCodec<DeepMineshaftStructure> CODEC = simpleCodec(DeepMineshaftStructure::new);
	private static final int TOP = -130;
	private static final int BOTTOM = -1250;
	/** Farthest a mine reaches from its start (a structure can't reach past 8 chunks). */
	private static final int REACH = 115;
	private static final int PARTS = 92;
	private static final int FEWEST = 20;
	/** Blocks kept from a hole's chunk: its own caves and passages are there, and it has its own mines. */
	private static final int HOLE_ROOM = 110;

	public DeepMineshaftStructure(StructureSettings settings) {
		super(settings);
	}

	@Override
	public Optional<GenerationStub> findGenerationPoint(GenerationContext context) {
		if (CavernField.current() == null && context.chunkGenerator() instanceof net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator noise) {
			// Creates the cavern field and seeds the zones (see CaveVillageStructure).
			context.randomState().getSampler(noise.generatorSettings().value().noiseRouter().finalDensity());
		}
		ChunkPos chunk = context.chunkPos();
		long seed = Hashing.hash(context.seed() ^ 0x317E5L, chunk.x(), 0, chunk.z());
		int y = BOTTOM + (int) (CavernZones.unit(seed, 1) * (TOP - BOTTOM));
		BlockPos start = new BlockPos(chunk.getMiddleBlockX(), y, chunk.getMiddleBlockZ());
		BoundingBox bounds = new BoundingBox(start.getX() - REACH, Math.max(y - 72, BOTTOM - 72), start.getZ() - REACH, start.getX() + REACH, y + 8, start.getZ() + REACH);
		if (!HoleRegistry.nearWithin(start.getX(), start.getZ(), start.getX(), start.getZ(), HOLE_ROOM + REACH).isEmpty()) {
			return Optional.empty();
		}
		List<DeepMine.Part> parts = DeepMine.plan(seed, start, Direction.from2DDataValue((int) (CavernZones.unit(seed, 2) * 4)), PARTS,
			box -> box.minX() >= bounds.minX() && box.maxX() <= bounds.maxX() && box.minZ() >= bounds.minZ() && box.maxZ() <= bounds.maxZ()
				&& box.minY() >= bounds.minY() && DeepMine.clear(box));
		if (parts.size() < FEWEST) {
			return Optional.empty();
		}
		return Optional.of(new GenerationStub(start, builder -> builder.addPiece(new Piece(parts))));
	}

	/** The first room (or if it has none, the start) of the nearest of these mines, on its floor, or null if there's none near. */
	public static BlockPos nearest(ServerLevel shadow, BlockPos from) {
		var registry = shadow.registryAccess().lookupOrThrow(Registries.STRUCTURE);
		var holder = registry.get(ResourceKey.create(Registries.STRUCTURE, dev.deepworld.DeepWorld.id("deep_mineshaft"))).orElse(null);
		if (holder == null) {
			return null;
		}
		var found = shadow.getChunkSource().getGenerator().findNearestMapStructure(shadow, HolderSet.direct(holder), from, 12, false);
		if (found == null) {
			return null;
		}
		ChunkPos at = ChunkPos.containing(found.getFirst());
		StructureStart start = shadow.getChunk(at.x(), at.z(), ChunkStatus.STRUCTURE_STARTS).getStartForStructure(holder.value());
		if (start == null) {
			return null;
		}
		for (StructurePiece piece : start.getPieces()) {
			if (piece instanceof Piece mine && !mine.parts.isEmpty()) {
				DeepMine.Part first = mine.parts.stream().filter(part -> part.kind() == DeepMine.ROOM).findFirst().orElse(mine.parts.getFirst());
				return new BlockPos(first.x(), first.y(), first.z());
			}
		}
		return null;
	}

	@Override
	public StructureType<?> type() {
		return DeepStructureTypes.DEEP_MINESHAFT;
	}

	/** The whole mine as one piece, its parts saved with it (so holes made later don't change what's left to generate). */
	public static final class Piece extends StructurePiece {
		private final List<DeepMine.Part> parts;

		Piece(List<DeepMine.Part> parts) {
			super(DeepStructureTypes.DEEP_MINESHAFT_PIECE, 0, DeepMine.around(parts));
			this.parts = parts;
		}

		public Piece(CompoundTag tag) {
			super(DeepStructureTypes.DEEP_MINESHAFT_PIECE, tag);
			this.parts = new ArrayList<>();
			int[] data = tag.getIntArray("parts").orElse(new int[0]);
			for (int at = 0; at + 7 < data.length; at += 8) {
				this.parts.add(DeepMine.Part.unpack(data, at));
			}
		}

		@Override
		protected void addAdditionalSaveData(StructurePieceSerializationContext context, CompoundTag tag) {
			int[] data = new int[this.parts.size() * 8];
			for (int i = 0; i < this.parts.size(); i++) {
				System.arraycopy(this.parts.get(i).pack(), 0, data, i * 8, 8);
			}
			tag.putIntArray("parts", data);
		}

		@Override
		public void postProcess(WorldGenLevel level, StructureManager structureManager, ChunkGenerator generator, RandomSource random,
			BoundingBox chunkBB, ChunkPos chunkPos, BlockPos referencePos) {
			DeepMine.build(level, chunkBB, this.parts);
		}
	}
}
