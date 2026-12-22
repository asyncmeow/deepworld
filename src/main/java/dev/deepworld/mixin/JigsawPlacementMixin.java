package dev.deepworld.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.pools.DimensionPadding;
import net.minecraft.world.level.levelgen.structure.pools.JigsawPlacement;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import net.minecraft.world.level.levelgen.structure.pools.alias.PoolAliasLookup;
import net.minecraft.world.level.levelgen.structure.structures.JigsawStructure;
import net.minecraft.world.level.levelgen.structure.templatesystem.LiquidSettings;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.Optional;

/**
 * Jigsaw structures with a bottom "dimension_padding" (vanilla: trial chambers) keep that
 * distance from the world's min Y. With the floor at -2032 that stopped protecting -64, and
 * trial chambers reached into the bedrock band. Measure their padding from -64 instead.
 * Deep World's own jigsaw structures use no padding, so they keep the full depth.
 */
@Mixin(JigsawPlacement.class)
public abstract class JigsawPlacementMixin {
	@ModifyVariable(method = "addPieces", at = @At("HEAD"), argsOnly = true)
	private static DimensionPadding deepworld$paddingFromVanillaFloor(
		DimensionPadding padding,
		Structure.GenerationContext context,
		Holder<StructureTemplatePool> startPool,
		Optional<Identifier> startJigsaw,
		int maxDepth,
		BlockPos position,
		boolean doExpansionHack,
		Optional<Heightmap.Types> projectStartToHeightmap,
		JigsawStructure.MaxDistance maxDistanceFromCenter,
		PoolAliasLookup poolAliasLookup,
		DimensionPadding dimensionPadding,
		LiquidSettings liquidSettings
	) {
		int minY = context.heightAccessor().getMinY();
		if (padding.equals(DimensionPadding.ZERO) || padding.bottom() == 0 || minY >= -64) {
			return padding;
		}
		return new DimensionPadding(padding.bottom() + (-64 - minY), padding.top());
	}
}
