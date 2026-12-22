package dev.deepworld.mixin;

import net.minecraft.world.level.levelgen.structure.pieces.StructurePiecesBuilder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Strongholds and mineshafts pick their height with moveBelowSeaLevel(seaLevel, minY, ...),
 * a random height between the world's min Y and sea level. With the floor at -2032 that put
 * nearly all strongholds under the bedrock seal, and most mineshafts failed their biome check.
 * Vanilla's floor is -64, so that's the floor they get.
 */
@Mixin(StructurePiecesBuilder.class)
public abstract class StructureHeightMixin {
	@ModifyVariable(method = "moveBelowSeaLevel", at = @At("HEAD"), argsOnly = true, ordinal = 1)
	private int deepworld$vanillaFloor(int minY) {
		return Math.max(minY, -64);
	}
}
