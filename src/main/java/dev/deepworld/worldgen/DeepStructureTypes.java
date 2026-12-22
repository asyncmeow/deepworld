package dev.deepworld.worldgen;

import dev.deepworld.DeepWorld;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.levelgen.structure.StructureType;

public final class DeepStructureTypes {
	public static final StructureType<MultiStartJigsawStructure> MULTI_START = Registry.register(
		BuiltInRegistries.STRUCTURE_TYPE,
		DeepWorld.id("multi_start"),
		() -> MultiStartJigsawStructure.CODEC
	);

	public static final StructureType<CaveVillageStructure> CAVE_VILLAGE = Registry.register(
		BuiltInRegistries.STRUCTURE_TYPE,
		DeepWorld.id("cave_village"),
		() -> CaveVillageStructure.CODEC
	);
	public static final net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType CAVE_VILLAGE_PIECE = Registry.register(
		BuiltInRegistries.STRUCTURE_PIECE,
		DeepWorld.id("cave_village"),
		(net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType.ContextlessType) CaveVillagePiece::new
	);
	public static final StructureType<DeepMineshaftStructure> DEEP_MINESHAFT = Registry.register(
		BuiltInRegistries.STRUCTURE_TYPE,
		DeepWorld.id("deep_mineshaft"),
		() -> DeepMineshaftStructure.CODEC
	);
	public static final net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType DEEP_MINESHAFT_PIECE = Registry.register(
		BuiltInRegistries.STRUCTURE_PIECE,
		DeepWorld.id("deep_mineshaft"),
		(net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType.ContextlessType) DeepMineshaftStructure.Piece::new
	);

	private DeepStructureTypes() {
	}

	public static void bootstrap() {
	}
}
