package dev.deepworld.mixin;

import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.levelgen.structure.structures.RuinedPortalStructure;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Underground ruined portals pick a height from min Y + 15 up; keep vanilla's -64 floor. */
@Mixin(RuinedPortalStructure.class)
public abstract class RuinedPortalStructureMixin {
	@Redirect(
		method = "findSuitableY",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/LevelHeightAccessor;getMinY()I")
	)
	private static int deepworld$vanillaFloor(LevelHeightAccessor heightAccessor) {
		return Math.max(heightAccessor.getMinY(), -64);
	}
}
