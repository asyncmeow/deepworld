package dev.deepworld.mixin;

import dev.deepworld.worldgen.DeepFluids;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(NoiseBasedChunkGenerator.class)
public abstract class NoiseBasedChunkGeneratorMixin {
	@Inject(method = "createFluidPicker", at = @At("RETURN"), cancellable = true)
	private static void deepworld$useDeepFluidPicker(
		NoiseGeneratorSettings settings,
		CallbackInfoReturnable<Aquifer.FluidPicker> cir
	) {
		if (settings.noiseSettings().minY() >= -64) {
			return;
		}

		Aquifer.FluidPicker vanilla = cir.getReturnValue();
		cir.setReturnValue((x, y, z) -> {
			if (y >= -54) {
				return vanilla.computeFluid(x, y, z);
			}
			return y >= -64 ? DeepFluids.bandFluid(x, y, z) : DeepFluids.globalFluid(x, y, z);
		});
	}
}
