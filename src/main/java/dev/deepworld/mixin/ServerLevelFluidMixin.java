package dev.deepworld.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import dev.deepworld.worldgen.FluidFlow;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.material.Fluid;
import org.spongepowered.asm.mixin.Mixin;

/** Tells {@link LevelMixin} which block changes are a fluid flowing by itself ({@link FluidFlow}). */
@Mixin(ServerLevel.class)
public abstract class ServerLevelFluidMixin {
	@WrapMethod(method = "tickFluid")
	private void deepworld$flowing(BlockPos pos, Fluid fluid, Operation<Void> original) {
		boolean before = FluidFlow.start();
		try {
			original.call(pos, fluid);
		} finally {
			FluidFlow.end(before);
		}
	}
}
