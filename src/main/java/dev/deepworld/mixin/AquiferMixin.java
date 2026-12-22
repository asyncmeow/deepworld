package dev.deepworld.mixin;

import dev.deepworld.worldgen.CavernField;
import dev.deepworld.worldgen.DeepFluids;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Aquifer.NoiseBasedAquifer.class)
public abstract class AquiferMixin {
	@Shadow
	private DensitySampler.Bound lavaNoise;
	@Shadow
	private boolean shouldScheduleFluidUpdate;

	/** Band lava at a region border flows (gets a fluid update), so it never stands as a wall. */
	@Inject(method = "computeSubstance", at = @At("RETURN"))
	private void deepworld$bandLavaEdges(int x, int y, int z, double density, CallbackInfoReturnable<BlockState> cir) {
		BlockState result = cir.getReturnValue();
		if (y < -64 || y >= -54 || result == null || !result.is(Blocks.LAVA)) {
			return;
		}
		if (DeepFluids.isBandRegionEdge(x, z)) {
			this.shouldScheduleFluidUpdate = true;
		}
	}

	/** Cavern lakes below -64 fill their basin directly, flat to the lake level. */
	@Inject(method = "computeSubstance", at = @At("HEAD"), cancellable = true)
	private void deepworld$cavernLakes(int x, int y, int z, double density, CallbackInfoReturnable<BlockState> cir) {
		if (density > 0.0 || y >= -64) {
			return;
		}
		BlockState fluid = dev.deepworld.worldgen.CavernLakes.fluidAt(x, y, z);
		if (fluid != null) {
			this.shouldScheduleFluidUpdate = false;
			cir.setReturnValue(fluid);
		}
	}

	@Inject(method = "computeFluidType", at = @At("HEAD"), cancellable = true)
	private void deepworld$useDeepAquiferLavaRule(
		int x,
		int y,
		int z,
		Aquifer.FluidStatus globalFluid,
		int fluidSurfaceLevel,
		CallbackInfoReturnable<BlockState> cir
	) {
		if (y >= -64) {
			return;
		}
		// Forced-dry zones (lake surroundings, sculk cities, showcases): no lava pockets either.
		if (globalFluid == DeepFluids.NO_POCKETS) {
			cir.setReturnValue(Blocks.AIR.defaultBlockState());
			return;
		}

		BlockState fluidType = globalFluid.fluidType();
		if (fluidSurfaceLevel != DimensionType.WAY_BELOW_MIN_Y && !fluidType.is(Blocks.LAVA)) {
			int cellX = Math.floorDiv(x, 64);
			int cellY = Math.floorDiv(y, 40);
			int cellZ = Math.floorDiv(z, 64);
			double lavaNoiseValue = this.lavaNoise.sampleValue(cellX, cellY, cellZ);
			if (DeepFluids.isLavaAquifer(y, lavaNoiseValue) && !CavernField.burnsNear(x, y, z, 32, 24)) {
				fluidType = Blocks.LAVA.defaultBlockState();
			}
		}
		cir.setReturnValue(fluidType);
	}
}
