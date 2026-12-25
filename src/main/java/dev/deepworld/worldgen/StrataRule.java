package dev.deepworld.worldgen;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.PositionalRandomFactory;
import net.minecraft.world.level.levelgen.material.MaterialRuleContext;
import net.minecraft.world.level.levelgen.material.rule.MaterialRule;
import net.minecraft.world.level.levelgen.material.rule.RuleEvaluator;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

import java.util.List;
import java.util.function.DoubleSupplier;

/**
 * Horizontal rock layers. The world is cut into bands {@code thickness} blocks tall, each
 * band gets a seeded random entry from {@code layers} (repeat an entry to weight it; equal
 * neighbours merge into thicker layers), and a 2D noise lifts and lowers the bands by up to
 * {@code warp} blocks so they undulate instead of being flat.
 *
 * <p>With {@code top_fade}, the layers don't start right at {@code top_fade.y}: the rule
 * passes (so the next rule, ordinary deepslate, applies) down to an uneven depth of up to
 * {@code top_fade.depth} blocks, with a ragged, dithered edge, so the layers don't meet the
 * rock above in a flat line.
 */
public record StrataRule(List<BlockState> layers, int thickness, ResourceKey<NormalNoise> warpNoise, double warp, Identifier randomName,
	java.util.Optional<TopFade> topFade)
	implements MaterialRule {
	public record TopFade(int y, int depth) {
		public static final Codec<TopFade> CODEC = RecordCodecBuilder.create(
			i -> i.group(
				Codec.INT.fieldOf("y").forGetter(TopFade::y),
				Codec.intRange(1, 256).fieldOf("depth").forGetter(TopFade::depth)
			).apply(i, TopFade::new)
		);
	}

	public static final MapCodec<StrataRule> CODEC = RecordCodecBuilder.mapCodec(
		i -> i.group(
			BlockState.CODEC.listOf(1, 64).fieldOf("layers").forGetter(StrataRule::layers),
			Codec.intRange(1, 256).fieldOf("thickness").forGetter(StrataRule::thickness),
			ResourceKey.codec(Registries.NOISE).fieldOf("warp_noise").forGetter(StrataRule::warpNoise),
			Codec.doubleRange(0.0, 256.0).optionalFieldOf("warp", 0.0).forGetter(StrataRule::warp),
			Identifier.CODEC.fieldOf("random_name").forGetter(StrataRule::randomName),
			TopFade.CODEC.optionalFieldOf("top_fade").forGetter(StrataRule::topFade)
		).apply(i, StrataRule::new)
	);

	@Override
	public MapCodec<StrataRule> codec() {
		return CODEC;
	}

	@Override
	public RuleEvaluator compile(MaterialRuleContext context) {
		DoubleSupplier noise = context.getNoiseSampler(this.warpNoise, false);
		PositionalRandomFactory random = context.getOrCreateRandomFactory(this.randomName);
		List<BlockState> layers = this.layers;
		int thickness = this.thickness;
		double warp = this.warp;
		TopFade fade = this.topFade.orElse(null);
		// The last band's layer (an evaluator belongs to one chunk, so to one thread).
		int[] lastBand = {Integer.MIN_VALUE};
		BlockState[] lastLayer = {null};
		return (blockX, blockY, blockZ) -> {
			double warpValue = noise.getAsDouble();
			if (fade != null && blockY > fade.y() - fade.depth()) {
				// Solid-deepslate depth for this column (smooth, from the warp noise), then a
				// 4-block dithered edge below it.
				double edge = fade.depth() * (0.5 + 0.35 * Math.clamp(warpValue, -1.0, 1.0)) - 4.0;
				double below = fade.y() - blockY - edge;
				if (below < 0.0 || random.at(blockX, blockY, blockZ).nextFloat() * 4.0 > below) {
					return null;
				}
			}
			int shifted = blockY + (int) Math.round(warpValue * warp);
			int band = Math.floorDiv(shifted, thickness);
			if (band != lastBand[0]) {
				lastLayer[0] = layers.get(random.at(0, band, 0).nextInt(layers.size()));
				lastBand[0] = band;
			}
			return lastLayer[0];
		};
	}
}
