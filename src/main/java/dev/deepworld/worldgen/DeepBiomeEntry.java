package dev.deepworld.worldgen;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;

import java.util.List;

/**
 * A deep biome and how common it is at each depth. {@code weights} is a list of
 * {@code {y, weight}} points, linearly interpolated and clamped to the outermost points;
 * without it the biome has weight 1 everywhere in {@code min_y..max_y}.
 */
public record DeepBiomeEntry(Holder<Biome> biome, int minY, int maxY, List<WeightPoint> weights) {
	public record WeightPoint(int y, float weight) {
		public static final Codec<WeightPoint> CODEC = RecordCodecBuilder.create(
			i -> i.group(
				Codec.INT.fieldOf("y").forGetter(WeightPoint::y),
				Codec.floatRange(0.0F, 1000.0F).fieldOf("weight").forGetter(WeightPoint::weight)
			).apply(i, WeightPoint::new)
		);
	}

	public static final Codec<DeepBiomeEntry> CODEC = RecordCodecBuilder.create(
		i -> i.group(
			Biome.CODEC.fieldOf("biome").forGetter(DeepBiomeEntry::biome),
			Codec.INT.fieldOf("min_y").forGetter(DeepBiomeEntry::minY),
			Codec.INT.fieldOf("max_y").forGetter(DeepBiomeEntry::maxY),
			WeightPoint.CODEC.listOf().optionalFieldOf("weights", List.of()).forGetter(DeepBiomeEntry::weights)
		).apply(i, DeepBiomeEntry::new)
	);

	public DeepBiomeEntry {
		// Sorted top to bottom isn't required in JSON; sort by y ascending for interpolation.
		weights = weights.stream().sorted((a, b) -> Integer.compare(a.y(), b.y())).toList();
	}

	public boolean contains(int y) {
		return y >= this.minY && y <= this.maxY;
	}

	public double weightAt(int y) {
		if (!this.contains(y)) {
			return 0.0;
		}
		List<WeightPoint> points = this.weights;
		if (points.isEmpty()) {
			return 1.0;
		}
		if (y <= points.getFirst().y()) {
			return points.getFirst().weight();
		}
		if (y >= points.getLast().y()) {
			return points.getLast().weight();
		}
		for (int index = 1; index < points.size(); index++) {
			WeightPoint upper = points.get(index);
			if (y <= upper.y()) {
				WeightPoint lower = points.get(index - 1);
				double t = (double) (y - lower.y()) / (upper.y() - lower.y());
				return lower.weight() + (upper.weight() - lower.weight()) * t;
			}
		}
		return points.getLast().weight();
	}
}
