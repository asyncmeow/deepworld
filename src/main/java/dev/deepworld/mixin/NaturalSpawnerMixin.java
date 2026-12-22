package dev.deepworld.mixin;

import dev.deepworld.world.DeepWorldRules;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.NaturalSpawner;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(NaturalSpawner.class)
public abstract class NaturalSpawnerMixin {
	@Redirect(
		method = "getRandomPosWithin",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/util/Mth;randomBetweenInclusive(Lnet/minecraft/util/RandomSource;II)I"
		)
	)
	private static int deepworld$clampNaturalSpawnY(RandomSource random, int min, int max) {
		int clampedMin = Math.max(min, DeepWorldRules.naturalSpawnMinY());
		if (clampedMin > max) {
			// A post-reveal hole can have its top surface below the old floor.
			return max;
		}
		return Mth.randomBetweenInclusive(random, clampedMin, max);
	}
}
