package dev.deepworld.mixin;

import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Digging out a whole hole drops thousands of items. Below Y 0 in the overworld, stacks
 * merge from 2 blocks apart (1 vertically) instead of vanilla's half block, so far fewer
 * item entities pile up.
 */
@Mixin(ItemEntity.class)
public abstract class ItemEntityMixin {
	@Redirect(
		method = "mergeWithNeighbours",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/AABB;inflate(DDD)Lnet/minecraft/world/phys/AABB;")
	)
	private AABB deepworld$widerMergeWhileDigging(AABB box, double x, double y, double z) {
		ItemEntity self = (ItemEntity) (Object) this;
		if (self.level().dimension() == Level.OVERWORLD && self.getY() < 0.0) {
			return box.inflate(2.0, 1.0, 2.0);
		}
		return box.inflate(x, y, z);
	}
}
