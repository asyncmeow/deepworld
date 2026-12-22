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
import net.minecraft.world.level.levelgen.densityfunction.ScopedDensityBuffer;

import java.util.List;

/**
 * {@code deepworld:mirror}: mirror caves ({@link MirrorZones}). Inside a zone, {@code caves} is carved
 * into {@code input} (deep rock there is often nearly solid, and a mirrored wall of rock shows nothing),
 * fading out towards the zone's edge; then one side of the zone's plane is that terrain sampled at the
 * reflected position, so it's symmetric across the plane. For a volume it samples the reflected volume
 * (same size and step, mirrored along one axis) and reads it backwards; the plane is on a multiple of 4,
 * so interpolated terrain mirrors exactly. Sampler caches are keyed by volume, so the extra volume only
 * costs its own sampling.
 */
public record MirrorDensityFunction(DensityFunction input, DensityFunction caves) implements DensityFunction {
	public static final MapCodec<MirrorDensityFunction> CODEC = RecordCodecBuilder.mapCodec(
		i -> i.group(
			DensityFunction.CODEC.fieldOf("input").forGetter(MirrorDensityFunction::input),
			DensityFunction.CODEC.fieldOf("caves").forGetter(MirrorDensityFunction::caves)
		).apply(i, MirrorDensityFunction::new)
	);
	/** Added to the caves at the zone's edge, so they close up there (and outside it). */
	private static final float CLOSE = 1.5F;

	@Override
	public DensitySampler compileSampler(CompileContext context) {
		MirrorZones.setSeed(context.createRandom(dev.deepworld.DeepWorld.id("mirror")).nextLong());
		// The shard fields have no density function of their own (a feature hollows them out); seed them here.
		ShardZones.setSeed(context.createRandom(dev.deepworld.DeepWorld.id("shards")).nextLong());
		LatticeZones.setSeed(context.createRandom(dev.deepworld.DeepWorld.id("lattice")).nextLong());
		HoleLayout.setSeed(context.createRandom(dev.deepworld.DeepWorld.id("hole_layout")).nextLong());
		CavernZones.seedAll(name -> context.createRandom(dev.deepworld.DeepWorld.id(name)).nextLong());
		return new Sampler(this.input.compileSampler(context), this.caves.compileSampler(context));
	}

	@Override
	public DensityFunction rewriteChildren(DfRewriteRule rule) {
		DensityFunction input = rule.rewrite(this.input);
		DensityFunction caves = rule.rewrite(this.caves);
		return input == this.input && caves == this.caves ? this : new MirrorDensityFunction(input, caves);
	}

	@Override
	public Interval range() {
		Interval a = this.input.range();
		Interval b = this.caves.range();
		// The hall reaches (0 - HALL) * HALL_SLOPE + caves / 2 at the zone's middle.
		float hall = (float) (-HALL * HALL_SLOPE + Math.min(0.0F, b.min()) * 0.5F);
		return Interval.of(Math.min(Math.min(a.min(), b.min()), hall), a.max());
	}

	@Override
	public int domainAxes() {
		return ALL_AXES;
	}

	@Override
	public MapCodec<MirrorDensityFunction> codec() {
		return CODEC;
	}

	/** How open the zone's own caves are here: 1 in the core, 0 at the edge (symmetric across the plane). */
	private static float caveFade(double s) {
		if (s >= 1.0) {
			return 0.0F;
		}
		if (s <= 0.6) {
			return 1.0F;
		}
		double t = (1.0 - s) / 0.4;
		return (float) (t * t * (3.0 - 2.0 * t));
	}

	/** Every zone also gets a hall in its middle (out to this distance), roughened by the caves' noise, so the
	 * mirror always has somewhere to be seen even where the noise leaves the zone nearly solid. */
	private static final double HALL = 0.38;
	private static final double HALL_SLOPE = 4.0;

	private static float carve(float value, float cave, MirrorZones.Zone zone, int x, int y, int z) {
		double s = zone.distance(x, y, z);
		float fade = caveFade(s);
		if (fade <= 0.0F) {
			return value;
		}
		float hall = (float) ((s - HALL) * HALL_SLOPE) + cave * 0.5F;
		return Math.min(value, Math.min(cave + (1.0F - fade) * CLOSE, hall));
	}

	private record Sampler(DensitySampler input, DensitySampler caves) implements DensitySampler {
		@Override
		public void sampleVolume(SamplerContext context, DensityBuffer outputBuffer, DensityVolume volume) {
			this.input.sampleVolume(context, outputBuffer, volume);
			List<MirrorZones.Zone> zones = MirrorZones.near(volume.minBlockX(), volume.minBlockY(), volume.minBlockZ(),
				volume.maxBlockX(), volume.maxBlockY(), volume.maxBlockZ());
			for (MirrorZones.Zone zone : zones) {
				this.apply(context, outputBuffer, volume, zone);
			}
		}

		/** input with the zone's caves carved in, over a volume, into {@code buffer}. */
		private void carved(SamplerContext context, DensityBuffer buffer, DensityVolume volume, MirrorZones.Zone zone, boolean sampleInput) {
			if (sampleInput) {
				this.input.sampleVolume(context, buffer, volume);
			}
			try (ScopedDensityBuffer caves = context.acquireBuffer(volume)) {
				this.caves.sampleVolume(context, caves, volume);
				int index = 0;
				for (int x = 0; x < volume.sizeX(); x++) {
					int blockX = volume.blockX(x);
					for (int z = 0; z < volume.sizeZ(); z++) {
						int blockZ = volume.blockZ(z);
						for (int y = 0; y < volume.sizeY(); y++) {
							index = volume.indexUnchecked(x, y, z);
							buffer.set(index, carve(buffer.get(index), caves.get(index), zone, blockX, volume.blockY(y), blockZ));
						}
					}
				}
			}
		}

		private void apply(SamplerContext context, DensityBuffer outputBuffer, DensityVolume volume, MirrorZones.Zone zone) {
			this.carved(context, outputBuffer, volume, zone, false);
			// Any point of the volume on the reflected side and inside the zone?
			boolean any = false;
			for (int x = 0; x < volume.sizeX() && !any; x++) {
				for (int z = 0; z < volume.sizeZ() && !any; z++) {
					for (int y = 0; y < volume.sizeY(); y++) {
						if (zone.weight(volume.blockX(x), volume.blockY(y), volume.blockZ(z)) > 0.0F) {
							any = true;
							break;
						}
					}
				}
			}
			if (!any) {
				return;
			}
			int plane = zone.plane();
			// (DensityVolume takes sizes first, then the corner, then the steps.)
			DensityVolume reflected = zone.normalX()
				? new DensityVolume(volume.sizeX(), volume.sizeY(), volume.sizeZ(), 2 * plane - volume.maxBlockX(), volume.minBlockY(), volume.minBlockZ(),
					volume.stepBlockX(), volume.stepBlockY(), volume.stepBlockZ())
				: new DensityVolume(volume.sizeX(), volume.sizeY(), volume.sizeZ(), volume.minBlockX(), volume.minBlockY(), 2 * plane - volume.maxBlockZ(),
					volume.stepBlockX(), volume.stepBlockY(), volume.stepBlockZ());
			try (ScopedDensityBuffer buffer = context.acquireBuffer(reflected)) {
				this.carved(context, buffer, reflected, zone, true);
				for (int x = 0; x < volume.sizeX(); x++) {
					int blockX = volume.blockX(x);
					for (int z = 0; z < volume.sizeZ(); z++) {
						int blockZ = volume.blockZ(z);
						int rx = zone.normalX() ? volume.sizeX() - 1 - x : x;
						int rz = zone.normalX() ? z : volume.sizeZ() - 1 - z;
						for (int y = 0; y < volume.sizeY(); y++) {
							float weight = zone.weight(blockX, volume.blockY(y), blockZ);
							if (weight > 0.0F) {
								int index = volume.indexUnchecked(x, y, z);
								float value = outputBuffer.get(index);
								outputBuffer.set(index, value + (buffer.get(reflected.indexUnchecked(rx, y, rz)) - value) * weight);
							}
						}
					}
				}
			}
		}

		private float carvedValue(SamplerContext context, MirrorZones.Zone zone, int x, int y, int z) {
			float value = this.input.sampleValue(context, x, y, z);
			return zone.distance(x, y, z) >= 1.0 ? value : carve(value, this.caves.sampleValue(context, x, y, z), zone, x, y, z);
		}

		@Override
		public float sampleValue(SamplerContext context, int blockX, int blockY, int blockZ) {
			List<MirrorZones.Zone> zones = MirrorZones.near(blockX, blockY, blockZ, blockX, blockY, blockZ);
			if (zones.isEmpty()) {
				return this.input.sampleValue(context, blockX, blockY, blockZ);
			}
			MirrorZones.Zone zone = zones.getFirst();
			float value = this.carvedValue(context, zone, blockX, blockY, blockZ);
			float weight = zone.weight(blockX, blockY, blockZ);
			if (weight > 0.0F) {
				int plane = zone.plane();
				float mirrored = zone.normalX()
					? this.carvedValue(context, zone, 2 * plane - blockX, blockY, blockZ)
					: this.carvedValue(context, zone, blockX, blockY, 2 * plane - blockZ);
				value += (mirrored - value) * weight;
			}
			return value;
		}
	}
}
