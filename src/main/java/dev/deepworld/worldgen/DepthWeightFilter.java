package dev.deepworld.worldgen;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import net.minecraft.world.level.levelgen.placement.PlacementFilter;

/**
 * Keeps a placement with a probability that changes with its depth below Y -64: {@code shallow}
 * at -64, {@code deep} at the floor, following {@code progress^exponent} in between.
 *
 * <p>Must come after the height modifier. Count modifiers run at the chunk origin (Y 0), so they
 * can't see depth; pair a count sized for the deepest density with this filter instead.
 */
public record DepthWeightFilter(float shallow, float deep, float exponent) implements PlacementFilter {
	public static final MapCodec<DepthWeightFilter> CODEC = RecordCodecBuilder.mapCodec(
		i -> i.group(
			Codec.floatRange(0.0F, 1.0F).optionalFieldOf("shallow", 0.0F).forGetter(DepthWeightFilter::shallow),
			Codec.floatRange(0.0F, 1.0F).optionalFieldOf("deep", 1.0F).forGetter(DepthWeightFilter::deep),
			Codec.floatRange(0.01F, 16.0F).optionalFieldOf("exponent", 1.0F).forGetter(DepthWeightFilter::exponent)
		).apply(i, DepthWeightFilter::new)
	);

	@Override
	public boolean shouldPlace(PlacementContext context, RandomSource random, BlockPos origin) {
		double progress = Math.pow(DeepFluids.depthProgress(origin.getY()), this.exponent);
		double chance = this.shallow + (this.deep - this.shallow) * progress;
		return random.nextDouble() < chance;
	}

	@Override
	public MapCodec<DepthWeightFilter> codec() {
		return CODEC;
	}
}
