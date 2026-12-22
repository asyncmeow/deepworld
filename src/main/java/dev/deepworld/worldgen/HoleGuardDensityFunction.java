package dev.deepworld.worldgen;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.util.Interval;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.DfRewriteRule;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;

import java.util.List;

/**
 * {@code deepworld:hole_guard}: around holes (HoleRegistry), replaces {@code input} with
 * solid rock cut by {@code tunnels} only, blended by distance from the hole. Where the
 * tunnels are open the result is open; elsewhere it is at least slightly solid.
 */
public record HoleGuardDensityFunction(DensityFunction input, DensityFunction tunnels) implements DensityFunction {
	public static final MapCodec<HoleGuardDensityFunction> CODEC = RecordCodecBuilder.mapCodec(
		i -> i.group(
			DensityFunction.CODEC.fieldOf("input").forGetter(HoleGuardDensityFunction::input),
			DensityFunction.CODEC.fieldOf("tunnels").forGetter(HoleGuardDensityFunction::tunnels)
		).apply(i, HoleGuardDensityFunction::new)
	);
	private static final float MIN_SOLID = 0.1F;

	@Override
	public DensitySampler compileSampler(CompileContext context) {
		return new Sampler(this.input.compileSampler(context), this.tunnels.compileSampler(context));
	}

	@Override
	public DensityFunction rewriteChildren(DfRewriteRule rule) {
		DensityFunction input = rule.rewrite(this.input);
		DensityFunction tunnels = rule.rewrite(this.tunnels);
		return input == this.input && tunnels == this.tunnels ? this : new HoleGuardDensityFunction(input, tunnels);
	}

	@Override
	public Interval range() {
		Interval a = this.input.range();
		Interval b = this.tunnels.range();
		return Interval.of(Math.min(a.min(), b.min()), Math.max(Math.max(a.max(), b.max()), MIN_SOLID));
	}

	@Override
	public int domainAxes() {
		return ALL_AXES;
	}

	@Override
	public MapCodec<HoleGuardDensityFunction> codec() {
		return CODEC;
	}

	private static float guarded(float input, float tunnel) {
		return tunnel < 0.0F ? tunnel : Math.max(input, MIN_SOLID);
	}

	private record Sampler(DensitySampler input, DensitySampler tunnels) implements DensitySampler {
		@Override
		public void sampleVolume(SamplerContext context, DensityBuffer outputBuffer, DensityVolume volume) {
			this.input.sampleVolume(context, outputBuffer, volume);
			this.guard(context, outputBuffer, volume);
			this.chambers(outputBuffer, volume);
		}

		/** Each hole's showcase and its tunnel, carved after the guard so they win (but never in a guard zone). */
		private void chambers(DensityBuffer outputBuffer, DensityVolume volume) {
			if (volume.maxBlockY() < Showcase.MIN_Y || volume.minBlockY() > Showcase.MAX_Y) {
				return;
			}
			List<Showcase> showcases = Showcase.near(volume.minBlockX(), volume.minBlockZ(), volume.maxBlockX(), volume.maxBlockZ());
			if (showcases.isEmpty()) {
				return;
			}
			List<ChunkPos> guarded = HoleRegistry.near(volume.minBlockX(), volume.minBlockZ(), volume.maxBlockX(), volume.maxBlockZ());
			Showcase.Column[] columns = new Showcase.Column[showcases.size()];
			int index = 0;
			for (int x = 0; x < volume.sizeX(); x++) {
				int blockX = volume.blockX(x);
				for (int z = 0; z < volume.sizeZ(); z++) {
					int blockZ = volume.blockZ(z);
					boolean inGuard = !guarded.isEmpty() && HoleRegistry.weight(guarded, blockX, blockZ) > 0.0;
					for (int i = 0; i < columns.length; i++) {
						columns[i] = inGuard ? null : showcases.get(i).column(blockX, blockZ);
					}
					for (int y = 0; y < volume.sizeY(); y++) {
						int blockY = volume.blockY(y);
						if (blockY >= Showcase.MIN_Y && blockY <= Showcase.MAX_Y) {
							float value = outputBuffer.get(index);
							for (int i = 0; i < columns.length; i++) {
								if (columns[i] != null) {
									value = Math.min(value, columns[i].value(blockY));
								}
								value = Math.min(value, showcases.get(i).worm(blockX, blockY, blockZ));
							}
							outputBuffer.set(index, value);
						}
						index++;
					}
				}
			}
		}

		private void guard(SamplerContext context, DensityBuffer outputBuffer, DensityVolume volume) {
			List<ChunkPos> holes = HoleRegistry.near(volume.minBlockX(), volume.minBlockZ(), volume.maxBlockX(), volume.maxBlockZ());
			if (holes.isEmpty() || volume.minBlockY() > -64) {
				return;
			}
			int index = 0;
			for (int x = 0; x < volume.sizeX(); x++) {
				int blockX = volume.blockX(x);
				for (int z = 0; z < volume.sizeZ(); z++) {
					int blockZ = volume.blockZ(z);
					float weight = (float) HoleRegistry.weight(holes, blockX, blockZ);
					if (weight <= 0.0F) {
						index += volume.sizeY();
						continue;
					}
					for (int y = 0; y < volume.sizeY(); y++) {
						int blockY = volume.blockY(y);
						if (blockY < -64) {
							float value = outputBuffer.get(index);
							float tunnel = this.tunnels.sampleValue(context, blockX, blockY, blockZ);
							outputBuffer.set(index, value + (guarded(value, tunnel) - value) * weight);
						}
						index++;
					}
				}
			}
		}

		@Override
		public float sampleValue(SamplerContext context, int blockX, int blockY, int blockZ) {
			float value = this.input.sampleValue(context, blockX, blockY, blockZ);
			if (blockY >= -64) {
				return value;
			}
			List<ChunkPos> holes = HoleRegistry.near(blockX, blockZ, blockX, blockZ);
			if (!holes.isEmpty()) {
				float weight = (float) HoleRegistry.weight(holes, blockX, blockZ);
				if (weight > 0.0F) {
					float tunnel = this.tunnels.sampleValue(context, blockX, blockY, blockZ);
					value = value + (guarded(value, tunnel) - value) * weight;
				}
			}
			if (blockY >= Showcase.MIN_Y && blockY <= Showcase.MAX_Y) {
				boolean inGuard = HoleRegistry.weight(holes, blockX, blockZ) > 0.0;
				for (Showcase showcase : Showcase.near(blockX, blockZ, blockX, blockZ)) {
					if (!inGuard) {
						value = Math.min(value, showcase.column(blockX, blockZ).value(blockY));
					}
					value = Math.min(value, showcase.worm(blockX, blockY, blockZ));
				}
			}
			return value;
		}
	}
}
