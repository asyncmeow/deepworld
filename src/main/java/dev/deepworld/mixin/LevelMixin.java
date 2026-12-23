package dev.deepworld.mixin;

import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import dev.deepworld.world.DeepWorldState;
import dev.deepworld.worldgen.FillManager;
import dev.deepworld.worldgen.FluidFlow;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Level.class)
public abstract class LevelMixin {
	/** Whether the block being replaced was solid (not air or fluid), for telling digging from fluids spreading. */
	@Inject(
		method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
		at = @At("HEAD")
	)
	private void deepworld$rememberOldBlock(
		BlockPos pos,
		BlockState state,
		int updateFlags,
		int updateLimit,
		CallbackInfoReturnable<Boolean> cir,
		@Share("wasSolid") LocalBooleanRef wasSolid
	) {
		if ((Object) this instanceof ServerLevel level && level.dimension() == Level.OVERWORLD && !FillManager.isCopying()) {
			wasSolid.set(isSolid(((Level) (Object) this).getBlockState(pos)));
		}
	}

	@Inject(
		method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
		at = @At("RETURN")
	)
	private void deepworld$trackChangedBlock(
		BlockPos pos,
		BlockState state,
		int updateFlags,
		int updateLimit,
		CallbackInfoReturnable<Boolean> cir,
		@Share("wasSolid") LocalBooleanRef wasSolid
	) {
		if (!cir.getReturnValueZ() || FillManager.isCopying() || FluidFlow.isFlow(pos, state)) {
			return;
		}
		if ((Object) this instanceof ServerLevel level
			&& level.dimension() == Level.OVERWORLD
			&& pos.getY() >= level.getMinY()
			&& pos.getY() <= level.getMaxY()) {
			DeepWorldState deep = DeepWorldState.get(level);
			deep.markChanged(pos);
			// Only solid blocks taken away count toward a hole: water and lava spreading through
			// copied caves change thousands of blocks and must not register holes.
			if (wasSolid.get() && !isSolid(state)) {
				deep.markDug(pos);
			}
		}
	}

	private static boolean isSolid(BlockState state) {
		return !state.isAir() && state.getFluidState().isEmpty();
	}
}
