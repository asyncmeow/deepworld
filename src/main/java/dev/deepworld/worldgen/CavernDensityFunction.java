package dev.deepworld.worldgen;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.util.Interval;
import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.DfRewriteRule;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;

import java.util.List;

/**
 * {@code deepworld:caverns}: carves {@link CavernField} caverns into {@code input}
 * (min with the cavern shape) and makes flooded caverns' shells solid below the lake.
 */
public record CavernDensityFunction(DensityFunction input) implements DensityFunction {
	public static final MapCodec<CavernDensityFunction> CODEC = RecordCodecBuilder.mapCodec(
		i -> i.group(DensityFunction.CODEC.fieldOf("input").forGetter(CavernDensityFunction::input))
			.apply(i, CavernDensityFunction::new)
	);
	private static final float SHELL_DENSITY = 0.4F;
	/**
	 * Floor: everything this layer and the hole guard carve ignores vanilla's bottom slide,
	 * so force the lowest blocks solid again (fully at the world's floor, fading out over
	 * FLOOR_RAMP blocks). The bedrock floor rule only turns solid blocks into bedrock.
	 */
	private static final int FLOOR_Y = -2032;
	private static final int FLOOR_RAMP = 8;

	/**
	 * Ceiling: only shadow sections up to Y -65 are copied, under the solid band. A deep cave
	 * still open at -65 would end in a perfectly flat plane there. Adding density over the
	 * top CEILING_RAMP blocks (rather than clamping) closes each cave at a height that depends
	 * on how open it is, which gives uneven, domed ceilings.
	 */
	private static final int CEILING_Y = -65;
	private static final int CEILING_RAMP = 20;
	private static final float CEILING_STRENGTH = 1.2F;

	private static float ceiling(float value, int y) {
		if (y <= CEILING_Y - CEILING_RAMP) {
			return value;
		}
		float t = Math.min(1.0F, (float) (y - (CEILING_Y - CEILING_RAMP)) / CEILING_RAMP);
		return value + CEILING_STRENGTH * t * t;
	}

	private static float floor(float value, int y) {
		if (y >= FLOOR_Y + FLOOR_RAMP) {
			return value;
		}
		float solid = (float) (FLOOR_Y + FLOOR_RAMP - y) / FLOOR_RAMP;
		return Math.max(value, solid);
	}

	@Override
	public DensitySampler compileSampler(CompileContext context) {
		CavernField field = CavernField.create(context.createRandom(dev.deepworld.DeepWorld.id("caverns")));
		return new Sampler(this.input.compileSampler(context), field);
	}

	@Override
	public DensityFunction rewriteChildren(DfRewriteRule rule) {
		DensityFunction input = rule.rewrite(this.input);
		return input == this.input ? this : new CavernDensityFunction(input);
	}

	@Override
	public Interval range() {
		Interval inner = this.input.range();
		return Interval.of(Math.min(inner.min(), -1.0F), Math.max(inner.max() + CEILING_STRENGTH, 1.0F));
	}

	@Override
	public int domainAxes() {
		return ALL_AXES;
	}

	@Override
	public MapCodec<CavernDensityFunction> codec() {
		return CODEC;
	}

	private record Sampler(DensitySampler input, CavernField field) implements DensitySampler {
		@Override
		public void sampleVolume(SamplerContext context, DensityBuffer outputBuffer, DensityVolume volume) {
			this.input.sampleVolume(context, outputBuffer, volume);
			List<CavernField.Cavern> caverns = this.field.cavernsIn(
				volume.minBlockX(), volume.minBlockY(), volume.minBlockZ(),
				volume.maxBlockX(), volume.maxBlockY(), volume.maxBlockZ()
			);
			boolean nearFloor = volume.minBlockY() < FLOOR_Y + FLOOR_RAMP;
			boolean nearCeiling = volume.maxBlockY() > CEILING_Y - CEILING_RAMP;
			if (caverns.isEmpty() && !nearFloor && !nearCeiling) {
				return;
			}
			int index = 0;
			for (int x = 0; x < volume.sizeX(); x++) {
				int blockX = volume.blockX(x);
				for (int z = 0; z < volume.sizeZ(); z++) {
					int blockZ = volume.blockZ(z);
					for (int y = 0; y < volume.sizeY(); y++) {
						int blockY = volume.blockY(y);
						float value = outputBuffer.get(index);
						if (!caverns.isEmpty()) {
							value = this.apply(caverns, value, blockX, blockY, blockZ);
						}
						outputBuffer.set(index, ceiling(floor(value, blockY), blockY));
						index++;
					}
				}
			}
		}

		@Override
		public float sampleValue(SamplerContext context, int blockX, int blockY, int blockZ) {
			float value = this.input.sampleValue(context, blockX, blockY, blockZ);
			List<CavernField.Cavern> caverns = this.field.cavernsIn(blockX, blockY, blockZ, blockX, blockY, blockZ);
			return ceiling(floor(caverns.isEmpty() ? value : this.apply(caverns, value, blockX, blockY, blockZ), blockY), blockY);
		}

		private float apply(List<CavernField.Cavern> caverns, float value, int x, int y, int z) {
			// Carve first, shells second: an overlapping cavern can't reopen a lake's shell.
			boolean shell = false;
			for (CavernField.Cavern cavern : caverns) {
				if (x < cavern.minX() || x > cavern.maxX() || y < cavern.minY() || y > cavern.maxY()
					|| z < cavern.minZ() || z > cavern.maxZ()) {
					continue;
				}
				double distance = this.field.distance(cavern, x, y, z);
				if (this.field.inShell(cavern, x, y, z, distance)) {
					shell = true;
				} else if (distance < 1.0) {
					value = Math.min(value, (float) ((distance - 1.0) * 0.8));
				}
			}
			return shell ? Math.max(value, SHELL_DENSITY) : value;
		}
	}
}
