package dev.deepworld.mixin;

import dev.deepworld.worldgen.FillManager;
import dev.deepworld.worldgen.VillageGuard;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Other worldgen can't write inside a cave village ({@link VillageGuard}). A region is only used by one thread. */
@Mixin(WorldGenRegion.class)
public abstract class WorldGenRegionMixin implements VillageGuard.Region {
	@Shadow
	@Final
	private ServerLevel level;
	@Shadow
	@Final
	private ChunkAccess center;
	@Unique
	private VillageGuard deepworld$guard;
	@Unique
	private boolean deepworld$building;

	@Override
	public void deepworld$buildVillage(Runnable build) {
		this.deepworld$building = true;
		try {
			build.run();
		} finally {
			this.deepworld$building = false;
		}
	}

	@Inject(method = "ensureCanWrite", at = @At("HEAD"), cancellable = true)
	private void deepworld$keepOutOfVillages(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
		if (this.deepworld$building || pos.getY() > -65 || this.level.dimension() != FillManager.SHADOW_DIMENSION) {
			return;
		}
		if (this.deepworld$guard == null) {
			this.deepworld$guard = new VillageGuard(this.center.getPos());
		}
		if (this.deepworld$guard.keepsOut(pos)) {
			cir.setReturnValue(false);
		}
	}
}
