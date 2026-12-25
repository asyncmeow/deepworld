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
 * {@code deepworld:shard_guard}: keeps caves out of the shard fields ({@link ShardZones}). Inside a zone and for
 * {@link #MARGIN} blocks round it, {@code input} (every cave, cavern and tunnel under it) is made solid, fading back
 * to {@code input} over the outer half of the margin. The field's own feature then hollows out exactly the field, so
 * its walls and floor are whole rock.
 */
public record ShardGuardDensityFunction(DensityFunction input) implements DensityFunction {
	public static final MapCodec<ShardGuardDensityFunction> CODEC = RecordCodecBuilder.mapCodec(
		i -> i.group(DensityFunction.CODEC.fieldOf("input").forGetter(ShardGuardDensityFunction::input)).apply(i, ShardGuardDensityFunction::new)
	);
	/** Blocks of solid rock kept round a zone (the outer half fading out). */
	static final int MARGIN = 20;
	private static final float SOLID = 0.2F;

	@Override
	public DensitySampler compileSampler(CompileContext context) {
		return new Sampler(this.input.compileSampler(context));
	}

	@Override
	public DensityFunction rewriteChildren(DfRewriteRule rule) {
		DensityFunction input = rule.rewrite(this.input);
		return input == this.input ? this : new ShardGuardDensityFunction(input);
	}

	@Override
	public Interval range() {
		Interval a = this.input.range();
		return Interval.of(a.min(), Math.max(a.max(), SOLID));
	}

	@Override
	public int domainAxes() {
		return ALL_AXES;
	}

	@Override
	public MapCodec<ShardGuardDensityFunction> codec() {
		return CODEC;
	}

	/** How strongly the guard holds at a point: 1 inside the zone and the inner half of the margin, 0 beyond. */
	static float weight(List<ShardZones.Zone> zones, int x, int y, int z) {
		float best = 0.0F;
		for (ShardZones.Zone zone : zones) {
			// The zone's normalised distance, turned into blocks past its edge (roughly, by its smallest radius).
			double radius = Math.min(Math.min(zone.rx(), zone.rz()), Math.min(zone.up(), zone.down()));
			double plain = (zone.plain(x, y, z) - 1.0) * radius;
			double rough = ShardZones.Zone.ROUGH * radius + 1.0E-6;
			// Far enough out or in that the walls' noise can't change the answer: most of the chunk's height.
			if (plain - rough >= MARGIN) {
				continue;
			}
			if (plain + rough <= MARGIN / 2.0) {
				return 1.0F;
			}
			double past = (zone.distance(x, y, z) - 1.0) * radius;
			if (past >= MARGIN) {
				continue;
			}
			if (past <= MARGIN / 2.0) {
				return 1.0F;
			}
			double t = (MARGIN - past) / (MARGIN / 2.0);
			best = Math.max(best, (float) (t * t * (3.0 - 2.0 * t)));
		}
		return best;
	}

	/** Zones near the box, but not a showcase's (that one floats in the open: no walls to keep whole). */
	private static List<ShardZones.Zone> zonesNear(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
		List<ShardZones.Zone> zones = ShardZones.near(minX - MARGIN, minY - MARGIN, minZ - MARGIN, maxX + MARGIN, maxY + MARGIN, maxZ + MARGIN);
		if (!zones.isEmpty() && maxY >= Showcase.MIN_Y && minY <= Showcase.MAX_Y) {
			zones = new java.util.ArrayList<>(zones);
			zones.removeIf(zone -> Showcase.holdsZone(zone.cx(), zone.cy(), zone.cz()));
		}
		return zones;
	}

	private record Sampler(DensitySampler input) implements DensitySampler {
		@Override
		public void sampleVolume(SamplerContext context, DensityBuffer outputBuffer, DensityVolume volume) {
			this.input.sampleVolume(context, outputBuffer, volume);
			List<ShardZones.Zone> zones = zonesNear(volume.minBlockX(), volume.minBlockY(), volume.minBlockZ(), volume.maxBlockX(), volume.maxBlockY(), volume.maxBlockZ());
			if (zones.isEmpty()) {
				return;
			}
			int index = 0;
			for (int x = 0; x < volume.sizeX(); x++) {
				int blockX = volume.blockX(x);
				for (int z = 0; z < volume.sizeZ(); z++) {
					int blockZ = volume.blockZ(z);
					for (int y = 0; y < volume.sizeY(); y++) {
						float w = weight(zones, blockX, volume.blockY(y), blockZ);
						if (w > 0.0F) {
							float value = outputBuffer.get(index);
							outputBuffer.set(index, value + (Math.max(value, SOLID) - value) * w);
						}
						index++;
					}
				}
			}
		}

		@Override
		public float sampleValue(SamplerContext context, int blockX, int blockY, int blockZ) {
			float value = this.input.sampleValue(context, blockX, blockY, blockZ);
			List<ShardZones.Zone> zones = zonesNear(blockX, blockY, blockZ, blockX, blockY, blockZ);
			if (zones.isEmpty()) {
				return value;
			}
			float w = weight(zones, blockX, blockY, blockZ);
			return w > 0.0F ? value + (Math.max(value, SOLID) - value) * w : value;
		}
	}
}
