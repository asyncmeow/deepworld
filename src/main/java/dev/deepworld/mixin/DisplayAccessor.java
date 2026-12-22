package dev.deepworld.mixin;

import com.mojang.math.Transformation;
import net.minecraft.util.Brightness;
import net.minecraft.world.entity.Display;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Display entity setters (private in vanilla), for the Other Hole's glitching beam. */
@Mixin(Display.class)
public interface DisplayAccessor {
	@Invoker("setTransformation")
	void deepworld$setTransformation(Transformation transformation);

	@Invoker("setTransformationInterpolationDuration")
	void deepworld$setInterpolationDuration(int duration);

	@Invoker("setTransformationInterpolationDelay")
	void deepworld$setInterpolationDelay(int ticks);

	@Invoker("setBrightnessOverride")
	void deepworld$setBrightnessOverride(Brightness brightness);

	@Invoker("setViewRange")
	void deepworld$setViewRange(float range);
}
