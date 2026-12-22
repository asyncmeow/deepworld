package dev.deepworld.worldgen;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.stateproviders.BlockStateProvider;

/**
 * {@code deepworld:surface_scatter}: once per chunk (placed at its corner), visits every cave floor or
 * ceiling in one biome between two heights and places a block on a share of them. Random placement
 * attempts mostly land inside rock in the deep (where open space is scarce), so a dense, even cover
 * needs this instead. {@code where}: {@code floor} (on top of a floor), {@code ceiling} (under a
 * ceiling), or {@code in_floor} (replacing the floor block itself).
 */
public record SurfaceScatterFeature(Holder<BlockStateProvider> toPlace, float chance, String where, ResourceKey<Biome> biome, int minY, int maxY)
	implements Feature {
	public static final MapCodec<SurfaceScatterFeature> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
		BlockStateProvider.CODEC.fieldOf("to_place").forGetter(SurfaceScatterFeature::toPlace),
		Codec.floatRange(0.0F, 1.0F).fieldOf("chance").forGetter(SurfaceScatterFeature::chance),
		Codec.STRING.fieldOf("where").forGetter(SurfaceScatterFeature::where),
		ResourceKey.codec(Registries.BIOME).fieldOf("biome").forGetter(SurfaceScatterFeature::biome),
		Codec.INT.fieldOf("min_y").forGetter(SurfaceScatterFeature::minY),
		Codec.INT.fieldOf("max_y").forGetter(SurfaceScatterFeature::maxY)
	).apply(instance, SurfaceScatterFeature::new));

	@Override
	public MapCodec<SurfaceScatterFeature> codec() {
		return CODEC;
	}

	@Override
	public boolean place(WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos origin) {
		int minX = origin.getX() & ~15;
		int minZ = origin.getZ() & ~15;
		int bottom = Math.max(this.minY, level.getMinY() + 1);
		int top = Math.min(this.maxY, level.getMaxY() - 1);
		boolean ceiling = this.where.equals("ceiling");
		boolean inFloor = this.where.equals("in_floor");
		BlockStateProvider provider = this.toPlace.value();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		BlockPos.MutableBlockPos next = new BlockPos.MutableBlockPos();
		boolean changed = false;
		// Biome checks per 4x4x4 cell (biomes are stored at that resolution), cached down each column of cells.
		for (int cellX = 0; cellX < 4; cellX++) {
			for (int cellZ = 0; cellZ < 4; cellZ++) {
				for (int cellY = top >> 2; cellY >= bottom >> 2; cellY--) {
					int cx = minX + cellX * 4;
					int cz = minZ + cellZ * 4;
					if (!level.getBiome(pos.set(cx + 2, cellY * 4 + 2, cz + 2)).is(this.biome)) {
						continue;
					}
					for (int x = cx; x < cx + 4; x++) {
						for (int z = cz; z < cz + 4; z++) {
							for (int y = Math.min(top, cellY * 4 + 3); y >= Math.max(bottom, cellY * 4); y--) {
								BlockState here = level.getBlockState(pos.set(x, y, z));
								if (!here.isAir()) {
									continue;
								}
								Direction toward = ceiling ? Direction.UP : Direction.DOWN;
								next.setWithOffset(pos, toward);
								BlockState support = level.getBlockState(next);
								if (!support.isFaceSturdy(level, next, toward.getOpposite()) || random.nextFloat() >= this.chance) {
									continue;
								}
								BlockPos target = inFloor ? next : pos;
								BlockState state = provider.getState(level, random, target);
								if (inFloor || state.canSurvive(level, target)) {
									level.setBlock(target, state, 2);
									changed = true;
								}
							}
						}
					}
				}
			}
		}
		return changed;
	}
}
