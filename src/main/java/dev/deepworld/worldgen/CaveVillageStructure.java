package dev.deepworld.worldgen;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureType;

import java.util.Optional;

/**
 * {@code deepworld:cave_village}: a village in a cave of its own ({@link CaveGallery}), or a sculk city in a big deep-dark cavern.
 * Checked in every chunk; only the chunk holding a qualifying cavern's centre starts one, so
 * each gets at most one. Which caverns hold villages is up to {@link CavernField}.
 */
public final class CaveVillageStructure extends Structure {
	public static final MapCodec<CaveVillageStructure> CODEC = simpleCodec(CaveVillageStructure::new);

	public CaveVillageStructure(StructureSettings settings) {
		super(settings);
	}

	@Override
	public Optional<GenerationStub> findGenerationPoint(GenerationContext context) {
		CavernField field = CavernField.current();
		if (field == null && context.chunkGenerator() instanceof net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator noise) {
			// Structure starts can run before any terrain is generated, so before the density
			// function (which creates the cavern field) has been compiled. Compile it now.
			context.randomState().getSampler(noise.generatorSettings().value().noiseRouter().finalDensity());
			field = CavernField.current();
		}
		if (field == null) {
			return Optional.empty();
		}
		ChunkPos chunk = context.chunkPos();
		for (CavernField.Cavern cavern : field.cavernsIn(chunk.getMinBlockX(), -2032, chunk.getMinBlockZ(), chunk.getMaxBlockX(), -65, chunk.getMaxBlockZ())) {
			if (cavern.flooded() || (cavern.cx() >> 4) != chunk.x() || (cavern.cz() >> 4) != chunk.z()) {
				continue;
			}
			if (!hasVillage(cavern)) {
				continue;
			}
			long hash = Hashing.hash(context.seed(), cavern.cx(), cavern.cy(), cavern.cz());
			int floor = CaveVillagePiece.floorAt(field, cavern, cavern.cx(), cavern.cz());
			BlockPos start = new BlockPos(cavern.cx(), floor, cavern.cz());
			return Optional.of(new GenerationStub(start, builder -> builder.addPiece(new CaveVillagePiece(cavern, hash))));
		}
		return Optional.empty();
	}

	/** True if this cavern holds a village: a cave village's gallery, or a sculk city. */
	public static boolean hasVillage(CavernField.Cavern cavern) {
		return cavern.gallery() != null || CavernField.isCity(cavern);
	}

	/** Sculk cities within {@code radius} blocks horizontally, nearest first. */
	public static java.util.List<BlockPos> cities(BlockPos from, int radius) {
		CavernField field = CavernField.current();
		java.util.List<BlockPos> found = new java.util.ArrayList<>();
		if (field == null) {
			return found;
		}
		for (CavernField.Cavern cavern : field.cavernsIn(from.getX() - radius, -2032, from.getZ() - radius, from.getX() + radius, -65, from.getZ() + radius)) {
			if (CavernField.isCity(cavern)) {
				found.add(new BlockPos(cavern.cx(), CaveVillagePiece.floorAt(field, cavern, cavern.cx(), cavern.cz()) + 1, cavern.cz()));
			}
		}
		found.sort(java.util.Comparator.comparingDouble(pos -> pos.distSqr(from)));
		return found;
	}

	/** Random cave villages within {@code radius} blocks horizontally (/locate can't see them). */
	public static java.util.List<BlockPos> near(BlockPos from, int radius) {
		CavernField field = CavernField.current();
		java.util.List<BlockPos> found = new java.util.ArrayList<>();
		if (field == null) {
			return found;
		}
		for (CavernField.Cavern cavern : field.cavernsIn(from.getX() - radius, -2032, from.getZ() - radius, from.getX() + radius, -65, from.getZ() + radius)) {
			if (hasVillage(cavern)) {
				found.add(new BlockPos(cavern.cx(), CaveVillagePiece.floorAt(field, cavern, cavern.cx(), cavern.cz()) + 1, cavern.cz()));
			}
		}
		found.sort(java.util.Comparator.comparingDouble(pos -> pos.distSqr(from)));
		return found;
	}

	@Override
	public StructureType<?> type() {
		return DeepStructureTypes.CAVE_VILLAGE;
	}
}
